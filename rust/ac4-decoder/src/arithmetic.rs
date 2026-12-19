// Direct Rust port of `ACState`, `ac_init`, `ac_decode`, and `ac_decode_finish`
// from libavcodec/ac4dec.c. Original decoder Copyright (c) 2019 Paul B. Mahol.
// SPDX-License-Identifier: GPL-3.0-or-later.

use crate::bit_reader::BitReader;
use crate::ParseError;

const MODEL_BITS: u32 = 15;
const MODEL_UNIT: u32 = 1 << MODEL_BITS;
const RANGE_BITS: u32 = 30;
const THRESHOLD_LARGE: u32 = 1 << (RANGE_BITS - 1);
const THRESHOLD_SMALL: u32 = 1 << (RANGE_BITS - 2);

/// AC-4's 30-bit arithmetic-coder state used by the SSF path.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) struct ArithmeticState {
    pub(crate) low: u32,
    pub(crate) range: u32,
    pub(crate) offset: u32,
    offset2: u32,
}

impl ArithmeticState {
    /// Initializes the coder from the next 30 MSB-first bits.
    pub(crate) fn init(reader: &mut BitReader<'_>) -> Result<Self, ParseError> {
        let offset = reader.read_bits(RANGE_BITS as u8)?;
        Ok(Self {
            low: 0,
            range: THRESHOLD_LARGE,
            offset,
            offset2: offset,
        })
    }

    /// Updates the arithmetic interval and renormalizes it from the bitstream.
    pub(crate) fn decode(
        &mut self,
        reader: &mut BitReader<'_>,
        cdf_low: u32,
        cdf_high: u32,
    ) -> Result<(), ParseError> {
        if cdf_low > cdf_high {
            return Err(ParseError::InvalidCdfRange { cdf_low, cdf_high });
        }

        let range_unit = self.range >> MODEL_BITS;
        let low_product = range_unit.wrapping_mul(cdf_low);
        self.offset = self.offset.wrapping_sub(low_product);

        if cdf_high < MODEL_UNIT {
            self.range = range_unit.wrapping_mul(cdf_high - cdf_low);
        } else {
            self.range = self.range.wrapping_sub(low_product);
        }

        while self.range <= THRESHOLD_SMALL {
            let next_bit = if reader.read_bit()? { 1 } else { 0 };
            self.range = self.range.wrapping_shl(1);
            self.offset = self.offset.wrapping_shl(1).wrapping_add(next_bit);
            self.offset2 = self.offset2.wrapping_shl(1);
            if self.offset & 1 != 0 {
                self.offset2 = self.offset2.wrapping_add(1);
            }
        }

        Ok(())
    }

    /// Completes the SSF arithmetic-coder interval check from the upstream decoder.
    pub(crate) fn finish(&mut self) {
        self.low = self.offset & (THRESHOLD_LARGE - 1);
        let complement = THRESHOLD_LARGE.wrapping_sub(self.offset);
        self.low = self.low.wrapping_add(complement);

        for bit_index in 1..=RANGE_BITS {
            let reverse_index = RANGE_BITS - bit_index;
            let fact = (1_u32 << reverse_index).wrapping_sub(1);
            let upper = self.low.wrapping_add(fact);
            let rounded_bits = upper >> reverse_index;
            let rounded_value = rounded_bits << reverse_index;
            let rounded_upper = rounded_value.wrapping_add(fact);
            let interval_upper = self.range.wrapping_sub(1).wrapping_add(self.low);

            if self.low <= rounded_value && rounded_upper <= interval_upper {
                break;
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn initialization_reads_exactly_the_30_bit_offset() {
        let bytes = [0xA5, 0x5A, 0xC3, 0xF0];
        let expected = (u32::from(bytes[0]) << 22)
            | (u32::from(bytes[1]) << 14)
            | (u32::from(bytes[2]) << 6)
            | (u32::from(bytes[3]) >> 2);
        let mut reader = BitReader::new(&bytes);
        let state = ArithmeticState::init(&mut reader).unwrap();
        assert_eq!(state.offset, expected);
        assert_eq!(state.offset2, expected);
        assert_eq!(state.low, 0);
        assert_eq!(state.range, THRESHOLD_LARGE);
        assert_eq!(reader.position(), RANGE_BITS as usize);
    }

    #[test]
    fn full_model_interval_preserves_the_initial_range() {
        let mut reader = BitReader::new(&[0xFF; 8]);
        let mut state = ArithmeticState::init(&mut reader).unwrap();
        let offset = state.offset;
        state.decode(&mut reader, 0, MODEL_UNIT).unwrap();
        assert_eq!(state.range, THRESHOLD_LARGE);
        assert_eq!(state.offset, offset);
    }

    #[test]
    fn invalid_cdf_ranges_are_rejected() {
        let mut reader = BitReader::new(&[0; 8]);
        let mut state = ArithmeticState::init(&mut reader).unwrap();
        assert!(matches!(
            state.decode(&mut reader, 4, 3),
            Err(ParseError::InvalidCdfRange {
                cdf_low: 4,
                cdf_high: 3
            })
        ));
    }
}
