// Direct Rust port of the variable-length-code table behavior used by
// Librempeg's AC-4 decoder. Original decoder Copyright (c) 2019 Paul B. Mahol.
// SPDX-License-Identifier: GPL-3.0-or-later.

use crate::bit_reader::BitReader;
use crate::ParseError;

#[derive(Debug, Clone, Copy, Default)]
struct Node {
    children: [Option<usize>; 2],
    symbol: Option<usize>,
}

/// Prefix-tree decoder for the AC-4 codebooks represented by parallel
/// code-length and right-aligned code-value tables.
pub(crate) struct VlcCodebook {
    nodes: Vec<Node>,
    max_code_len: u8,
}

impl VlcCodebook {
    pub(crate) fn new<C>(lengths: &[u8], codes: &[C]) -> Result<Self, ParseError>
    where
        C: Copy + Into<u32>,
    {
        if lengths.is_empty() || lengths.len() != codes.len() {
            return Err(ParseError::InvalidCodebook);
        }

        let mut nodes = vec![Node::default()];
        let mut max_code_len = 0;

        for (symbol, (&width, code)) in lengths.iter().zip(codes).enumerate() {
            if width == 0 || width > 32 {
                return Err(ParseError::InvalidCodebook);
            }
            let code = (*code).into();
            if width < 32 && code >= (1_u32 << width) {
                return Err(ParseError::InvalidCodebook);
            }

            let mut node_index = 0;
            for shift in (0..width).rev() {
                if nodes[node_index].symbol.is_some() {
                    return Err(ParseError::InvalidCodebook);
                }

                let branch = ((code >> shift) & 1) as usize;
                let next = match nodes[node_index].children[branch] {
                    Some(next) => next,
                    None => {
                        let next = nodes.len();
                        nodes.push(Node::default());
                        nodes[node_index].children[branch] = Some(next);
                        next
                    }
                };
                node_index = next;
            }

            if nodes[node_index].symbol.is_some()
                || nodes[node_index].children.iter().any(|child| child.is_some())
            {
                return Err(ParseError::InvalidCodebook);
            }
            nodes[node_index].symbol = Some(symbol);
            max_code_len = max_code_len.max(width);
        }

        Ok(Self {
            nodes,
            max_code_len,
        })
    }

    /// Reads one codeword and returns its table index, matching the symbol
    /// indices consumed by the AC-4 decoder's `get_vlc2` calls.
    pub(crate) fn decode(&self, reader: &mut BitReader<'_>) -> Result<usize, ParseError> {
        let mut node_index = 0;
        for _ in 0..self.max_code_len {
            let branch = if reader.read_bit()? { 1 } else { 0 };
            node_index = self.nodes[node_index].children[branch]
                .ok_or(ParseError::InvalidHuffmanCode)?;
            if let Some(symbol) = self.nodes[node_index].symbol {
                return Ok(symbol);
            }
        }
        Err(ParseError::InvalidHuffmanCode)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::tables::{SCALE_FACTORS_BITS, SCALE_FACTORS_CODES};

    fn codeword_bytes(code: u32, width: u8) -> Vec<u8> {
        let mut bytes = vec![0_u8; (usize::from(width) + 7) / 8];
        for bit_index in 0..width {
            let source_shift = width - bit_index - 1;
            if ((code >> source_shift) & 1) != 0 {
                let byte = usize::from(bit_index / 8);
                let shift = 7 - (bit_index % 8);
                bytes[byte] |= 1_u8 << shift;
            }
        }
        bytes
    }

    #[test]
    fn decodes_every_scale_factor_codebook_entry() {
        let book = VlcCodebook::new(&SCALE_FACTORS_BITS, &SCALE_FACTORS_CODES).unwrap();
        for (symbol, (&width, &code)) in SCALE_FACTORS_BITS
            .iter()
            .zip(SCALE_FACTORS_CODES.iter())
            .enumerate()
        {
            let bytes = codeword_bytes(u32::from(code), width);
            let mut reader = BitReader::new(&bytes);
            assert_eq!(book.decode(&mut reader).unwrap(), symbol);
            assert_eq!(reader.position(), usize::from(width));
        }
    }

    #[test]
    fn rejects_inconsistent_or_non_prefix_free_tables() {
        assert!(matches!(
            VlcCodebook::new(&[1, 2], &[0_u8]),
            Err(ParseError::InvalidCodebook)
        ));
        assert!(matches!(
            VlcCodebook::new(&[1, 2], &[0_u8, 0_u8]),
            Err(ParseError::InvalidCodebook)
        ));
    }
}
