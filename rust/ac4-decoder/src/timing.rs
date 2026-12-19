// Derived from `ac4_parse` in libavcodec/ac4_parser.c and the initial TOC
// fields in `ac4_toc` in libavcodec/ac4dec.c. The upstream parser is Copyright
// (c) 2025 Paul B. Mahol; the decoder is Copyright (c) 2019 Paul B. Mahol.
// SPDX-License-Identifier: GPL-3.0-or-later.

use crate::bit_reader::BitReader;
use crate::tables::{FRAME_LEN_BASE_48KHZ, RESAMPLING_RATIOS};
use crate::ParseError;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum SyncWord {
    Ac40,
    Ac41,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct ResamplingRatio {
    pub numerator: u32,
    pub denominator: u32,
}

/// Timing and initial-header fields parsed from an AC-4 packet.
///
/// `duration_48khz_samples` follows FFmpeg's parser convention: it is the
/// `frame_len_base_48khz` table value, not the number of decoded PCM samples at
/// `sample_rate_hz`. The complete AC-4 TOC and audio payload are not parsed yet.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Ac4PacketTiming {
    pub sync_word: Option<SyncWord>,
    /// Byte offset where the AC-4 bitstream (version field) begins.
    pub payload_offset: usize,
    /// Frame size advertised by the sync header, if one was present.
    pub advertised_frame_size: Option<usize>,
    pub bitstream_version: u32,
    pub sequence_counter: u16,
    /// `Some(0)` is distinct from the wait-frames flag being absent.
    pub wait_frames: Option<u8>,
    pub sample_rate_index_48khz: bool,
    pub frame_rate_index: u8,
    pub sample_rate_hz: u32,
    pub duration_48khz_samples: u16,
    pub key_frame: bool,
    pub resampling_ratio: ResamplingRatio,
    /// Number of syntax bits consumed from the bitstream payload.
    pub header_bits: usize,
}

/// Parses the AC-4 timing/header prefix from a packet.
///
/// The packet may begin with the optional `0xAC40` or `0xAC41` sync header. If
/// no recognized sync word is present, parsing starts at byte zero, matching
/// FFmpeg's decoder behavior. The sync-header frame size is reported but not
/// validated against packet length; `0xAC41` CRC data is not checked.
///
/// This function intentionally stops after `key_frame`, as upstream's parser
/// does. It does **not** parse the presentation TOC or decode audio samples.
pub fn parse_packet_timing(packet: &[u8]) -> Result<Ac4PacketTiming, ParseError> {
    let (sync_word, payload_offset, advertised_frame_size) = sync_header(packet)?;
    let payload = packet
        .get(payload_offset..)
        .ok_or(ParseError::TruncatedSyncHeader {
            required_bytes: payload_offset,
            available_bytes: packet.len(),
        })?;
    let mut reader = BitReader::new(payload);

    let version_field = reader.read_bits(2)?;
    let bitstream_version = if version_field == 3 {
        version_field
            .checked_add(reader.read_variable_bits(2)?)
            .ok_or(ParseError::ArithmeticOverflow)?
    } else {
        version_field
    };

    let sequence_counter = reader.read_bits(10)? as u16;
    let wait_frames = if reader.read_bit()? {
        let count = reader.read_bits(3)? as u8;
        if count > 0 {
            reader.skip_bits(2)?;
        }
        Some(count)
    } else {
        None
    };

    let sample_rate_index_48khz = reader.read_bit()?;
    let frame_rate_index = reader.read_bits(4)? as usize;
    let key_frame = reader.read_bit()?;
    let resampling_ratio = RESAMPLING_RATIOS[frame_rate_index];
    let source_sample_rate = if sample_rate_index_48khz {
        48_000
    } else {
        44_100
    };
    let sample_rate_hz = rescale_near(
        source_sample_rate,
        resampling_ratio.denominator,
        resampling_ratio.numerator,
    )?;

    Ok(Ac4PacketTiming {
        sync_word,
        payload_offset,
        advertised_frame_size,
        bitstream_version,
        sequence_counter,
        wait_frames,
        sample_rate_index_48khz,
        frame_rate_index: frame_rate_index as u8,
        sample_rate_hz,
        duration_48khz_samples: FRAME_SAMPLES_48_KHZ[frame_rate_index],
        key_frame,
        resampling_ratio,
        header_bits: reader.position(),
    })
}

fn sync_header(packet: &[u8]) -> Result<(Option<SyncWord>, usize, Option<usize>), ParseError> {
    if packet.len() < 2 {
        return Ok((None, 0, None));
    }

    let word = u16::from_be_bytes([packet[0], packet[1]]);
    let sync_word = match word {
        0xAC40 => SyncWord::Ac40,
        0xAC41 => SyncWord::Ac41,
        _ => return Ok((None, 0, None)),
    };

    if packet.len() < 4 {
        return Err(ParseError::TruncatedSyncHeader {
            required_bytes: 4,
            available_bytes: packet.len(),
        });
    }

    let short_size = u16::from_be_bytes([packet[2], packet[3]]);
    if short_size != u16::MAX {
        return Ok((Some(sync_word), 4, Some(usize::from(short_size))));
    }

    if packet.len() < 7 {
        return Err(ParseError::TruncatedSyncHeader {
            required_bytes: 7,
            available_bytes: packet.len(),
        });
    }
    let extended_size = (usize::from(packet[4]) << 16)
        | (usize::from(packet[5]) << 8)
        | usize::from(packet[6]);
    Ok((Some(sync_word), 7, Some(extended_size)))
}

/// Positive-domain equivalent of `av_rescale(a, b, c)` with nearest rounding.
fn rescale_near(value: u32, multiplier: u32, divisor: u32) -> Result<u32, ParseError> {
    if divisor == 0 {
        return Err(ParseError::ArithmeticOverflow);
    }
    let product = u64::from(value)
        .checked_mul(u64::from(multiplier))
        .ok_or(ParseError::ArithmeticOverflow)?;
    let rounded = product
        .checked_add(u64::from(divisor / 2))
        .ok_or(ParseError::ArithmeticOverflow)?;
    let result = rounded / u64::from(divisor);
    u32::try_from(result).map_err(|_| ParseError::ArithmeticOverflow)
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

        fn basic_header(
            version: u32,
            sequence: u32,
            wait_frames: Option<u8>,
            fs_48khz: bool,
            frame_rate_index: u8,
            key_frame: bool,
        ) -> Vec<u8> {
            let mut writer = Self::default();
            writer.write(version, 2);
            if version == 3 {
                // The test encoding uses one variable_bits group and terminates.
                writer.write(1, 2);
                writer.write(0, 1);
            }
            writer.write(sequence, 10);
            writer.write(if wait_frames.is_some() { 1 } else { 0 }, 1);
            if let Some(count) = wait_frames {
                writer.write(u32::from(count), 3);
                if count > 0 {
                    writer.write(0b10, 2);
                }
            }
            writer.write(if fs_48khz { 1 } else { 0 }, 1);
            writer.write(u32::from(frame_rate_index), 4);
            writer.write(if key_frame { 1 } else { 0 }, 1);
            writer.bytes
        }
    }

    #[test]
    fn parses_rate_duration_sequence_and_key_flag() {
        let packet = BitWriter::basic_header(0, 0x155, None, true, 2, true);
        let timing = parse_packet_timing(&packet).unwrap();
        assert_eq!(timing.bitstream_version, 0);
        assert_eq!(timing.sequence_counter, 0x155);
        assert_eq!(timing.wait_frames, None);
        assert_eq!(timing.sample_rate_hz, 51_200);
        assert_eq!(timing.duration_48khz_samples, 2048);
        assert!(timing.key_frame);
        assert_eq!(timing.header_bits, 19);
    }

    #[test]
    fn parses_extended_version_and_wait_frame_fields() {
        let packet = BitWriter::basic_header(3, 17, Some(5), false, 0, false);
        let timing = parse_packet_timing(&packet).unwrap();
        assert_eq!(timing.bitstream_version, 4);
        assert_eq!(timing.sequence_counter, 17);
        assert_eq!(timing.wait_frames, Some(5));
        assert_eq!(timing.duration_48khz_samples, 1920);
        assert!(!timing.key_frame);
    }

    #[test]
    fn parses_short_and_extended_sync_headers() {
        let payload = BitWriter::basic_header(0, 1, None, true, 13, true);
        let mut short = vec![0xAC, 0x40, 0, payload.len() as u8];
        short.extend_from_slice(&payload);
        let parsed = parse_packet_timing(&short).unwrap();
        assert_eq!(parsed.sync_word, Some(SyncWord::Ac40));
        assert_eq!(parsed.payload_offset, 4);
        assert_eq!(parsed.advertised_frame_size, Some(payload.len()));
        assert_eq!(parsed.sample_rate_hz, 48_000);

        let mut extended = vec![0xAC, 0x41, 0xFF, 0xFF, 0, 0, payload.len() as u8];
        extended.extend_from_slice(&payload);
        let parsed = parse_packet_timing(&extended).unwrap();
        assert_eq!(parsed.sync_word, Some(SyncWord::Ac41));
        assert_eq!(parsed.payload_offset, 7);
        assert_eq!(parsed.advertised_frame_size, Some(payload.len()));
    }

    #[test]
    fn rejects_truncated_headers_and_bitstreams() {
        assert!(matches!(
            parse_packet_timing(&[0xAC, 0x40, 0]),
            Err(ParseError::TruncatedSyncHeader { .. })
        ));
        assert!(matches!(
            parse_packet_timing(&[0]),
            Err(ParseError::TruncatedBitstream { .. })
        ));
    }
}
