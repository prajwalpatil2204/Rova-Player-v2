// Direct Rust port of the SSF granule/header path in libavcodec/ac4dec.c.
// Original decoder Copyright (c) 2019 Paul B. Mahol; GPL-3.0-or-later.

use crate::arithmetic::ArithmeticState;
use crate::bit_reader::BitReader;
use crate::ParseError;

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub(crate) struct SsfChannelState {
    pub(crate) stride_short: bool,
    pub(crate) num_bands: u8,
    pub(crate) start_block: usize,
    pub(crate) end_block: usize,
    pub(crate) predictor_presence: [bool; 4],
    pub(crate) predictor_lag_delta: [u8; 4],
    pub(crate) predictor_lag: [u16; 4],
    pub(crate) variance_preserving: [bool; 4],
    pub(crate) alloc_offset: [u8; 4],
    pub(crate) delta: [bool; 4],
    pub(crate) gain_bits: [u8; 4],
    pub(crate) env_idx: [u8; 19],
    pub(crate) arithmetic: Option<ArithmeticState>,
}

/// Parses one or two SSF granules into persistent channel state.
///
/// This ports the syntax/state path through `ssf_data`, but does not perform
/// the later spectral synthesis or PCM reconstruction.
pub(crate) fn parse_ssf_data(
    reader: &mut BitReader<'_>,
    channel: &mut SsfChannelState,
    iframe: bool,
    frame_len_base: u16,
) -> Result<(), ParseError> {
    let ssf_iframe = if iframe { true } else { reader.read_bit()? };
    parse_granule(reader, channel, ssf_iframe)?;
    if frame_len_base >= 1536 {
        parse_granule(reader, channel, false)?;
    }
    Ok(())
}

fn parse_granule(
    reader: &mut BitReader<'_>,
    channel: &mut SsfChannelState,
    iframe: bool,
) -> Result<(), ParseError> {
    channel.stride_short = reader.read_bit()?;
    if iframe {
        channel.num_bands = reader.read_bits(3)? as u8 + 12;
    }

    channel.start_block = 0;
    channel.end_block = 0;
    if !channel.stride_short && !iframe {
        channel.end_block = 1;
    }
    if channel.stride_short {
        channel.end_block = 4;
        if iframe {
            channel.start_block = 1;
        }
    }

    for block in channel.start_block..channel.end_block {
        channel.predictor_presence[block] = reader.read_bit()?;
        if channel.predictor_presence[block] {
            if channel.start_block == 1 && block == 1 {
                channel.delta[block] = false;
            } else {
                channel.delta[block] = reader.read_bit()?;
            }
        }
    }

    parse_static_data(reader, channel, iframe)?;
    let mut arithmetic = ArithmeticState::init(reader)?;
    let cdf_low = arithmetic.low;
    let cdf_high = arithmetic.range;
    arithmetic.decode(reader, cdf_low, cdf_high)?;
    arithmetic.finish();
    channel.arithmetic = Some(arithmetic);
    Ok(())
}

fn parse_static_data(
    reader: &mut BitReader<'_>,
    channel: &mut SsfChannelState,
    iframe: bool,
) -> Result<(), ParseError> {
    channel.env_idx[0] = reader.read_bits(5)? as u8;
    if iframe && channel.stride_short {
        reader.skip_bits(5)?;
    }

    if channel.stride_short {
        for gain in &mut channel.gain_bits {
            *gain = reader.read_bits(4)? as u8;
        }
    }

    let num_blocks = if channel.stride_short { 4 } else { 1 };
    for block in 0..num_blocks {
        if block >= channel.start_block
            && block < channel.end_block
            && channel.predictor_presence[block]
        {
            if channel.delta[block] {
                channel.predictor_lag_delta[block] = reader.read_bits(4)? as u8;
            } else {
                channel.predictor_lag[block] = reader.read_bits(9)? as u16;
            }
        }
        channel.variance_preserving[block] = reader.read_bit()?;
        channel.alloc_offset[block] = reader.read_bits(5)? as u8;
    }

    Ok(())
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
    }

    #[test]
    fn parses_long_iframe_granule_and_arithmetic_state() {
        let mut writer = BitWriter::default();
        writer.write(0, 1); // long stride
        writer.write(4, 3); // 16 bands
        writer.write(13, 5); // env index
        writer.write(1, 1); // variance preserving
        writer.write(17, 5); // allocation offset
        writer.write(0x2AB_CDEF, 30); // arithmetic offset

        let mut reader = BitReader::new(&writer.bytes);
        let mut channel = SsfChannelState::default();
        parse_ssf_data(&mut reader, &mut channel, true, 1024).unwrap();

        assert!(!channel.stride_short);
        assert_eq!(channel.num_bands, 16);
        assert_eq!(channel.start_block, 0);
        assert_eq!(channel.end_block, 0);
        assert_eq!(channel.env_idx[0], 13);
        assert!(channel.variance_preserving[0]);
        assert_eq!(channel.alloc_offset[0], 17);
        assert_eq!(channel.arithmetic.unwrap().offset, 0x2AB_CDEF);
    }

    #[test]
    fn parses_short_iframe_predictor_fields_and_implicit_delta() {
        let mut writer = BitWriter::default();
        writer.write(1, 1); // short stride
        writer.write(2, 3); // 14 bands
        writer.write(1, 1); // block 1 predictor present; delta is implicit zero
        writer.write(1, 1); // block 2 predictor present
        writer.write(1, 1); // block 2 uses delta lag
        writer.write(0, 1); // block 3 predictor absent
        writer.write(7, 5); // env index
        writer.write(0b10101, 5); // reserved iframe/short-stride bits
        for value in [1, 2, 3, 4] {
            writer.write(value, 4); // gain bits
        }
        writer.write(0, 1); writer.write(2, 5); // block 0
        writer.write(0x12A, 9); writer.write(1, 1); writer.write(3, 5); // block 1
        writer.write(9, 4); writer.write(0, 1); writer.write(4, 5); // block 2
        writer.write(1, 1); writer.write(5, 5); // block 3
        writer.write(0x123_4567, 30); // arithmetic offset

        let mut reader = BitReader::new(&writer.bytes);
        let mut channel = SsfChannelState::default();
        parse_ssf_data(&mut reader, &mut channel, true, 1024).unwrap();

        assert!(channel.stride_short);
        assert_eq!(channel.num_bands, 14);
        assert_eq!((channel.start_block, channel.end_block), (1, 4));
        assert!(channel.predictor_presence[1]);
        assert!(!channel.delta[1]);
        assert_eq!(channel.predictor_lag[1], 0x12A);
        assert_eq!(channel.predictor_lag_delta[2], 9);
        assert_eq!(channel.gain_bits, [1, 2, 3, 4]);
        assert_eq!(channel.env_idx[0], 7);
    }
}
