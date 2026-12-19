// Direct Rust port of the ASF section, spectral, scale-factor, and noise-floor
// entropy path in libavcodec/ac4dec.c. Original decoder Copyright (c) 2019
// Paul B. Mahol; SPDX-License-Identifier: GPL-3.0-or-later.

use std::sync::OnceLock;

use crate::bit_reader::BitReader;
use crate::tables;
use crate::vlc::VlcCodebook;
use crate::ParseError;

const MAX_WINDOW_GROUPS: usize = 16;
const MAX_SFB: usize = 128;
const MAX_SPECTRAL_LINES: usize = 8192;

/// One group of the window/SFB layout prepared by the ASF psychoacoustic
/// parser. `transform_index` is the original index into the AC-4 transform
/// length table (not inferred from the possibly duplicated transform length).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) struct AsfGroupConfig {
    pub(crate) transform_length: u16,
    pub(crate) transform_index: u8,
    pub(crate) max_sfb: usize,
    pub(crate) windows_in_group: usize,
}

/// Parsed transform and grouped-window geometry for one ASF channel.
#[derive(Debug, Clone, PartialEq, Eq)]
pub(crate) struct AsfGeometry {
    pub(crate) frame_len_base: u16,
    pub(crate) long_frame: bool,
    pub(crate) transform_indices: [u8; 2],
    pub(crate) transform_lengths: [u16; 2],
    pub(crate) max_sfb: [usize; 2],
    pub(crate) max_sfb_side: [usize; 2],
    pub(crate) different_framing: bool,
    pub(crate) num_windows: usize,
    pub(crate) window_to_group: Vec<u8>,
    pub(crate) num_windows_in_group: Vec<usize>,
    pub(crate) groups: Vec<AsfGroupConfig>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) struct AsfSection {
    pub(crate) start_sfb: usize,
    pub(crate) end_sfb: usize,
    /// AC-4 section codebook number: zero means zero spectrum; 1..=11 are VLCs.
    pub(crate) codebook: u8,
}

#[derive(Debug, Clone, PartialEq)]
pub(crate) struct AsfGroupState {
    config: AsfGroupConfig,
    line_start: usize,
    sfb_offsets: Vec<usize>,
    line_to_sfb: Vec<u8>,
    spectral_sfb_limit: usize,
    pub(crate) sections: Vec<AsfSection>,
    pub(crate) sfb_codebooks: Vec<u8>,
    pub(crate) max_quant_idx: Vec<u32>,
    pub(crate) dpcm_scale_factors: Vec<i16>,
    pub(crate) dpcm_noise_factors: Vec<i16>,
    pub(crate) scale_factor_gain: Vec<f32>,
}

#[derive(Debug, Clone, PartialEq)]
pub(crate) struct AsfChannelState {
    pub(crate) groups: Vec<AsfGroupState>,
    /// Quantized coefficients in the same grouped order used by AC-4's
    /// `quant_spec` array. This is not yet an inverse transform or PCM output.
    pub(crate) quantized_spectrum: Vec<i32>,
    pub(crate) noise_data_exists: bool,
}

impl Default for AsfChannelState {
    fn default() -> Self {
        Self {
            groups: Vec::new(),
            quantized_spectrum: Vec::new(),
            noise_data_exists: false,
        }
    }
}

struct EntropyCodebooks {
    asf: Vec<VlcCodebook>,
    scale_factors: VlcCodebook,
    noise_factors: VlcCodebook,
}

impl EntropyCodebooks {
    fn new() -> Result<Self, ParseError> {
        let asf = vec![
            VlcCodebook::new(&tables::ASF_CODEBOOK_1_BITS, &tables::ASF_CODEBOOK_1_CODES)?,
            VlcCodebook::new(&tables::ASF_CODEBOOK_2_BITS, &tables::ASF_CODEBOOK_2_CODES)?,
            VlcCodebook::new(&tables::ASF_CODEBOOK_3_BITS, &tables::ASF_CODEBOOK_3_CODES)?,
            VlcCodebook::new(&tables::ASF_CODEBOOK_4_BITS, &tables::ASF_CODEBOOK_4_CODES)?,
            VlcCodebook::new(&tables::ASF_CODEBOOK_5_BITS, &tables::ASF_CODEBOOK_5_CODES)?,
            VlcCodebook::new(&tables::ASF_CODEBOOK_6_BITS, &tables::ASF_CODEBOOK_6_CODES)?,
            VlcCodebook::new(&tables::ASF_CODEBOOK_7_BITS, &tables::ASF_CODEBOOK_7_CODES)?,
            VlcCodebook::new(&tables::ASF_CODEBOOK_8_BITS, &tables::ASF_CODEBOOK_8_CODES)?,
            VlcCodebook::new(&tables::ASF_CODEBOOK_9_BITS, &tables::ASF_CODEBOOK_9_CODES)?,
            VlcCodebook::new(&tables::ASF_CODEBOOK_10_BITS, &tables::ASF_CODEBOOK_10_CODES)?,
            VlcCodebook::new(&tables::ASF_CODEBOOK_11_BITS, &tables::ASF_CODEBOOK_11_CODES)?,
        ];
        Ok(Self {
            asf,
            scale_factors: VlcCodebook::new(
                &tables::SCALE_FACTORS_BITS,
                &tables::SCALE_FACTORS_CODES,
            )?,
            noise_factors: VlcCodebook::new(&tables::SNF_BITS, &tables::SNF_CODES)?,
        })
    }
}

fn entropy_codebooks() -> Result<&'static EntropyCodebooks, ParseError> {
    static CODEBOOKS: OnceLock<Result<EntropyCodebooks, ParseError>> = OnceLock::new();
    match CODEBOOKS.get_or_init(EntropyCodebooks::new) {
        Ok(codebooks) => Ok(codebooks),
        Err(error) => Err(error.clone()),
    }
}

/// Parses the AC-4 ASF spectral entropy fields for one channel.
///
/// The transform/window grouping comes from `parse_asf_geometry`. Keeping the
/// geometry explicit lets the entropy syntax be tested independently; the full
/// channel/substream parser that supplies it is still unfinished.
pub(crate) fn decode_asf_entropy(
    reader: &mut BitReader<'_>,
    group_configs: &[AsfGroupConfig],
) -> Result<AsfChannelState, ParseError> {
    if group_configs.is_empty() || group_configs.len() > MAX_WINDOW_GROUPS {
        return Err(ParseError::InvalidSyntax("ASF window-group count"));
    }

    let codebooks = entropy_codebooks()?;
    let mut state = AsfChannelState::default();
    let mut line_start = 0_usize;
    for &config in group_configs {
        let group = make_group_state(config, line_start)?;
        line_start = line_start
            .checked_add(group.line_to_sfb.len())
            .ok_or(ParseError::ArithmeticOverflow)?;
        if line_start > MAX_SPECTRAL_LINES {
            return Err(ParseError::InvalidSyntax("ASF spectral line count"));
        }
        state.groups.push(group);
    }
    state.quantized_spectrum.resize(line_start, 0);

    // AC-4 transmits all section maps first, followed by every group's
    // spectrum, scale factors, and finally the optional noise-floor payload.
    for group in &mut state.groups {
        parse_section_map(reader, group)?;
    }
    for group in &mut state.groups {
        decode_group_spectrum(reader, group, &mut state.quantized_spectrum, codebooks)?;
    }
    decode_scale_factors(reader, &mut state.groups, codebooks)?;
    state.noise_data_exists = decode_noise_factors(reader, &mut state.groups, codebooks)?;

    Ok(state)
}

/// Parses `asf_transform_info`, `asf_psy_info`, and the grouping/layout part
/// of `asf_psy_elements` for one channel.
pub(crate) fn parse_asf_geometry(
    reader: &mut BitReader<'_>,
    frame_len_base: u16,
    dual_max_sfb: bool,
    side_limited: bool,
    side_channel: bool,
) -> Result<AsfGeometry, ParseError> {
    let transform_table = transform_table(frame_len_base)
        .ok_or(ParseError::InvalidSyntax("ASF frame length"))?;
    let mut transform_indices = [0_u8; 2];
    let mut transform_lengths = [0_u16; 2];
    let long_frame;

    if frame_len_base >= 1536 {
        long_frame = reader.read_bit()?;
        if long_frame {
            transform_indices[0] = 4;
            transform_lengths[0] = frame_len_base;
        } else {
            transform_indices[0] = reader.read_bits(2)? as u8;
            transform_indices[1] = reader.read_bits(2)? as u8;
            transform_lengths[0] = transform_table[usize::from(transform_indices[0])];
            transform_lengths[1] = transform_table[usize::from(transform_indices[1])];
        }
    } else {
        long_frame = false;
        transform_indices[0] = reader.read_bits(2)? as u8;
        transform_lengths[0] = transform_table[usize::from(transform_indices[0])];
    }

    let different_framing = frame_len_base >= 1536
        && !long_frame
        && transform_indices[0] != transform_indices[1];
    let grouping_bits = grouping_bit_count(
        frame_len_base,
        long_frame,
        transform_indices,
    )?;

    let mut max_sfb = [0_usize; 2];
    let mut max_sfb_side = [0_usize; 2];
    if side_limited {
        let width = side_bits(transform_lengths[0]);
        max_sfb_side[0] = reader.read_bits(width)? as usize;
    } else {
        let width = max_sfb_bits(transform_lengths[0]);
        max_sfb[0] = reader.read_bits(width)? as usize;
        if dual_max_sfb {
            max_sfb_side[0] = reader.read_bits(width)? as usize;
        }
    }

    if different_framing {
        if side_limited {
            max_sfb_side[1] = reader.read_bits(side_bits(transform_lengths[1]))? as usize;
        } else {
            let width = max_sfb_bits(transform_lengths[1]);
            max_sfb[1] = reader.read_bits(width)? as usize;
            if dual_max_sfb {
                max_sfb_side[1] = reader.read_bits(width)? as usize;
            }
        }
    }

    // The upstream syntax carries up to fifteen grouping flags. A separate
    // insertion below adds the forced split between different transform runs.
    let mut scale_factor_grouping = [false; 18];
    for flag in scale_factor_grouping.iter_mut().take(grouping_bits) {
        *flag = reader.read_bit()?;
    }

    let mut num_windows = if long_frame { 1 } else { grouping_bits + 1 };
    if different_framing {
        let first_run_windows = 1_usize << (3 - transform_indices[0]);
        for index in (first_run_windows..=grouping_bits).rev() {
            scale_factor_grouping[index] = scale_factor_grouping[index - 1];
        }
        scale_factor_grouping[first_run_windows - 1] = false;
        num_windows += 1;
    }
    if num_windows == 0 || num_windows > MAX_WINDOW_GROUPS {
        return Err(ParseError::InvalidSyntax("ASF window count"));
    }

    let mut window_to_group = vec![0_u8; num_windows];
    let mut num_window_groups = 1_usize;
    for window in 0..num_windows.saturating_sub(1) {
        if !scale_factor_grouping[window] {
            num_window_groups += 1;
        }
        window_to_group[window + 1] = (num_window_groups - 1) as u8;
    }
    if num_window_groups > MAX_WINDOW_GROUPS {
        return Err(ParseError::InvalidSyntax("ASF window-group count"));
    }

    let mut num_windows_in_group = vec![0_usize; num_window_groups];
    for &group in &window_to_group {
        let count = num_windows_in_group
            .get_mut(usize::from(group))
            .ok_or(ParseError::InvalidSyntax("ASF window-to-group map"))?;
        *count += 1;
    }

    let first_run_windows = if different_framing {
        1_usize << (3 - transform_indices[0])
    } else {
        0
    };
    let mut groups = Vec::with_capacity(num_window_groups);
    let mut total_samples = 0_usize;
    for (group_index, &windows_in_group) in num_windows_in_group.iter().enumerate() {
        let max_index = if different_framing
            && group_index >= usize::from(window_to_group[first_run_windows])
        {
            1
        } else {
            0
        };
        let transform_index = if long_frame {
            4
        } else if max_index == 0 {
            transform_indices[0]
        } else {
            transform_indices[1]
        };
        let transform_length = if long_frame {
            frame_len_base
        } else {
            transform_table[usize::from(transform_index)]
        };
        let selected_max_sfb = if side_limited || (dual_max_sfb && side_channel) {
            max_sfb_side[max_index]
        } else {
            max_sfb[max_index]
        };
        let band_count = sfb_offsets(transform_length)
            .ok_or(ParseError::InvalidSyntax("unsupported ASF transform length"))?
            .len();
        if selected_max_sfb >= band_count {
            return Err(ParseError::InvalidSyntax("ASF maximum SFB exceeds transform table"));
        }
        let group_samples = usize::from(transform_length)
            .checked_mul(windows_in_group)
            .ok_or(ParseError::ArithmeticOverflow)?;
        total_samples = total_samples
            .checked_add(group_samples)
            .ok_or(ParseError::ArithmeticOverflow)?;
        groups.push(AsfGroupConfig {
            transform_length,
            transform_index,
            max_sfb: selected_max_sfb,
            windows_in_group,
        });
    }

    if total_samples != usize::from(frame_len_base) {
        return Err(ParseError::InvalidSyntax("ASF grouped transform length"));
    }

    Ok(AsfGeometry {
        frame_len_base,
        long_frame,
        transform_indices,
        transform_lengths,
        max_sfb,
        max_sfb_side,
        different_framing,
        num_windows,
        window_to_group,
        num_windows_in_group,
        groups,
    })
}

fn transform_table(frame_len_base: u16) -> Option<&'static [u16]> {
    let index = match frame_len_base {
        2048 => 0,
        1920 => 1,
        1536 => 2,
        1024 => 3,
        960 => 4,
        768 => 5,
        512 => 6,
        384 => 7,
        _ => return None,
    };
    Some(tables::TRANSF_LENGTH_48KHZ[index])
}

fn grouping_bit_count(
    frame_len_base: u16,
    long_frame: bool,
    transform_indices: [u8; 2],
) -> Result<usize, ParseError> {
    if frame_len_base >= 1536 {
        if long_frame {
            return Ok(0);
        }
        return tables::N_GRP_BITS_A
            .get(usize::from(transform_indices[0]))
            .and_then(|row| row.get(usize::from(transform_indices[1])))
            .map(|&bits| usize::from(bits))
            .ok_or(ParseError::InvalidSyntax("ASF grouping-bit table index"));
    }

    let index = usize::from(transform_indices[0]);
    if frame_len_base > 512 {
        tables::N_GRP_BITS_B
            .get(index)
            .map(|&bits| usize::from(bits))
            .ok_or(ParseError::InvalidSyntax("ASF grouping-bit table index"))
    } else {
        tables::N_GRP_BITS_C
            .get(index)
            .map(|&bits| usize::from(bits))
            .ok_or(ParseError::InvalidSyntax("ASF grouping-bit table index"))
    }
}

fn max_sfb_bits(transform_length: u16) -> u8 {
    if (384..=2048).contains(&transform_length) {
        6
    } else if (192..=256).contains(&transform_length) {
        5
    } else {
        4
    }
}

fn side_bits(transform_length: u16) -> u8 {
    if (480..=2048).contains(&transform_length) {
        5
    } else if (240..=384).contains(&transform_length) {
        4
    } else {
        3
    }
}

fn make_group_state(
    config: AsfGroupConfig,
    line_start: usize,
) -> Result<AsfGroupState, ParseError> {
    if config.transform_index > 4 {
        return Err(ParseError::InvalidSyntax("ASF transform index"));
    }
    if config.windows_in_group == 0 || config.windows_in_group > MAX_WINDOW_GROUPS {
        return Err(ParseError::InvalidSyntax("ASF windows per group"));
    }
    if config.max_sfb >= MAX_SFB {
        return Err(ParseError::InvalidSyntax("ASF maximum SFB"));
    }

    let base_offsets = sfb_offsets(config.transform_length)
        .ok_or(ParseError::InvalidSyntax("unsupported ASF transform length"))?;
    if config.max_sfb >= base_offsets.len() {
        return Err(ParseError::InvalidSyntax("ASF maximum SFB exceeds transform table"));
    }

    let spectral_sfb_limit = config.max_sfb.min(num_sfb_48(config.transform_length)?);
    let mut sfb_offsets = Vec::with_capacity(config.max_sfb + 1);
    for &offset in &base_offsets[..=config.max_sfb] {
        let relative = usize::from(offset)
            .checked_mul(config.windows_in_group)
            .ok_or(ParseError::ArithmeticOverflow)?;
        sfb_offsets.push(
            line_start
                .checked_add(relative)
                .ok_or(ParseError::ArithmeticOverflow)?,
        );
    }

    let line_count = sfb_offsets[config.max_sfb] - line_start;
    let line_end = line_start
        .checked_add(line_count)
        .ok_or(ParseError::ArithmeticOverflow)?;
    if line_count > MAX_SPECTRAL_LINES || line_end > MAX_SPECTRAL_LINES {
        return Err(ParseError::InvalidSyntax("ASF group spectral line count"));
    }
    let mut line_to_sfb = vec![0_u8; line_count];
    for sfb in 0..config.max_sfb {
        let start = sfb_offsets[sfb] - line_start;
        let end = sfb_offsets[sfb + 1] - line_start;
        line_to_sfb[start..end].fill(sfb as u8);
    }

    Ok(AsfGroupState {
        config,
        line_start,
        sfb_offsets,
        line_to_sfb,
        spectral_sfb_limit,
        sections: Vec::new(),
        sfb_codebooks: vec![0; config.max_sfb],
        max_quant_idx: vec![0; config.max_sfb],
        dpcm_scale_factors: vec![0; config.max_sfb],
        dpcm_noise_factors: vec![0; config.max_sfb],
        scale_factor_gain: vec![0.0; config.max_sfb],
    })
}

fn parse_section_map(
    reader: &mut BitReader<'_>,
    group: &mut AsfGroupState,
) -> Result<(), ParseError> {
    let (escape_value, length_bits) = if group.config.transform_index <= 2 {
        (7_usize, 3_u8)
    } else {
        (31_usize, 5_u8)
    };

    let mut start_sfb = 0_usize;
    while start_sfb < group.config.max_sfb {
        if group.sections.len() >= MAX_SFB {
            return Err(ParseError::InvalidSyntax("too many ASF sections"));
        }
        let codebook = reader.read_bits(4)? as u8;
        if codebook > 11 {
            return Err(ParseError::InvalidSyntax("ASF section codebook"));
        }

        let remaining_sfb = group.config.max_sfb - start_sfb;
        let mut section_length = 1_usize;
        loop {
            let increment = reader.read_bits(length_bits)? as usize;
            if increment == escape_value {
                section_length = section_length
                    .checked_add(escape_value)
                    .ok_or(ParseError::ArithmeticOverflow)?;
                if section_length > remaining_sfb {
                    return Err(ParseError::InvalidSyntax("ASF section exceeds maximum SFB"));
                }
                continue;
            }
            section_length = section_length
                .checked_add(increment)
                .ok_or(ParseError::ArithmeticOverflow)?;
            break;
        }

        let end_sfb = start_sfb
            .checked_add(section_length)
            .ok_or(ParseError::ArithmeticOverflow)?;
        if end_sfb > group.config.max_sfb {
            return Err(ParseError::InvalidSyntax("ASF section exceeds maximum SFB"));
        }

        group.sfb_codebooks[start_sfb..end_sfb].fill(codebook);
        group.sections.push(AsfSection {
            start_sfb,
            end_sfb,
            codebook,
        });
        start_sfb = end_sfb;
    }

    Ok(())
}

fn decode_group_spectrum(
    reader: &mut BitReader<'_>,
    group: &mut AsfGroupState,
    spectrum: &mut [i32],
    codebooks: &EntropyCodebooks,
) -> Result<(), ParseError> {
    for section in &group.sections {
        let end_sfb = section.end_sfb.min(group.spectral_sfb_limit);
        if section.codebook == 0 || section.start_sfb >= end_sfb {
            continue;
        }

        let book_index = usize::from(section.codebook - 1);
        let dimension = usize::from(tables::ASF_CODEBOOK_DIM[book_index]);
        let is_unsigned = tables::ASF_CODEBOOK_UNSIGNED[book_index] != 0;
        let offset = i32::from(tables::ASF_CODEBOOK_OFF[book_index]);
        let modulus = i32::from(tables::ASF_CODEBOOK_MOD[book_index]);
        let start_line = group.sfb_offsets[section.start_sfb];
        let end_line = group.sfb_offsets[end_sfb];
        if dimension == 0 || (end_line - start_line) % dimension != 0 {
            return Err(ParseError::InvalidSyntax("ASF spectral tuple alignment"));
        }

        let mut line = start_line;
        while line < end_line {
            let tuple_index = codebooks.asf[book_index].decode(reader)? as i32;
            let mut values = [0_i32; 4];

            if dimension == 4 {
                let mut remainder = tuple_index;
                for component in 0..4 {
                    let place = 3_i32.pow((3 - component) as u32);
                    let digit = remainder / place;
                    remainder -= digit * place;
                    values[component] = digit - offset;
                }
            } else if dimension == 2 {
                let first_digit = tuple_index / modulus;
                let second_digit = tuple_index - first_digit * modulus;
                values[0] = first_digit - offset;
                values[1] = second_digit - offset;

                let mut negative = [false; 2];
                if is_unsigned {
                    for component in 0..2 {
                        if values[component] != 0 {
                            negative[component] = reader.read_bit()?;
                        }
                    }
                }

                if section.codebook == 11 {
                    for value in &mut values[..2] {
                        if *value == 16 {
                            *value = decode_extended_value(reader)? as i32;
                        }
                    }
                }
                for component in 0..2 {
                    if negative[component] {
                        values[component] = -values[component];
                    }
                }
            } else {
                return Err(ParseError::InvalidSyntax("ASF spectral codebook dimension"));
            }

            if dimension == 4 && is_unsigned {
                for value in &mut values[..4] {
                    if *value != 0 && reader.read_bit()? {
                        *value = -*value;
                    }
                }
            }

            for component in 0..dimension {
                let spectrum_index = line
                    .checked_add(component)
                    .ok_or(ParseError::ArithmeticOverflow)?;
                let value = values[component];
                let slot = spectrum
                    .get_mut(spectrum_index)
                    .ok_or(ParseError::InvalidSyntax("ASF spectrum index"))?;
                *slot = value;

                let local_line = spectrum_index - group.line_start;
                let sfb = usize::from(
                    *group
                        .line_to_sfb
                        .get(local_line)
                        .ok_or(ParseError::InvalidSyntax("ASF line-to-SFB map"))?,
                );
                group.max_quant_idx[sfb] = group.max_quant_idx[sfb].max(value.abs() as u32);
            }

            line += dimension;
        }
    }

    Ok(())
}

fn decode_extended_value(reader: &mut BitReader<'_>) -> Result<u32, ParseError> {
    let mut unary = 0_u8;
    while unary < 17 && reader.read_bit()? {
        unary += 1;
    }
    let width = unary + 4;
    let base = 1_u32
        .checked_shl(u32::from(width))
        .ok_or(ParseError::ArithmeticOverflow)?;
    base.checked_add(reader.read_bits(width)?)
        .ok_or(ParseError::ArithmeticOverflow)
}

fn decode_scale_factors(
    reader: &mut BitReader<'_>,
    groups: &mut [AsfGroupState],
    codebooks: &EntropyCodebooks,
) -> Result<(), ParseError> {
    let mut scale_factor = reader.read_bits(8)? as i32;
    let mut first_active_scale_factor = true;

    for group in groups {
        for sfb in 0..group.spectral_sfb_limit {
            if group.sfb_codebooks[sfb] == 0 || group.max_quant_idx[sfb] == 0 {
                continue;
            }

            if first_active_scale_factor {
                first_active_scale_factor = false;
            } else {
                let symbol = codebooks.scale_factors.decode(reader)? as i32;
                let difference = symbol - 60;
                scale_factor = scale_factor
                    .checked_add(difference)
                    .ok_or(ParseError::ArithmeticOverflow)?;
                group.dpcm_scale_factors[sfb] = difference as i16;
            }

            if !(0..=255).contains(&scale_factor) {
                return Err(ParseError::InvalidSyntax("ASF scale factor range"));
            }
            group.scale_factor_gain[sfb] = 2.0_f32.powf((scale_factor - 100) as f32 / 4.0);
        }
    }

    Ok(())
}

fn decode_noise_factors(
    reader: &mut BitReader<'_>,
    groups: &mut [AsfGroupState],
    codebooks: &EntropyCodebooks,
) -> Result<bool, ParseError> {
    let exists = reader.read_bit()?;
    if !exists {
        return Ok(false);
    }

    for group in groups {
        for sfb in 0..group.spectral_sfb_limit {
            if group.sfb_codebooks[sfb] == 0 || group.max_quant_idx[sfb] == 0 {
                let symbol = codebooks.noise_factors.decode(reader)? as i16;
                group.dpcm_noise_factors[sfb] = symbol - 17;
            }
        }
    }

    Ok(true)
}

fn sfb_offsets(transform_length: u16) -> Option<&'static [u16]> {
    match transform_length {
        2048 => Some(&tables::SFB_OFFSET_48KHZ_2048),
        1920 => Some(&tables::SFB_OFFSET_48KHZ_1920),
        1536 => Some(&tables::SFB_OFFSET_48KHZ_1536),
        1024 => Some(&tables::SFB_OFFSET_48KHZ_1024),
        960 => Some(&tables::SFB_OFFSET_48KHZ_960),
        768 => Some(&tables::SFB_OFFSET_48KHZ_768),
        512 => Some(&tables::SFB_OFFSET_48KHZ_512),
        480 => Some(&tables::SFB_OFFSET_48KHZ_480),
        384 => Some(&tables::SFB_OFFSET_48KHZ_384),
        256 => Some(&tables::SFB_OFFSET_48KHZ_256),
        240 => Some(&tables::SFB_OFFSET_48KHZ_240),
        192 => Some(&tables::SFB_OFFSET_48KHZ_192),
        128 => Some(&tables::SFB_OFFSET_48KHZ_128),
        120 => Some(&tables::SFB_OFFSET_48KHZ_120),
        96 => Some(&tables::SFB_OFFSET_48KHZ_96),
        _ => None,
    }
}

fn num_sfb_48(transform_length: u16) -> Result<usize, ParseError> {
    match transform_length {
        2048 => Ok(63),
        1920 => Ok(61),
        1536 => Ok(55),
        1024 | 960 => Ok(49),
        768 => Ok(43),
        512 | 480 => Ok(36),
        384 => Ok(33),
        256 | 240 => Ok(20),
        192 => Ok(18),
        128 | 120 => Ok(14),
        96 => Ok(12),
        _ => Err(ParseError::InvalidSyntax("unsupported ASF 48 kHz SFB limit")),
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
    }

    #[test]
    fn parses_long_window_transform_geometry() {
        let mut writer = BitWriter::default();
        writer.write(1, 1); // long frame
        writer.write(1, 6); // max_sfb = 1

        let mut reader = BitReader::new(&writer.bytes);
        let geometry = parse_asf_geometry(&mut reader, 2048, false, false, false).unwrap();
        assert!(geometry.long_frame);
        assert!(!geometry.different_framing);
        assert_eq!(geometry.num_windows, 1);
        assert_eq!(geometry.groups, vec![AsfGroupConfig {
            transform_length: 2048,
            transform_index: 4,
            max_sfb: 1,
            windows_in_group: 1,
        }]);
    }

    #[test]
    fn parses_short_different_framing_and_forced_group_boundary() {
        let mut writer = BitWriter::default();
        writer.write(0, 1); // short frame
        writer.write(0, 2); // first run uses transform index 0 (128 samples)
        writer.write(1, 2); // second run uses transform index 1 (256 samples)
        writer.write(1, 4); // first max_sfb
        writer.write(2, 5); // second max_sfb
        for _ in 0..10 {
            writer.write(1, 1); // all groups continue; parser inserts the split
        }

        let mut reader = BitReader::new(&writer.bytes);
        let geometry = parse_asf_geometry(&mut reader, 2048, false, false, false).unwrap();
        assert!(geometry.different_framing);
        assert_eq!(geometry.num_windows, 12);
        assert_eq!(geometry.num_windows_in_group, vec![8, 4]);
        assert_eq!(geometry.window_to_group[8], 1);
        assert_eq!(geometry.groups, vec![
            AsfGroupConfig {
                transform_length: 128,
                transform_index: 0,
                max_sfb: 1,
                windows_in_group: 8,
            },
            AsfGroupConfig {
                transform_length: 256,
                transform_index: 1,
                max_sfb: 2,
                windows_in_group: 4,
            },
        ]);
    }

    #[test]
    fn decodes_asf_sections_spectrum_and_scale_factor() {
        let mut writer = BitWriter::default();
        writer.write(1, 4); // codebook 1
        writer.write(0, 3); // section length = 1 SFB
        writer.write(u32::from(tables::ASF_CODEBOOK_1_CODES[0]), tables::ASF_CODEBOOK_1_BITS[0]);
        writer.write(100, 8); // initial scale factor
        writer.write(0, 1); // no noise-floor payload

        let config = AsfGroupConfig {
            transform_length: 96,
            transform_index: 0,
            max_sfb: 1,
            windows_in_group: 1,
        };
        let mut reader = BitReader::new(&writer.bytes);
        let state = decode_asf_entropy(&mut reader, &[config]).unwrap();

        assert_eq!(state.groups[0].sections, vec![AsfSection {
            start_sfb: 0,
            end_sfb: 1,
            codebook: 1,
        }]);
        assert_eq!(state.groups[0].sfb_codebooks, vec![1]);
        assert_eq!(state.quantized_spectrum, vec![-1, -1, -1, -1]);
        assert_eq!(state.groups[0].max_quant_idx, vec![1]);
        assert!((state.groups[0].scale_factor_gain[0] - 1.0).abs() < f32::EPSILON);
        assert!(!state.noise_data_exists);
    }

    #[test]
    fn round_trips_every_asf_spectral_codeword() {
        let codebook_tables: [(&[u8], &[u8]); 11] = [
            (&tables::ASF_CODEBOOK_1_BITS, &tables::ASF_CODEBOOK_1_CODES),
            (&tables::ASF_CODEBOOK_2_BITS, &tables::ASF_CODEBOOK_2_CODES),
            (&tables::ASF_CODEBOOK_3_BITS, &tables::ASF_CODEBOOK_3_CODES),
            (&tables::ASF_CODEBOOK_4_BITS, &tables::ASF_CODEBOOK_4_CODES),
            (&tables::ASF_CODEBOOK_5_BITS, &tables::ASF_CODEBOOK_5_CODES),
            (&tables::ASF_CODEBOOK_6_BITS, &tables::ASF_CODEBOOK_6_CODES),
            (&tables::ASF_CODEBOOK_7_BITS, &tables::ASF_CODEBOOK_7_CODES),
            (&tables::ASF_CODEBOOK_8_BITS, &tables::ASF_CODEBOOK_8_CODES),
            (&tables::ASF_CODEBOOK_9_BITS, &tables::ASF_CODEBOOK_9_CODES),
            (&tables::ASF_CODEBOOK_10_BITS, &tables::ASF_CODEBOOK_10_CODES),
            (&tables::ASF_CODEBOOK_11_BITS, &tables::ASF_CODEBOOK_11_CODES),
        ];
        let codebooks = entropy_codebooks().unwrap();

        for (book_index, (lengths, codes)) in codebook_tables.iter().enumerate() {
            for (symbol, (&length, &code)) in lengths.iter().zip(codes.iter()).enumerate() {
                let mut writer = BitWriter::default();
                writer.write(u32::from(code), length);
                let mut reader = BitReader::new(&writer.bytes);
                assert_eq!(
                    codebooks.asf[book_index].decode(&mut reader).unwrap(),
                    symbol,
                    "codebook {}, symbol {symbol}",
                    book_index + 1,
                );
                assert_eq!(reader.position(), usize::from(length));
            }
        }
    }

    #[test]
    fn decodes_extended_spectral_magnitudes_with_bounded_unary_prefix() {
        let mut writer = BitWriter::default();
        writer.write(0b10, 2); // unary prefix one, then stop bit
        writer.write(0b10101, 5); // suffix
        let mut reader = BitReader::new(&writer.bytes);
        assert_eq!(decode_extended_value(&mut reader).unwrap(), 53);
    }

    #[test]
    fn rejects_sections_that_overrun_the_declared_sfb_range() {
        let mut writer = BitWriter::default();
        writer.write(0, 4); // zero codebook
        writer.write(7, 3); // escaped length, requires a continuation
        writer.write(0, 3); // would cover eight SFBs
        let config = AsfGroupConfig {
            transform_length: 96,
            transform_index: 0,
            max_sfb: 1,
            windows_in_group: 1,
        };
        let mut reader = BitReader::new(&writer.bytes);
        assert!(matches!(
            decode_asf_entropy(&mut reader, &[config]),
            Err(ParseError::InvalidSyntax("ASF section exceeds maximum SFB"))
        ));
    }
}
