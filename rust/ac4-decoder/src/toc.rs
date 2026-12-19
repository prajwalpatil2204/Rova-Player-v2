// Derived from `ac4_toc` and `check_sequence` in libavcodec/ac4dec.c.
// Original decoder Copyright (c) 2019 Paul B. Mahol; GPL-3.0-or-later.

use crate::bit_reader::BitReader;
use crate::{parse_packet_timing, Ac4PacketTiming, ParseError};

const MAX_PRESENTATIONS: usize = 16;

/// Fields parsed from the AC-4 TOC preamble before presentation-specific data.
///
/// This is deliberately a prefix, not a complete TOC: the presentation and
/// substream records still need to be ported before a packet can be decoded.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Ac4TocPrefix {
    pub timing: Ac4PacketTiming,
    pub iframe_global: bool,
    pub presentation_count: usize,
    pub payload_base_bytes: usize,
    /// Number of bits consumed from the start of the AC-4 bitstream.
    pub prefix_bits: usize,
}

/// Parses the pre-presentation portion of `ac4_toc` from an AC-4 packet.
pub fn parse_toc_prefix(packet: &[u8]) -> Result<Ac4TocPrefix, ParseError> {
    let timing = parse_packet_timing(packet)?;
    let payload = packet
        .get(timing.payload_offset..)
        .ok_or(ParseError::TruncatedSyncHeader {
            required_bytes: timing.payload_offset,
            available_bytes: packet.len(),
        })?;
    let mut reader = BitReader::new(payload);
    reader.skip_bits(timing.header_bits)?;

    // The parser's `key_frame` bit is the decoder's `iframe_global` flag.
    let presentation_count = if reader.read_bit()? {
        1
    } else if reader.read_bit()? {
        2_usize
            .checked_add(reader.read_variable_bits(2)? as usize)
            .ok_or(ParseError::ArithmeticOverflow)?
    } else {
        0
    };
    if presentation_count > MAX_PRESENTATIONS {
        return Err(ParseError::TooManyPresentations(presentation_count));
    }

    let payload_base_bytes = if reader.read_bit()? {
        let base = reader.read_bits(5)? as usize + 1;
        if base == 0x20 {
            base.checked_add(reader.read_variable_bits(3)? as usize)
                .ok_or(ParseError::ArithmeticOverflow)?
        } else {
            base
        }
    } else {
        0
    };

    Ok(Ac4TocPrefix {
        timing,
        iframe_global: timing.key_frame,
        presentation_count,
        payload_base_bytes,
        prefix_bits: reader.position(),
    })
}

/// Tracks the sequence-counter continuity rules used by the upstream decoder.
#[derive(Debug, Clone, Copy, Default)]
pub struct SequenceTracker {
    previous_counter: u16,
}

impl SequenceTracker {
    /// Checks a parsed TOC prefix and advances the tracker on success.
    pub fn observe(&mut self, toc: &Ac4TocPrefix) -> Result<(), ParseError> {
        let current = toc.timing.sequence_counter;
        if !toc.iframe_global {
            if current > 1020 {
                return Err(ParseError::InvalidSequenceCounter(current));
            }

            let previous = self.previous_counter;
            let sequential = u32::from(current) == u32::from(previous) + 1;
            let allowed_restart = current != 0 && previous == 0;
            let allowed_wrap = current == 1 && previous == 1020;
            let initial_zero = current == 0 && previous == 0;
            if !(sequential || allowed_restart || allowed_wrap || initial_zero) {
                return Err(ParseError::UnexpectedSequenceCounter { current, previous });
            }
        }

        self.previous_counter = current;
        Ok(())
    }

    /// Resets sequence continuity, for example when starting a new stream.
    pub fn reset(&mut self) {
        self.previous_counter = 0;
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[derive(Default)]
    struct BitWriter {
        bytes: Vec<u8>,
        bit_len: usize,
    }

    impl BitWriter {
        fn write(&mut self, value: u32, width: u8) {
            for shift in (0..width).rev() {
                if self.bit_len % 8 == 0 {
                    self.bytes.push(0);
                }
                if ((value >> shift) & 1) != 0 {
                    let byte = self.bit_len / 8;
                    let bit = 7 - (self.bit_len % 8);
                    self.bytes[byte] |= 1_u8 << bit;
                }
                self.bit_len += 1;
            }
        }

        fn write_variable_bits(&mut self, value: u32, width: u8, more_after_last: bool) {
            let radix = 1_u32 << width;
            if value < radix {
                self.write(value, width);
            } else {
                let prefix = value / radix - 1;
                self.write_variable_bits(prefix, width, true);
                self.write(value % radix, width);
            }
            self.write(if more_after_last { 1 } else { 0 }, 1);
        }

        fn packet(
            sequence: u16,
            iframe: bool,
            presentations: usize,
            payload_base: usize,
        ) -> Vec<u8> {
            let mut writer = Self::default();
            writer.write(0, 2); // bitstream version
            writer.write(u32::from(sequence), 10);
            writer.write(0, 1); // wait_frames
            writer.write(1, 1); // 48 kHz sample-rate index
            writer.write(13, 4); // frame-rate index
            writer.write(if iframe { 1 } else { 0 }, 1);

            match presentations {
                0 => {
                    writer.write(0, 1);
                    writer.write(0, 1);
                }
                1 => writer.write(1, 1),
                count => {
                    writer.write(0, 1);
                    writer.write(1, 1);
                    let value = (count - 2) as u32;
                    writer.write_variable_bits(value, 2, false);
                }
            }

            writer.write(if payload_base == 0 { 0 } else { 1 }, 1);
            if payload_base > 0 {
                let short = payload_base.min(32);
                writer.write((short - 1) as u32, 5);
                if short == 32 {
                    writer.write_variable_bits((payload_base - 32) as u32, 3, false);
                }
            }
            writer.bytes
        }
    }

    #[test]
    fn parses_presentation_count_and_payload_base() {
        let packet = BitWriter::packet(7, true, 3, 5);
        let toc = parse_toc_prefix(&packet).unwrap();
        assert!(toc.iframe_global);
        assert_eq!(toc.presentation_count, 3);
        assert_eq!(toc.payload_base_bytes, 5);
        assert!(toc.prefix_bits > toc.timing.header_bits);
    }

    #[test]
    fn rejects_presentation_counts_that_exceed_decoder_state_capacity() {
        let packet = BitWriter::packet(7, true, 17, 0);
        assert!(matches!(
            parse_toc_prefix(&packet),
            Err(ParseError::TooManyPresentations(17))
        ));
    }

    #[test]
    fn sequence_tracker_accepts_increment_and_1020_wrap_only() {
        let mut tracker = SequenceTracker::default();
        let first = parse_toc_prefix(&BitWriter::packet(0, false, 0, 0)).unwrap();
        let next = parse_toc_prefix(&BitWriter::packet(1, false, 0, 0)).unwrap();
        let gap = parse_toc_prefix(&BitWriter::packet(3, false, 0, 0)).unwrap();
        assert!(tracker.observe(&first).is_ok());
        assert!(tracker.observe(&next).is_ok());
        assert!(matches!(
            tracker.observe(&gap),
            Err(ParseError::UnexpectedSequenceCounter {
                current: 3,
                previous: 1
            })
        ));

        tracker.reset();
        let key = parse_toc_prefix(&BitWriter::packet(1020, true, 0, 0)).unwrap();
        let wrapped = parse_toc_prefix(&BitWriter::packet(1, false, 0, 0)).unwrap();
        assert!(tracker.observe(&key).is_ok());
        assert!(tracker.observe(&wrapped).is_ok());
    }
}
