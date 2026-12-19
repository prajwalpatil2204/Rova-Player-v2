// Direct Rust port of the AC-4 presentation/substream TOC paths in
// libavcodec/ac4dec.c. Original decoder Copyright (c) 2019 Paul B. Mahol.
// SPDX-License-Identifier: GPL-3.0-or-later.

use std::sync::OnceLock;

use crate::bit_reader::BitReader;
use crate::tables;
use crate::toc::{parse_toc_prefix, Ac4TocPrefix};
use crate::timing::Ac4PacketTiming;
use crate::vlc::VlcCodebook;
use crate::ParseError;

const MAX_SUBSTREAMS: usize = 32;
const MAX_PRESENTATION_SUBSTREAMS: usize = 4;
const MAX_EMDF_RECORDS: usize = 32;
const MAX_SUBSTREAM_GROUPS: usize = 16;
const MAX_GROUP_LOW_FREQUENCY_SUBSTREAMS: usize = 16;
const MAX_FULLBAND_SIGNALS: u32 = 4096;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Ac4Toc {
    pub prefix: Ac4TocPrefix,
    pub presentations: Vec<Ac4Presentation>,
    /// Optional short program identifier from the version-2+ TOC.
    pub short_program_id: Option<u16>,
    /// Optional 16-byte extended program identifier from the version-2+ TOC.
    pub extended_program_id: Option<[u8; 16]>,
    /// Global substream-group records used by version-2+ presentations.
    pub substream_groups: Vec<Ac4SubstreamGroupInfo>,
    pub substream_sizes: Vec<Ac4SubstreamSize>,
    /// Bit offset from the start of the AC-4 bitstream payload, after TOC byte alignment.
    pub toc_end_bit: usize,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Ac4Presentation {
    /// Legacy versions 0/1: presentation contains one substream.
    pub single_substream: bool,
    /// Version-2+ syntax: presentation contains one substream group.
    pub single_substream_group: Option<bool>,
    pub presentation_config: Option<u32>,
    pub presentation_version: u8,
    pub metadata_compatibility: Option<u8>,
    pub presentation_id: Option<u32>,
    pub enable_presentation: Option<bool>,
    pub multiplier: bool,
    pub multiplier_bit: bool,
    pub frame_rate_factor: u8,
    pub frame_rate_fraction: u8,
    pub high_sample_rate_extension: bool,
    pub multi_pid: Option<bool>,
    pub substream_group_count: usize,
    pub substream_group_indices: Vec<u32>,
    pub presentation_substream: Option<Ac4PresentationSubstreamInfo>,
    pub pre_virtualized: bool,
    pub has_additional_emdf_substreams: bool,
    pub primary_emdf: Option<Ac4EmdfInfo>,
    pub additional_emdf: Vec<Ac4EmdfInfo>,
    pub substreams: Vec<Ac4SubstreamInfo>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Ac4PresentationSubstreamInfo {
    pub alternative: bool,
    pub presentation_ndot: bool,
    pub substream_index: u32,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Ac4SubstreamGroupInfo {
    /// Position in the global group table (not a presentation group index).
    pub group_index: usize,
    pub substreams_present: bool,
    pub high_sample_rate_extension: bool,
    pub channel_coded: bool,
    pub any_ajoc: bool,
    pub oamd_substream: Option<Ac4OamdSubstreamInfo>,
    pub low_frequency_substreams: Vec<Ac4GroupSubstreamInfo>,
    pub content_type: Option<Ac4ContentType>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Ac4OamdSubstreamInfo {
    pub flag: bool,
    pub substream_index: Option<u32>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Ac4GroupSubstreamInfo {
    pub kind: Ac4GroupSubstreamKind,
    pub high_sample_rate_extension_index: Option<u32>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Ac4GroupSubstreamKind {
    ChannelCoded(Ac4ChannelSubstreamInfo),
    ObjectCoded(Ac4ObjectSubstreamInfo),
    Ajoc(Ac4AjocSubstreamInfo),
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Ac4ChannelSubstreamInfo {
    pub sus_version: bool,
    pub channel_mode: u32,
    pub immersive_stereo_substitution: bool,
    pub back_channels_present: Option<bool>,
    pub centre_present: Option<bool>,
    pub top_channels_present: Option<u8>,
    pub sample_rate_multiplier: u8,
    pub bitrate_indicator: Option<u8>,
    pub additional_channel_base: Option<bool>,
    pub iframe_flags: Vec<bool>,
    pub substream_index: Option<u32>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Ac4ObjectSubstreamInfo {
    pub object_count: usize,
    pub sample_rate_multiplier: Option<u8>,
    pub bitrate_indicator: Option<u8>,
    pub audio_ndot_flags: Vec<bool>,
    pub substream_index: Option<u32>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Ac4AjocSubstreamInfo {
    pub lfe: bool,
    pub static_downmix: bool,
    pub fullband_downmix_signals: u32,
    pub fullband_upmix_signals: u32,
    pub sample_rate_multiplier: Option<u8>,
    pub bitrate_indicator: Option<u8>,
    pub audio_ndot_flags: Vec<bool>,
    pub substream_index: Option<u32>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Ac4EmdfInfo {
    pub version: u32,
    pub key_id: u32,
    pub substream_index: Option<u32>,
    pub protection_bytes_skipped: usize,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Ac4SubstreamInfo {
    pub channel_mode: u32,
    pub sample_rate_multiplier: u8,
    pub bitrate_indicator: Option<u8>,
    pub additional_channel_base: Option<bool>,
    pub content_type: Option<Ac4ContentType>,
    pub iframe_flags: Vec<bool>,
    pub substream_index: u32,
    pub high_sample_rate_extension_index: Option<u32>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Ac4ContentType {
    pub audio_service_type: u8,
    pub language: Option<Ac4LanguageInfo>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Ac4LanguageInfo {
    /// The upstream decoder skips one selector bit and a 16-bit compact tag.
    CompactTag,
    /// A byte-counted language tag; the upstream decoder skips its contents.
    ByteString { byte_count: u8 },
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Ac4SubstreamSize {
    /// `None` when the single-substream size-present flag was clear.
    pub size_bytes: Option<usize>,
}

struct LegacyTocCodebooks {
    channel_mode: VlcCodebook,
    bitrate_indicator: VlcCodebook,
}

impl LegacyTocCodebooks {
    fn new() -> Result<Self, ParseError> {
        Ok(Self {
            channel_mode: VlcCodebook::new(
                &tables::CHANNEL_MODE_BITS,
                &tables::CHANNEL_MODE_CODES,
            )?,
            bitrate_indicator: VlcCodebook::new(
                &tables::BITRATE_INDICATOR_BITS,
                &tables::BITRATE_INDICATOR_CODES,
            )?,
        })
    }
}

fn legacy_toc_codebooks() -> Result<&'static LegacyTocCodebooks, ParseError> {
    static CODEBOOKS: OnceLock<Result<LegacyTocCodebooks, ParseError>> = OnceLock::new();
    match CODEBOOKS.get_or_init(LegacyTocCodebooks::new) {
        Ok(codebooks) => Ok(codebooks),
        Err(error) => Err(error.clone()),
    }
}

/// Parses the presentation and substream-index portions of an AC-4 TOC.
///
/// Bitstream versions 0/1 use `ac4_presentation_info`; version 2 and later
/// use `ac4_presentation_v1_info` followed by the global substream-group table.
/// This parses TOC metadata only and does not decode audio payloads.
pub fn parse_toc(packet: &[u8]) -> Result<Ac4Toc, ParseError> {
    let prefix = parse_toc_prefix(packet)?;
    let payload = packet
        .get(prefix.timing.payload_offset..)
        .ok_or(ParseError::TruncatedSyncHeader {
            required_bytes: prefix.timing.payload_offset,
            available_bytes: packet.len(),
        })?;
    let mut reader = BitReader::new(payload);
    reader.skip_bits(prefix.prefix_bits)?;

    let codebooks = legacy_toc_codebooks()?;
    let mut presentations = Vec::with_capacity(prefix.presentation_count);
    let (short_program_id, extended_program_id, substream_groups) =
        if prefix.timing.bitstream_version <= 1 {
            for _ in 0..prefix.presentation_count {
                presentations.push(parse_presentation(
                    &mut reader,
                    prefix.timing,
                    codebooks,
                )?);
            }
            (None, None, Vec::new())
        } else {
            let (short_program_id, extended_program_id) = parse_program_id(&mut reader)?;
            for _ in 0..prefix.presentation_count {
                presentations.push(parse_presentation_v2(
                    &mut reader,
                    prefix.timing,
                    codebooks,
                )?);
            }

            // `ac4_presentation_v1_info` resets `total_groups` on each
            // presentation; mirror the upstream state carried into the global
            // group table (the last parsed presentation's maximum group index).
            let max_group_index = presentations
                .last()
                .and_then(|presentation| presentation.substream_group_indices.iter().copied().max())
                .unwrap_or(0);
            let group_count = usize::try_from(max_group_index)
                .map_err(|_| ParseError::ArithmeticOverflow)?
                .checked_add(1)
                .ok_or(ParseError::ArithmeticOverflow)?;
            // The upstream decoder reserves sixteen records but rejects a
            // highest group index whose inclusive count reaches that capacity.
            if group_count >= MAX_SUBSTREAM_GROUPS {
                return Err(ParseError::InvalidSyntax("substream-group count"));
            }

            let frame_rate_factor = presentations
                .first()
                .map_or(0, |presentation| presentation.frame_rate_factor);
            let has_presentation_version_two = presentations
                .iter()
                .any(|presentation| presentation.presentation_version == 2);
            let mut groups = Vec::with_capacity(group_count);
            for group_index in 0..group_count {
                groups.push(parse_substream_group_info(
                    &mut reader,
                    prefix.timing,
                    frame_rate_factor,
                    has_presentation_version_two,
                    codebooks,
                    group_index,
                )?);
            }
            (short_program_id, extended_program_id, groups)
        };

    let substream_sizes = parse_substream_index_table(&mut reader)?;
    align_to_byte(&mut reader)?;
    let toc_end_bit = reader.position();

    Ok(Ac4Toc {
        prefix,
        presentations,
        short_program_id,
        extended_program_id,
        substream_groups,
        substream_sizes,
        toc_end_bit,
    })
}

fn parse_program_id(
    reader: &mut BitReader<'_>,
) -> Result<(Option<u16>, Option<[u8; 16]>), ParseError> {
    if !reader.read_bit()? {
        return Ok((None, None));
    }

    let short_program_id = Some(reader.read_bits(16)? as u16);
    let extended_program_id = if reader.read_bit()? {
        let mut program_id = [0_u8; 16];
        for byte in &mut program_id {
            *byte = reader.read_bits(8)? as u8;
        }
        Some(program_id)
    } else {
        None
    };
    Ok((short_program_id, extended_program_id))
}

fn parse_presentation(
    reader: &mut BitReader<'_>,
    timing: Ac4PacketTiming,
    codebooks: &LegacyTocCodebooks,
) -> Result<Ac4Presentation, ParseError> {
    let single_substream = reader.read_bit()?;
    let presentation_config = if single_substream {
        None
    } else {
        let config = reader.read_bits(3)?;
        Some(if config == 7 {
            config
                .checked_add(reader.read_variable_bits(2)?)
                .ok_or(ParseError::ArithmeticOverflow)?
        } else {
            config
        })
    };
    let presentation_version = read_unary_zero(reader, 31)? as u8;

    let mut presentation = Ac4Presentation {
        single_substream,
        single_substream_group: None,
        presentation_config,
        presentation_version,
        metadata_compatibility: None,
        presentation_id: None,
        enable_presentation: None,
        multiplier: false,
        multiplier_bit: false,
        frame_rate_factor: 0,
        frame_rate_fraction: 1,
        high_sample_rate_extension: false,
        multi_pid: None,
        substream_group_count: 0,
        substream_group_indices: Vec::new(),
        presentation_substream: None,
        pre_virtualized: false,
        has_additional_emdf_substreams: false,
        primary_emdf: None,
        additional_emdf: Vec::new(),
        substreams: Vec::new(),
    };

    let emdf_only_config = !single_substream && presentation_config == Some(6);
    if emdf_only_config {
        presentation.has_additional_emdf_substreams = true;
    } else {
        presentation.metadata_compatibility = Some(reader.read_bits(3)? as u8);
        if reader.read_bit()? {
            presentation.presentation_id = Some(reader.read_variable_bits(2)?);
        }

        parse_frame_rate_multiply_info(reader, timing.frame_rate_index, &mut presentation)?;
        presentation.primary_emdf = Some(parse_emdf_info(reader)?);

        if single_substream {
            presentation.substreams.push(parse_substream_info(
                reader,
                timing,
                presentation.frame_rate_factor,
                codebooks,
            )?);
        } else {
            presentation.high_sample_rate_extension = reader.read_bit()?;
            match presentation_config.unwrap_or(0) {
                0 => {
                    let mut first = parse_substream_info(
                        reader,
                        timing,
                        presentation.frame_rate_factor,
                        codebooks,
                    )?;
                    if presentation.high_sample_rate_extension {
                        first.high_sample_rate_extension_index =
                            Some(parse_high_sample_rate_extension_index(reader)?);
                    }
                    presentation.substreams.push(first);
                    presentation.substreams.push(parse_substream_info(
                        reader,
                        timing,
                        presentation.frame_rate_factor,
                        codebooks,
                    )?);
                }
                1..=5 => {
                    // The upstream dmt-ffmpeg snapshot marks these layouts FIXME
                    // and consumes no substream record here.
                }
                _ => parse_presentation_config_extension(reader)?,
            }
        }

        presentation.pre_virtualized = reader.read_bit()?;
        presentation.has_additional_emdf_substreams = reader.read_bit()?;
    }

    if presentation.has_additional_emdf_substreams {
        let mut count = reader.read_bits(2)?;
        if count == 0 {
            count = reader
                .read_variable_bits(2)?
                .checked_add(4)
                .ok_or(ParseError::ArithmeticOverflow)?;
        }
        let count = usize::try_from(count).map_err(|_| ParseError::ArithmeticOverflow)?;
        if count > MAX_EMDF_RECORDS {
            return Err(ParseError::InvalidSyntax("additional EMDF substream count"));
        }
        presentation.additional_emdf.reserve(count);
        for _ in 0..count {
            presentation.additional_emdf.push(parse_emdf_info(reader)?);
        }
    }

    if presentation.substreams.len() > MAX_PRESENTATION_SUBSTREAMS {
        return Err(ParseError::InvalidSyntax("presentation substream count"));
    }
    Ok(presentation)
}

fn parse_presentation_v2(
    reader: &mut BitReader<'_>,
    timing: Ac4PacketTiming,
    codebooks: &LegacyTocCodebooks,
) -> Result<Ac4Presentation, ParseError> {
    let single_substream_group = reader.read_bit()?;
    let presentation_config = if single_substream_group {
        None
    } else {
        let config = reader.read_bits(3)?;
        Some(if config == 7 {
            config
                .checked_add(reader.read_variable_bits(2)?)
                .ok_or(ParseError::ArithmeticOverflow)?
        } else {
            config
        })
    };
    let presentation_version = if timing.bitstream_version != 1 {
        read_unary_zero(reader, 31)?
    } else {
        0
    };
    let mut presentation = Ac4Presentation {
        single_substream: false,
        single_substream_group: Some(single_substream_group),
        presentation_config,
        presentation_version,
        metadata_compatibility: None,
        presentation_id: None,
        enable_presentation: None,
        multiplier: false,
        multiplier_bit: false,
        frame_rate_factor: 0,
        frame_rate_fraction: 1,
        high_sample_rate_extension: false,
        multi_pid: None,
        substream_group_count: 0,
        substream_group_indices: Vec::new(),
        presentation_substream: None,
        pre_virtualized: false,
        has_additional_emdf_substreams: false,
        primary_emdf: None,
        additional_emdf: Vec::new(),
        substreams: Vec::new(),
    };

    let emdf_only_config = !single_substream_group && presentation_config == Some(6);
    if emdf_only_config {
        presentation.has_additional_emdf_substreams = true;
    } else {
        if timing.bitstream_version != 1 {
            presentation.metadata_compatibility = Some(reader.read_bits(3)? as u8);
        }
        if reader.read_bit()? {
            presentation.presentation_id = Some(reader.read_variable_bits(2)?);
        }

        parse_frame_rate_multiply_info(reader, timing.frame_rate_index, &mut presentation)?;
        parse_frame_rate_fraction_info(reader, timing.frame_rate_index, &mut presentation)?;
        presentation.primary_emdf = Some(parse_emdf_info(reader)?);
        if reader.read_bit()? {
            presentation.enable_presentation = Some(reader.read_bit()?);
        }

        if single_substream_group {
            presentation.substream_group_indices.push(parse_substream_group_specifier(reader)?);
            presentation.substream_group_count = 1;
        } else {
            presentation.multi_pid = Some(reader.read_bit()?);
            let config = presentation_config.unwrap_or(0);
            let (specifier_count, logical_group_count) = match config {
                0 => (2, 2),
                1 => (2, 1),
                2 => (2, 2),
                3 => (3, 3),
                4 => (3, 2),
                5 => {
                    let mut count = reader.read_bits(2)? + 2;
                    if count == 5 {
                        count = count
                            .checked_add(reader.read_variable_bits(2)?)
                            .ok_or(ParseError::ArithmeticOverflow)?;
                    }
                    let count = usize::try_from(count)
                        .map_err(|_| ParseError::ArithmeticOverflow)?;
                    if count > MAX_SUBSTREAM_GROUPS {
                        return Err(ParseError::InvalidSyntax("presentation substream-group count"));
                    }
                    (count, count)
                }
                _ => {
                    parse_presentation_config_extension(reader)?;
                    (0, 0)
                }
            };
            presentation.substream_group_count = logical_group_count;
            presentation.substream_group_indices.reserve(specifier_count);
            for _ in 0..specifier_count {
                presentation
                    .substream_group_indices
                    .push(parse_substream_group_specifier(reader)?);
            }
        }

        presentation.pre_virtualized = reader.read_bit()?;
        presentation.has_additional_emdf_substreams = reader.read_bit()?;
        presentation.presentation_substream = Some(parse_presentation_substream_info(reader)?);
    }

    if presentation.has_additional_emdf_substreams {
        let mut count = reader.read_bits(2)?;
        if count == 0 {
            count = reader
                .read_variable_bits(2)?
                .checked_add(4)
                .ok_or(ParseError::ArithmeticOverflow)?;
        }
        let count = usize::try_from(count).map_err(|_| ParseError::ArithmeticOverflow)?;
        if count > MAX_EMDF_RECORDS {
            return Err(ParseError::InvalidSyntax("additional EMDF substream count"));
        }
        presentation.additional_emdf.reserve(count);
        for _ in 0..count {
            presentation.additional_emdf.push(parse_emdf_info(reader)?);
        }
    }

    Ok(presentation)
}

fn parse_frame_rate_fraction_info(
    reader: &mut BitReader<'_>,
    frame_rate_index: u8,
    presentation: &mut Ac4Presentation,
) -> Result<(), ParseError> {
    if (5..=9).contains(&frame_rate_index) && presentation.frame_rate_factor == 1 {
        if reader.read_bit()? {
            presentation.frame_rate_fraction = 2;
        }
    }
    if (10..=12).contains(&frame_rate_index) && reader.read_bit()? {
        presentation.frame_rate_fraction = if reader.read_bit()? { 4 } else { 2 };
    }
    Ok(())
}

fn parse_substream_group_specifier(reader: &mut BitReader<'_>) -> Result<u32, ParseError> {
    let mut group_index = reader.read_bits(3)?;
    if group_index == 7 {
        group_index = group_index
            .checked_add(reader.read_variable_bits(2)?)
            .ok_or(ParseError::ArithmeticOverflow)?;
    }
    Ok(group_index)
}

fn parse_presentation_substream_info(
    reader: &mut BitReader<'_>,
) -> Result<Ac4PresentationSubstreamInfo, ParseError> {
    let alternative = reader.read_bit()?;
    let presentation_ndot = reader.read_bit()?;
    let substream_index = read_extended_index(reader, "presentation substream index")?;
    Ok(Ac4PresentationSubstreamInfo {
        alternative,
        presentation_ndot,
        substream_index,
    })
}

fn parse_frame_rate_multiply_info(
    reader: &mut BitReader<'_>,
    frame_rate_index: u8,
    presentation: &mut Ac4Presentation,
) -> Result<(), ParseError> {
    match frame_rate_index {
        2 | 3 | 4 => {
            presentation.multiplier = reader.read_bit()?;
            if presentation.multiplier {
                presentation.multiplier_bit = reader.read_bit()?;
            }
            presentation.frame_rate_factor = if presentation.multiplier {
                if presentation.multiplier_bit { 4 } else { 2 }
            } else {
                1
            };
        }
        0 | 1 | 7 | 8 | 9 => {
            presentation.multiplier = reader.read_bit()?;
            presentation.frame_rate_factor = if presentation.multiplier { 2 } else { 1 };
        }
        _ => presentation.frame_rate_factor = 1,
    }
    Ok(())
}

fn parse_substream_info(
    reader: &mut BitReader<'_>,
    timing: Ac4PacketTiming,
    frame_rate_factor: u8,
    codebooks: &LegacyTocCodebooks,
) -> Result<Ac4SubstreamInfo, ParseError> {
    let mut channel_mode = u32::try_from(codebooks.channel_mode.decode(reader)?)
        .map_err(|_| ParseError::ArithmeticOverflow)?;
    if channel_mode == 16 {
        channel_mode = channel_mode
            .checked_add(reader.read_variable_bits(2)?)
            .ok_or(ParseError::ArithmeticOverflow)?;
    }

    let mut sample_rate_multiplier = 0_u8;
    if timing.sample_rate_index_48khz && reader.read_bit()? {
        sample_rate_multiplier = 1 + reader.read_bits(1)? as u8;
    }

    let bitrate_indicator = if reader.read_bit()? {
        Some(codebooks.bitrate_indicator.decode(reader)? as u8)
    } else {
        None
    };

    let additional_channel_base = if matches!(channel_mode, 7..=10) {
        Some(reader.read_bit()?)
    } else {
        None
    };
    let content_type = if reader.read_bit()? {
        Some(parse_content_type(reader)?)
    } else {
        None
    };

    let mut iframe_flags = Vec::with_capacity(usize::from(frame_rate_factor));
    for _ in 0..frame_rate_factor {
        iframe_flags.push(reader.read_bit()?);
    }

    let mut substream_index = reader.read_bits(2)?;
    if substream_index == 3 {
        substream_index = substream_index
            .checked_add(reader.read_variable_bits(2)?)
            .ok_or(ParseError::ArithmeticOverflow)?;
    }
    if substream_index >= MAX_SUBSTREAMS as u32 {
        return Err(ParseError::InvalidSyntax("substream index"));
    }

    Ok(Ac4SubstreamInfo {
        channel_mode,
        sample_rate_multiplier,
        bitrate_indicator,
        additional_channel_base,
        content_type,
        iframe_flags,
        substream_index,
        high_sample_rate_extension_index: None,
    })
}

fn parse_substream_group_info(
    reader: &mut BitReader<'_>,
    timing: Ac4PacketTiming,
    frame_rate_factor: u8,
    has_presentation_version_two: bool,
    codebooks: &LegacyTocCodebooks,
    group_index: usize,
) -> Result<Ac4SubstreamGroupInfo, ParseError> {
    let substreams_present = reader.read_bit()?;
    let high_sample_rate_extension = reader.read_bit()?;
    let mut low_frequency_substream_count = if reader.read_bit()? {
        1_u32
    } else {
        reader.read_bits(2)? + 2
    };
    if low_frequency_substream_count == 5 {
        low_frequency_substream_count = low_frequency_substream_count
            .checked_add(reader.read_variable_bits(2)?)
            .ok_or(ParseError::ArithmeticOverflow)?;
    }
    if low_frequency_substream_count == 0
        || low_frequency_substream_count as usize > MAX_GROUP_LOW_FREQUENCY_SUBSTREAMS
    {
        return Err(ParseError::InvalidSyntax("low-frequency substream count"));
    }

    let channel_coded = reader.read_bit()?;
    let mut any_ajoc = false;
    let mut low_frequency_substreams =
        Vec::with_capacity(low_frequency_substream_count as usize);
    let mut oamd_substream = None;

    if channel_coded {
        for _ in 0..low_frequency_substream_count {
            let channel_info = parse_group_channel_substream(
                reader,
                timing,
                frame_rate_factor,
                has_presentation_version_two,
                substreams_present,
                codebooks,
            )?;
            let high_sample_rate_extension_index = if high_sample_rate_extension
                && substreams_present
            {
                Some(parse_high_sample_rate_extension_index(reader)?)
            } else {
                None
            };
            low_frequency_substreams.push(Ac4GroupSubstreamInfo {
                kind: Ac4GroupSubstreamKind::ChannelCoded(channel_info),
                high_sample_rate_extension_index,
            });
        }
    } else {
        if reader.read_bit()? {
            let flag = reader.read_bit()?;
            let substream_index = if substreams_present {
                Some(read_extended_index(reader, "OAMD substream index")?)
            } else {
                None
            };
            oamd_substream = Some(Ac4OamdSubstreamInfo {
                flag,
                substream_index,
            });
        }

        for _ in 0..low_frequency_substream_count {
            let kind = if reader.read_bit()? {
                any_ajoc = true;
                Ac4GroupSubstreamKind::Ajoc(parse_ajoc_substream(
                    reader,
                    timing,
                    frame_rate_factor,
                    substreams_present,
                    codebooks,
                )?)
            } else {
                Ac4GroupSubstreamKind::ObjectCoded(parse_object_substream(
                    reader,
                    timing,
                    frame_rate_factor,
                    substreams_present,
                    codebooks,
                )?)
            };
            let high_sample_rate_extension_index = if high_sample_rate_extension
                && substreams_present
            {
                Some(parse_high_sample_rate_extension_index(reader)?)
            } else {
                None
            };
            low_frequency_substreams.push(Ac4GroupSubstreamInfo {
                kind,
                high_sample_rate_extension_index,
            });
        }
    }

    let content_type = if reader.read_bit()? {
        Some(parse_content_type(reader)?)
    } else {
        None
    };

    Ok(Ac4SubstreamGroupInfo {
        group_index,
        substreams_present,
        high_sample_rate_extension,
        channel_coded,
        any_ajoc,
        oamd_substream,
        low_frequency_substreams,
        content_type,
    })
}

fn parse_group_channel_substream(
    reader: &mut BitReader<'_>,
    timing: Ac4PacketTiming,
    frame_rate_factor: u8,
    has_presentation_version_two: bool,
    substreams_present: bool,
    codebooks: &LegacyTocCodebooks,
) -> Result<Ac4ChannelSubstreamInfo, ParseError> {
    let sus_version = true; // Bitstream versions above 1 imply SUS version 1.
    let mut channel_mode = u32::try_from(codebooks.channel_mode.decode(reader)?)
        .map_err(|_| ParseError::ArithmeticOverflow)?;
    if channel_mode == 16 {
        channel_mode = channel_mode
            .checked_add(reader.read_variable_bits(2)?)
            .ok_or(ParseError::ArithmeticOverflow)?;
    }

    let immersive_stereo_substitution =
        has_presentation_version_two && (5..=10).contains(&channel_mode);
    if immersive_stereo_substitution {
        channel_mode = 1;
    }

    let (back_channels_present, centre_present, top_channels_present) =
        if (11..=14).contains(&channel_mode) {
            (
                Some(reader.read_bit()?),
                Some(reader.read_bit()?),
                Some(reader.read_bits(2)? as u8),
            )
        } else {
            (None, None, None)
        };

    let mut sample_rate_multiplier = 0_u8;
    if timing.sample_rate_index_48khz && reader.read_bit()? {
        sample_rate_multiplier = 1 + reader.read_bits(1)? as u8;
    }
    let bitrate_indicator = if reader.read_bit()? {
        Some(codebooks.bitrate_indicator.decode(reader)? as u8)
    } else {
        None
    };
    let additional_channel_base = if (7..=10).contains(&channel_mode) {
        Some(reader.read_bit()?)
    } else {
        None
    };

    let mut iframe_flags = Vec::with_capacity(usize::from(frame_rate_factor));
    for _ in 0..frame_rate_factor {
        iframe_flags.push(reader.read_bit()?);
    }
    let substream_index = if substreams_present {
        Some(read_extended_index(reader, "substream index")?)
    } else {
        None
    };

    Ok(Ac4ChannelSubstreamInfo {
        sus_version,
        channel_mode,
        immersive_stereo_substitution,
        back_channels_present,
        centre_present,
        top_channels_present,
        sample_rate_multiplier,
        bitrate_indicator,
        additional_channel_base,
        iframe_flags,
        substream_index,
    })
}

fn parse_ajoc_substream(
    reader: &mut BitReader<'_>,
    timing: Ac4PacketTiming,
    frame_rate_factor: u8,
    substreams_present: bool,
    codebooks: &LegacyTocCodebooks,
) -> Result<Ac4AjocSubstreamInfo, ParseError> {
    let lfe = reader.read_bit()?;
    let static_downmix = reader.read_bit()?;
    let fullband_downmix_signals = if static_downmix {
        5
    } else {
        let count = reader.read_bits(4)? + 1;
        parse_bed_dynamic_object_assignment(reader, count)?;
        count
    };
    if reader.read_bit()? {
        parse_oamd_common_data(reader)?;
    }

    let mut fullband_upmix_signals = reader.read_bits(4)? + 1;
    if fullband_upmix_signals == 16 {
        fullband_upmix_signals = fullband_upmix_signals
            .checked_add(reader.read_variable_bits(3)?)
            .ok_or(ParseError::ArithmeticOverflow)?;
    }
    if fullband_upmix_signals > MAX_FULLBAND_SIGNALS {
        return Err(ParseError::InvalidSyntax("AJOC upmix signal count"));
    }
    parse_bed_dynamic_object_assignment(reader, fullband_upmix_signals)?;

    let sample_rate_multiplier = if timing.sample_rate_index_48khz && reader.read_bit()? {
        Some(reader.read_bit()? as u8)
    } else {
        None
    };
    let bitrate_indicator = if reader.read_bit()? {
        Some(codebooks.bitrate_indicator.decode(reader)? as u8)
    } else {
        None
    };
    let mut audio_ndot_flags = Vec::with_capacity(usize::from(frame_rate_factor));
    for _ in 0..frame_rate_factor {
        audio_ndot_flags.push(reader.read_bit()?);
    }
    let substream_index = if substreams_present {
        Some(read_extended_index(reader, "AJOC substream index")?)
    } else {
        None
    };

    Ok(Ac4AjocSubstreamInfo {
        lfe,
        static_downmix,
        fullband_downmix_signals,
        fullband_upmix_signals,
        sample_rate_multiplier,
        bitrate_indicator,
        audio_ndot_flags,
        substream_index,
    })
}

fn parse_object_substream(
    reader: &mut BitReader<'_>,
    timing: Ac4PacketTiming,
    frame_rate_factor: u8,
    substreams_present: bool,
    codebooks: &LegacyTocCodebooks,
) -> Result<Ac4ObjectSubstreamInfo, ParseError> {
    let object_code = reader.read_bits(3)?;
    let object_count = match object_code {
        0..=3 => object_code as usize,
        4 => 5,
        _ => return Err(ParseError::InvalidSyntax("object count code")),
    };

    if reader.read_bit()? {
        reader.skip_bits(1)?; // b_lfe
    } else if reader.read_bit()? {
        if reader.read_bit()? {
            if reader.read_bit()? {
                reader.skip_bits(3)?;
            } else if reader.read_bit()? {
                reader.skip_bits(17)?;
            } else {
                reader.skip_bits(10)?;
            }
        }
    } else if reader.read_bit()? {
        if reader.read_bit()? {
            reader.skip_bits(3)?;
        }
    } else {
        let reserved_bytes = reader.read_bits(4)? as usize;
        skip_bytes(reader, reserved_bytes)?;
    }

    let sample_rate_multiplier = if timing.sample_rate_index_48khz && reader.read_bit()? {
        Some(reader.read_bit()? as u8)
    } else {
        None
    };
    let bitrate_indicator = if reader.read_bit()? {
        Some(codebooks.bitrate_indicator.decode(reader)? as u8)
    } else {
        None
    };
    let mut audio_ndot_flags = Vec::with_capacity(usize::from(frame_rate_factor));
    for _ in 0..frame_rate_factor {
        audio_ndot_flags.push(reader.read_bit()?);
    }
    let substream_index = if substreams_present {
        Some(read_extended_index(reader, "object substream index")?)
    } else {
        None
    };

    Ok(Ac4ObjectSubstreamInfo {
        object_count,
        sample_rate_multiplier,
        bitrate_indicator,
        audio_ndot_flags,
        substream_index,
    })
}

fn parse_bed_dynamic_object_assignment(
    reader: &mut BitReader<'_>,
    signal_count: u32,
) -> Result<(), ParseError> {
    if signal_count == 0 || signal_count > MAX_FULLBAND_SIGNALS {
        return Err(ParseError::InvalidSyntax("bed signal count"));
    }
    if reader.read_bit()? {
        return Ok(()); // b_dyn_objects_only
    }
    if reader.read_bit()? {
        reader.skip_bits(3)?; // isf_config
    } else if reader.read_bit()? {
        reader.skip_bits(3)?; // bed_chan_assign_code
    } else if reader.read_bit()? {
        if reader.read_bit()? {
            reader.skip_bits(17)?; // nonstandard bed assignment mask
        } else {
            reader.skip_bits(10)?; // standard bed assignment mask
        }
    } else {
        let width = bits_for_count(signal_count);
        let bed_signal_count = reader.read_bits(width)? + 1;
        if bed_signal_count > MAX_FULLBAND_SIGNALS {
            return Err(ParseError::InvalidSyntax("bed signal count"));
        }
        let bits = usize::try_from(bed_signal_count)
            .map_err(|_| ParseError::ArithmeticOverflow)?
            .checked_mul(4)
            .ok_or(ParseError::ArithmeticOverflow)?;
        reader.skip_bits(bits)?;
    }
    Ok(())
}

fn parse_oamd_common_data(reader: &mut BitReader<'_>) -> Result<(), ParseError> {
    if !reader.read_bit()? {
        reader.skip_bits(5)?; // master_screen_size_ratio_code
    }
    reader.skip_bits(1)?; // b_bed_object_chan_distribute
    if reader.read_bit()? {
        let mut additional_data_bytes = reader.read_bits(1)? + 1;
        if additional_data_bytes == 2 {
            additional_data_bytes = additional_data_bytes
                .checked_add(reader.read_variable_bits(2)?)
                .ok_or(ParseError::ArithmeticOverflow)?;
        }
        skip_bytes(
            reader,
            usize::try_from(additional_data_bytes)
                .map_err(|_| ParseError::ArithmeticOverflow)?,
        )?;
    }
    Ok(())
}

fn bits_for_count(count: u32) -> u8 {
    if count <= 1 {
        0
    } else {
        (u32::BITS - (count - 1).leading_zeros()) as u8
    }
}

fn read_extended_index(reader: &mut BitReader<'_>, element: &'static str) -> Result<u32, ParseError> {
    let mut index = reader.read_bits(2)?;
    if index == 3 {
        index = index
            .checked_add(reader.read_variable_bits(2)?)
            .ok_or(ParseError::ArithmeticOverflow)?;
    }
    if index >= MAX_SUBSTREAMS as u32 {
        return Err(ParseError::InvalidSyntax(element));
    }
    Ok(index)
}

fn parse_high_sample_rate_extension_index(
    reader: &mut BitReader<'_>,
) -> Result<u32, ParseError> {
    let mut index = reader.read_bits(2)?;
    if index == 3 {
        index = index
            .checked_add(reader.read_variable_bits(2)?)
            .ok_or(ParseError::ArithmeticOverflow)?;
    }
    if index >= MAX_SUBSTREAMS as u32 {
        return Err(ParseError::InvalidSyntax("high sample-rate extension index"));
    }
    Ok(index)
}

fn parse_content_type(reader: &mut BitReader<'_>) -> Result<Ac4ContentType, ParseError> {
    let audio_service_type = reader.read_bits(3)? as u8;
    let language = if reader.read_bit()? {
        if reader.read_bit()? {
            reader.skip_bits(17)?;
            Some(Ac4LanguageInfo::CompactTag)
        } else {
            let byte_count = reader.read_bits(6)? as u8;
            skip_bytes(reader, usize::from(byte_count))?;
            Some(Ac4LanguageInfo::ByteString { byte_count })
        }
    } else {
        None
    };
    Ok(Ac4ContentType {
        audio_service_type,
        language,
    })
}

fn parse_emdf_info(reader: &mut BitReader<'_>) -> Result<Ac4EmdfInfo, ParseError> {
    let mut version = reader.read_bits(2)?;
    if version == 3 {
        version = version
            .checked_add(reader.read_variable_bits(2)?)
            .ok_or(ParseError::ArithmeticOverflow)?;
    }

    let mut key_id = reader.read_bits(3)?;
    if key_id == 7 {
        key_id = key_id
            .checked_add(reader.read_variable_bits(3)?)
            .ok_or(ParseError::ArithmeticOverflow)?;
    }

    let substream_index = if reader.read_bit()? {
        let mut index = reader.read_bits(2)?;
        if index == 3 {
            index = index
                .checked_add(reader.read_variable_bits(2)?)
                .ok_or(ParseError::ArithmeticOverflow)?;
        }
        Some(index)
    } else {
        None
    };

    let first_protection = reader.read_bits(2)? as usize;
    let second_protection = reader.read_bits(2)? as usize;
    let protection_bytes_skipped = protection_size(first_protection)?
        .checked_add(protection_size(second_protection)?)
        .ok_or(ParseError::ArithmeticOverflow)?;
    skip_bytes(reader, protection_bytes_skipped)?;

    Ok(Ac4EmdfInfo {
        version,
        key_id,
        substream_index,
        protection_bytes_skipped,
    })
}

fn protection_size(value: usize) -> Result<usize, ParseError> {
    if value == 0 {
        return Ok(0);
    }
    let shift = 2_usize
        .checked_mul(value - 1)
        .ok_or(ParseError::ArithmeticOverflow)?;
    1_usize
        .checked_shl(shift as u32)
        .ok_or(ParseError::ArithmeticOverflow)
}

fn parse_presentation_config_extension(
    reader: &mut BitReader<'_>,
) -> Result<(), ParseError> {
    let mut skip_count = reader.read_bits(5)?;
    if reader.read_bit()? {
        let extra = reader
            .read_variable_bits(2)?
            .checked_mul(32)
            .ok_or(ParseError::ArithmeticOverflow)?;
        skip_count = skip_count
            .checked_add(extra)
            .ok_or(ParseError::ArithmeticOverflow)?;
    }
    skip_bytes(
        reader,
        usize::try_from(skip_count).map_err(|_| ParseError::ArithmeticOverflow)?,
    )
}

fn parse_substream_index_table(
    reader: &mut BitReader<'_>,
) -> Result<Vec<Ac4SubstreamSize>, ParseError> {
    let mut count = reader.read_bits(2)?;
    if count == 0 {
        count = reader
            .read_variable_bits(2)?
            .checked_add(4)
            .ok_or(ParseError::ArithmeticOverflow)?;
    }
    let count = usize::try_from(count).map_err(|_| ParseError::ArithmeticOverflow)?;
    if count == 0 || count > MAX_SUBSTREAMS {
        return Err(ParseError::InvalidSyntax("substream-index table count"));
    }

    let sizes_present = if count == 1 {
        reader.read_bit()?
    } else {
        true
    };
    let mut sizes = Vec::with_capacity(count);
    if sizes_present {
        for _ in 0..count {
            let has_more_bits = reader.read_bit()?;
            let mut size = reader.read_bits(10)?;
            if has_more_bits {
                let extra = reader
                    .read_variable_bits(2)?
                    .checked_mul(1024)
                    .ok_or(ParseError::ArithmeticOverflow)?;
                size = size.checked_add(extra).ok_or(ParseError::ArithmeticOverflow)?;
            }
            sizes.push(Ac4SubstreamSize {
                size_bytes: Some(usize::try_from(size).map_err(|_| ParseError::ArithmeticOverflow)?),
            });
        }
    } else {
        sizes.resize(count, Ac4SubstreamSize { size_bytes: None });
    }
    Ok(sizes)
}

fn read_unary_zero(reader: &mut BitReader<'_>, limit: u8) -> Result<u8, ParseError> {
    for count in 0..limit {
        if !reader.read_bit()? {
            return Ok(count);
        }
    }
    Ok(limit)
}

fn skip_bytes(reader: &mut BitReader<'_>, bytes: usize) -> Result<(), ParseError> {
    let bits = bytes
        .checked_mul(8)
        .ok_or(ParseError::ArithmeticOverflow)?;
    reader.skip_bits(bits)
}

fn align_to_byte(reader: &mut BitReader<'_>) -> Result<(), ParseError> {
    let remainder = reader.position() % 8;
    if remainder != 0 {
        reader.skip_bits(8 - remainder)?;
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
        fn timing() -> Ac4PacketTiming {
            Ac4PacketTiming {
                sync_word: None,
                payload_offset: 0,
                advertised_frame_size: None,
                bitstream_version: 2,
                sequence_counter: 0,
                wait_frames: None,
                sample_rate_index_48khz: true,
                frame_rate_index: 13,
                sample_rate_hz: 48_000,
                duration_48khz_samples: 1024,
                key_frame: true,
                resampling_ratio: crate::timing::ResamplingRatio {
                    numerator: 1,
                    denominator: 1,
                },
                header_bits: 0,
            }
        }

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

        fn packet_with_one_legacy_presentation() -> Vec<u8> {
            let mut writer = Self::default();
            writer.write(0, 2); // bitstream version 0
            writer.write(7, 10); // sequence counter
            writer.write(0, 1); // no wait frames
            writer.write(1, 1); // 48 kHz
            writer.write(13, 4); // frame-rate index 13: no multiplier syntax
            writer.write(1, 1); // global iframe
            writer.write(1, 1); // one presentation
            writer.write(0, 1); // no payload base

            writer.write(1, 1); // single-substream presentation
            writer.write(0, 1); // presentation version 0 (unary stop)
            writer.write(5, 3); // metadata compatibility
            writer.write(0, 1); // no presentation ID
            // Primary EMDF: version 0, key 0, no substream index, no protection.
            writer.write(0, 2);
            writer.write(0, 3);
            writer.write(0, 1);
            writer.write(0, 2);
            writer.write(0, 2);
            // One stereo substream: channel-mode table entry 1 is code 10.
            writer.write(u32::from(tables::CHANNEL_MODE_CODES[1]), tables::CHANNEL_MODE_BITS[1]);
            writer.write(0, 1); // no sample-rate multiplier
            writer.write(0, 1); // no bitrate indicator
            writer.write(0, 1); // no content type
            writer.write(1, 1); // iframe flag
            writer.write(2, 2); // substream index
            writer.write(1, 1); // pre-virtualized
            writer.write(0, 1); // no additional EMDF substreams

            writer.write(1, 2); // one substream in index table
            writer.write(1, 1); // size is present
            writer.write(0, 1); // no extended size bits
            writer.write(7, 10); // size in bytes
            writer.bytes
        }

        fn packet_with_one_v2_channel_group() -> Vec<u8> {
            let mut writer = Self::default();
            writer.write(2, 2); // bitstream version 2
            writer.write(7, 10); // sequence counter
            writer.write(0, 1); // no wait frames
            writer.write(1, 1); // 48 kHz
            writer.write(13, 4); // frame-rate index 13
            writer.write(1, 1); // global iframe
            writer.write(1, 1); // one presentation
            writer.write(0, 1); // no payload base
            writer.write(0, 1); // no program identifier

            writer.write(1, 1); // single substream group
            writer.write(1, 1); // presentation version unary: two
            writer.write(1, 1);
            writer.write(0, 1);
            writer.write(5, 3); // metadata compatibility
            writer.write(0, 1); // no presentation ID
            // Primary EMDF: version 0, key 0, no index/protection.
            writer.write(0, 2);
            writer.write(0, 3);
            writer.write(0, 1);
            writer.write(0, 2);
            writer.write(0, 2);
            writer.write(0, 1); // no presentation-enable field
            writer.write(0, 3); // substream-group index 0
            writer.write(1, 1); // pre-virtualized
            writer.write(0, 1); // no additional EMDF substreams
            writer.write(0, 1); // presentation-substream alternative
            writer.write(1, 1); // presentation-substream ndot
            writer.write(1, 2); // presentation-substream index 1

            writer.write(1, 1); // substream indices are present
            writer.write(0, 1); // no high sample-rate extension
            writer.write(1, 1); // one low-frequency substream
            writer.write(1, 1); // channel coded
            // Channel mode 5 is remapped to immersive stereo for version 2.
            writer.write(
                u32::from(tables::CHANNEL_MODE_CODES[5]),
                tables::CHANNEL_MODE_BITS[5],
            );
            writer.write(0, 1); // no sample-rate multiplier
            writer.write(0, 1); // no bitrate indicator
            writer.write(1, 1); // iframe flag
            writer.write(2, 2); // group substream index 2
            writer.write(0, 1); // no group content type

            writer.write(1, 2); // one substream in index table
            writer.write(1, 1); // size is present
            writer.write(0, 1); // no extended size bits
            writer.write(11, 10); // size in bytes
            writer.bytes
        }
    }

    #[test]
    fn parses_legacy_presentation_substream_and_size_table() {
        let packet = BitWriter::packet_with_one_legacy_presentation();
        let toc = parse_toc(&packet).unwrap();

        assert!(toc.prefix.iframe_global);
        assert_eq!(toc.prefix.presentation_count, 1);
        assert_eq!(toc.presentations.len(), 1);
        assert_eq!(toc.presentations[0].presentation_version, 0);
        assert_eq!(toc.presentations[0].metadata_compatibility, Some(5));
        assert!(toc.presentations[0].pre_virtualized);
        assert_eq!(toc.presentations[0].substreams.len(), 1);
        assert_eq!(toc.presentations[0].substreams[0].channel_mode, 1);
        assert_eq!(toc.presentations[0].substreams[0].substream_index, 2);
        assert_eq!(toc.presentations[0].substreams[0].iframe_flags, vec![true]);
        assert_eq!(toc.substream_sizes.len(), 1);
        assert_eq!(toc.substream_sizes[0].size_bytes, Some(7));
        assert_eq!(toc.toc_end_bit % 8, 0);
    }

    #[test]
    fn parses_v2_presentation_group_channel_substream_and_size_table() {
        let packet = BitWriter::packet_with_one_v2_channel_group();
        let toc = parse_toc(&packet).unwrap();

        assert_eq!(toc.prefix.timing.bitstream_version, 2);
        assert_eq!(toc.presentations.len(), 1);
        let presentation = &toc.presentations[0];
        assert_eq!(presentation.single_substream_group, Some(true));
        assert_eq!(presentation.presentation_version, 2);
        assert_eq!(presentation.metadata_compatibility, Some(5));
        assert_eq!(presentation.substream_group_indices, vec![0]);
        assert_eq!(presentation.presentation_substream.unwrap().substream_index, 1);
        assert_eq!(toc.substream_groups.len(), 1);
        let group = &toc.substream_groups[0];
        assert!(group.channel_coded);
        assert_eq!(group.low_frequency_substreams.len(), 1);
        match &group.low_frequency_substreams[0].kind {
            Ac4GroupSubstreamKind::ChannelCoded(channel) => {
                assert_eq!(channel.channel_mode, 1);
                assert!(channel.immersive_stereo_substitution);
                assert_eq!(channel.substream_index, Some(2));
                assert_eq!(channel.iframe_flags, vec![true]);
            }
            other => panic!("expected channel-coded group substream, got {other:?}"),
        }
        assert_eq!(toc.substream_sizes[0].size_bytes, Some(11));
        assert_eq!(toc.toc_end_bit % 8, 0);
    }

    #[test]
    fn rejects_truncated_prefixes_of_legacy_and_v2_tocs() {
        let packets = [
            BitWriter::packet_with_one_legacy_presentation(),
            BitWriter::packet_with_one_v2_channel_group(),
        ];
        for packet in packets {
            for end in 0..packet.len() {
                assert!(
                    parse_toc(&packet[..end]).is_err(),
                    "unexpectedly accepted a {}-byte prefix",
                    end
                );
            }
        }
    }

    #[test]
    fn reads_short_and_extended_program_identifiers() {
        let mut writer = BitWriter::default();
        writer.write(1, 1); // program identifier is present
        writer.write(0xBEEF, 16); // short program identifier
        writer.write(1, 1); // extended identifier is present
        for value in 0_u8..16 {
            writer.write(u32::from(value), 8);
        }
        let mut reader = BitReader::new(&writer.bytes);

        let (short, extended) = parse_program_id(&mut reader).unwrap();
        let expected: [u8; 16] = core::array::from_fn(|index| index as u8);
        assert_eq!(short, Some(0xBEEF));
        assert_eq!(extended, Some(expected));
    }

    #[test]
    fn parses_object_and_ajoc_group_substream_headers() {
        let codebooks = legacy_toc_codebooks().unwrap();

        let mut object_writer = BitWriter::default();
        object_writer.write(1, 3); // one object
        object_writer.write(1, 1); // dynamic objects
        object_writer.write(0, 1); // no LFE
        object_writer.write(0, 1); // no sample-rate multiplier
        object_writer.write(0, 1); // no bitrate indicator
        object_writer.write(1, 1); // audio ndot
        object_writer.write(0, 2); // substream index 0
        let mut object_reader = BitReader::new(&object_writer.bytes);
        let object = parse_object_substream(
            &mut object_reader,
            BitWriter::timing(),
            1,
            true,
            codebooks,
        )
        .unwrap();
        assert_eq!(object.object_count, 1);
        assert_eq!(object.audio_ndot_flags, vec![true]);
        assert_eq!(object.substream_index, Some(0));

        let mut ajoc_writer = BitWriter::default();
        ajoc_writer.write(0, 1); // no LFE
        ajoc_writer.write(1, 1); // static downmix: five downmix signals
        ajoc_writer.write(0, 1); // no OAMD common data
        ajoc_writer.write(0, 4); // one upmix signal
        ajoc_writer.write(1, 1); // dynamic objects only in bed assignment
        ajoc_writer.write(0, 1); // no sample-rate multiplier
        ajoc_writer.write(0, 1); // no bitrate indicator
        ajoc_writer.write(1, 1); // audio ndot
        ajoc_writer.write(2, 2); // substream index 2
        let mut ajoc_reader = BitReader::new(&ajoc_writer.bytes);
        let ajoc = parse_ajoc_substream(
            &mut ajoc_reader,
            BitWriter::timing(),
            1,
            true,
            codebooks,
        )
        .unwrap();
        assert_eq!(ajoc.fullband_downmix_signals, 5);
        assert_eq!(ajoc.fullband_upmix_signals, 1);
        assert_eq!(ajoc.audio_ndot_flags, vec![true]);
        assert_eq!(ajoc.substream_index, Some(2));
    }

    #[test]
    fn rejects_substream_size_table_counts_over_the_fixed_capacity() {
        let mut writer = BitWriter::default();
        writer.write(0, 2); // zero requests the extended count
        writer.write_variable_bits(29, 2, false); // 29 + 4 exceeds 32 entries
        let mut reader = BitReader::new(&writer.bytes);
        assert!(matches!(
            parse_substream_index_table(&mut reader),
            Err(ParseError::InvalidSyntax("substream-index table count"))
        ));
    }
}
