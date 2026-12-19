// Derived from the AC-4 parser/decoder by Paul B. Mahol, as imported by
// imjyotiraditya/dmt-ffmpeg. See NOTICE.md for preserved upstream attribution.
// Licensed under the GNU General Public License, version 3 or (at your option)
// any later version. SPDX-License-Identifier: GPL-3.0-or-later

#![forbid(unsafe_code)]

//! Progressive Rust port of the AC-4 decoder from dmt-ffmpeg.
//!
//! At present this crate parses packet timing and version-0/1 and version-2+
//! presentation TOC records, and carries partial SSF/ASF syntax and translated
//! static tables. It does not decode AC-4 audio to PCM; see the crate README
//! for the remaining port.

mod bit_reader;
#[allow(dead_code)]
mod asf;
#[allow(dead_code)]
mod arithmetic;
#[allow(dead_code)]
mod presentation;
#[allow(dead_code)]
mod ssf;
#[allow(dead_code)]
mod tables;
mod timing;
mod toc;
#[allow(dead_code)]
mod vlc;

pub use presentation::{
    parse_toc, Ac4AjocSubstreamInfo, Ac4ChannelSubstreamInfo, Ac4ContentType,
    Ac4EmdfInfo, Ac4GroupSubstreamInfo, Ac4GroupSubstreamKind, Ac4LanguageInfo,
    Ac4ObjectSubstreamInfo, Ac4OamdSubstreamInfo, Ac4Presentation,
    Ac4PresentationSubstreamInfo, Ac4SubstreamGroupInfo, Ac4SubstreamInfo,
    Ac4SubstreamSize, Ac4Toc,
};
pub use timing::{parse_packet_timing, Ac4PacketTiming, ResamplingRatio, SyncWord};
pub use toc::{parse_toc_prefix, Ac4TocPrefix, SequenceTracker};

use core::fmt;

/// Errors returned while reading or parsing an AC-4 packet.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum ParseError {
    /// The packet ended before the requested number of bits was available.
    TruncatedBitstream {
        bit_offset: usize,
        requested_bits: usize,
        available_bits: usize,
    },
    /// A request exceeded the bit reader's supported width.
    InvalidBitWidth(u8),
    /// A variable-length integer did not terminate within the safety limit.
    VariableLengthTooLong,
    /// The sync word was present but its complete fixed/extended header was not.
    TruncatedSyncHeader {
        required_bytes: usize,
        available_bytes: usize,
    },
    /// Arithmetic-coder cumulative-frequency bounds are inconsistent.
    InvalidCdfRange { cdf_low: u32, cdf_high: u32 },
    /// A bounded AC-4 syntax element is structurally invalid.
    InvalidSyntax(&'static str),
    /// A VLC length/code table is inconsistent or is not prefix-free.
    InvalidCodebook,
    /// The input bits do not follow a codeword in the selected VLC table.
    InvalidHuffmanCode,
    /// The presentation count exceeded the decoder's fixed state capacity.
    TooManyPresentations(usize),
    /// The sequence counter is outside the valid range on a dependent frame.
    InvalidSequenceCounter(u16),
    /// A non-key frame skipped or repeated an unexpected sequence counter.
    UnexpectedSequenceCounter { current: u16, previous: u16 },
    /// An arithmetic operation overflowed while parsing untrusted input.
    ArithmeticOverflow,
}

impl fmt::Display for ParseError {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::TruncatedBitstream {
                bit_offset,
                requested_bits,
                available_bits,
            } => write!(
                formatter,
                "truncated AC-4 bitstream at bit {bit_offset}: requested {requested_bits} bits, {available_bits} remain"
            ),
            Self::InvalidBitWidth(width) => {
                write!(formatter, "invalid AC-4 bit-reader width {width}")
            }
            Self::VariableLengthTooLong => {
                formatter.write_str("AC-4 variable-length integer exceeded its safety limit")
            }
            Self::TruncatedSyncHeader {
                required_bytes,
                available_bytes,
            } => write!(
                formatter,
                "truncated AC-4 sync header: need {required_bytes} bytes, have {available_bytes}"
            ),
            Self::InvalidCdfRange { cdf_low, cdf_high } => write!(
                formatter,
                "invalid AC-4 arithmetic-coder CDF range {cdf_low}..{cdf_high}"
            ),
            Self::InvalidSyntax(element) => {
                write!(formatter, "invalid AC-4 {element}")
            },
            Self::InvalidCodebook => {
                formatter.write_str("invalid AC-4 variable-length-code table")
            }
            Self::InvalidHuffmanCode => {
                formatter.write_str("invalid AC-4 Huffman codeword")
            }
            Self::TooManyPresentations(count) => {
                write!(formatter, "AC-4 presentation count {count} exceeds the supported limit")
            }
            Self::InvalidSequenceCounter(counter) => {
                write!(formatter, "invalid AC-4 sequence counter {counter}")
            }
            Self::UnexpectedSequenceCounter { current, previous } => write!(
                formatter,
                "unexpected AC-4 sequence counter {current} after {previous}"
            ),
            Self::ArithmeticOverflow => {
                formatter.write_str("integer overflow while parsing AC-4 packet")
            }
        }
    }
}

impl std::error::Error for ParseError {}
