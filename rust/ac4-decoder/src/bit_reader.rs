// Part of the GPL-3.0-or-later AC-4 Rust port; see NOTICE.md for upstream attribution.

use crate::ParseError;

/// Small, bounds-checked MSB-first reader for AC-4 syntax elements.
pub(crate) struct BitReader<'a> {
    bytes: &'a [u8],
    bit_offset: usize,
}

impl<'a> BitReader<'a> {
    pub(crate) fn new(bytes: &'a [u8]) -> Self {
        Self {
            bytes,
            bit_offset: 0,
        }
    }

    pub(crate) fn position(&self) -> usize {
        self.bit_offset
    }

    pub(crate) fn read_bit(&mut self) -> Result<bool, ParseError> {
        Ok(self.read_bits(1)? != 0)
    }

    /// Reads up to 32 bits, most-significant bit first.
    pub(crate) fn read_bits(&mut self, width: u8) -> Result<u32, ParseError> {
        if width > 32 {
            return Err(ParseError::InvalidBitWidth(width));
        }

        let total_bits = self
            .bytes
            .len()
            .checked_mul(8)
            .ok_or(ParseError::ArithmeticOverflow)?;
        let requested_bits = usize::from(width);
        let end = self
            .bit_offset
            .checked_add(requested_bits)
            .ok_or(ParseError::ArithmeticOverflow)?;
        if end > total_bits {
            return Err(ParseError::TruncatedBitstream {
                bit_offset: self.bit_offset,
                requested_bits,
                available_bits: total_bits.saturating_sub(self.bit_offset),
            });
        }

        let mut value = 0_u32;
        for _ in 0..requested_bits {
            let byte = self.bytes[self.bit_offset / 8];
            let shift = 7 - (self.bit_offset % 8);
            value = (value << 1) | u32::from((byte >> shift) & 1);
            self.bit_offset += 1;
        }
        Ok(value)
    }

    pub(crate) fn skip_bits(&mut self, width: usize) -> Result<(), ParseError> {
        let total_bits = self
            .bytes
            .len()
            .checked_mul(8)
            .ok_or(ParseError::ArithmeticOverflow)?;
        let end = self
            .bit_offset
            .checked_add(width)
            .ok_or(ParseError::ArithmeticOverflow)?;
        if end > total_bits {
            return Err(ParseError::TruncatedBitstream {
                bit_offset: self.bit_offset,
                requested_bits: width,
                available_bits: total_bits.saturating_sub(self.bit_offset),
            });
        }
        self.bit_offset = end;
        Ok(())
    }

    /// Reads the AC-4 `variable_bits` syntax used for extended values.
    pub(crate) fn read_variable_bits(&mut self, width: u8) -> Result<u32, ParseError> {
        if width == 0 || width > 16 {
            return Err(ParseError::InvalidBitWidth(width));
        }

        let radix = 1_u32
            .checked_shl(u32::from(width))
            .ok_or(ParseError::ArithmeticOverflow)?;
        let mut value = 0_u32;

        // A valid AC-4 header uses a short continuation chain. The bound prevents
        // hostile packets from causing an unbounded loop or integer wraparound.
        for _ in 0..32 {
            value = value
                .checked_add(self.read_bits(width)?)
                .ok_or(ParseError::ArithmeticOverflow)?;
            if !self.read_bit()? {
                return Ok(value);
            }
            value = value
                .checked_mul(radix)
                .and_then(|current| current.checked_add(radix))
                .ok_or(ParseError::ArithmeticOverflow)?;
        }

        Err(ParseError::VariableLengthTooLong)
    }
}
