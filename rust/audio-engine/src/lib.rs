#![deny(unsafe_op_in_unsafe_fn)]

use std::f64::consts::PI;
use std::ptr;

const BAND_COUNT: usize = 10;
const BAND_FREQUENCIES_HZ: [f64; BAND_COUNT] = [31.0, 62.0, 125.0, 250.0, 500.0, 1_000.0, 2_000.0, 4_000.0, 8_000.0, 16_000.0];
const MAX_CHANNELS: usize = 8;
const MAX_GAIN_DB: f32 = 12.0;
const MIN_GAIN_DB: f32 = -12.0;

/// One RBJ peaking-EQ filter using transposed direct form II.
/// The delay state is independent for every channel and allocated before the callback runs.
#[derive(Clone, Copy, Debug)]
struct Biquad {
    b0: f32,
    b1: f32,
    b2: f32,
    a1: f32,
    a2: f32,
    z1: [f32; MAX_CHANNELS],
    z2: [f32; MAX_CHANNELS],
    active: bool,
}

impl Biquad {
    fn bypass() -> Self {
        Self {
            b0: 1.0,
            b1: 0.0,
            b2: 0.0,
            a1: 0.0,
            a2: 0.0,
            z1: [0.0; MAX_CHANNELS],
            z2: [0.0; MAX_CHANNELS],
            active: false,
        }
    }

    fn peaking(frequency_hz: f64, gain_db: f32, sample_rate_hz: u32) -> Self {
        if gain_db == 0.0 || frequency_hz * 2.0 >= f64::from(sample_rate_hz) {
            return Self::bypass();
        }

        // RBJ peaking filter with Q = 1 / sqrt(2).
        let amplitude = 10.0_f64.powf(f64::from(gain_db) / 40.0);
        let omega = 2.0 * PI * frequency_hz / f64::from(sample_rate_hz);
        let alpha = omega.sin() / (2.0 * 2.0_f64.sqrt());
        let cos_omega = omega.cos();
        let a0 = 1.0 + alpha / amplitude;

        Self {
            b0: ((1.0 + alpha * amplitude) / a0) as f32,
            b1: (-2.0 * cos_omega / a0) as f32,
            b2: ((1.0 - alpha * amplitude) / a0) as f32,
            a1: (-2.0 * cos_omega / a0) as f32,
            a2: ((1.0 - alpha / amplitude) / a0) as f32,
            z1: [0.0; MAX_CHANNELS],
            z2: [0.0; MAX_CHANNELS],
            active: true,
        }
    }

    #[inline]
    fn process(&mut self, input: f32, channel: usize) -> f32 {
        if !self.active {
            return input;
        }
        let output = self.b0 * input + self.z1[channel];
        self.z1[channel] = self.b1 * input - self.a1 * output + self.z2[channel];
        self.z2[channel] = self.b2 * input - self.a2 * output;
        output
    }

    fn reset(&mut self) {
        self.z1.fill(0.0);
        self.z2.fill(0.0);
    }
}

/// Interleaved PCM processing core. Construct and configure away from per-sample work;
/// both the PCM16 and PCM Float32 process paths allocate nothing.
struct Engine {
    sample_rate_hz: u32,
    channels: usize,
    gain: f32,
    center_reduction: f32,
    compressor_enabled: bool,
    compressor_envelope: f32,
    compressor_attack: f32,
    compressor_release: f32,
    filters: [Biquad; BAND_COUNT],
}

impl Engine {
    fn new(sample_rate_hz: u32, channels: usize) -> Self {
        let rate = f64::from(sample_rate_hz.max(1));
        Self {
            sample_rate_hz,
            channels,
            gain: 1.0,
            center_reduction: 0.0,
            compressor_enabled: false,
            compressor_envelope: 0.0,
            compressor_attack: (-1.0 / (0.005 * rate)).exp() as f32,
            compressor_release: (-1.0 / (0.080 * rate)).exp() as f32,
            filters: [Biquad::bypass(); BAND_COUNT],
        }
    }

    fn configure(
        &mut self,
        equalizer_enabled: bool,
        preamp_enabled: bool,
        preamp_db: f32,
        bands_db: &[f32; BAND_COUNT],
        center_reduction: f32,
        compressor_enabled: bool,
    ) -> bool {
        if !preamp_db.is_finite()
            || !(MIN_GAIN_DB..=MAX_GAIN_DB).contains(&preamp_db)
            || !center_reduction.is_finite()
            || !(0.0..=1.0).contains(&center_reduction)
            || bands_db.iter().any(|gain| {
                !gain.is_finite() || !(MIN_GAIN_DB..=MAX_GAIN_DB).contains(gain)
            })
        {
            return false;
        }

        self.gain = if preamp_enabled {
            10.0_f32.powf(preamp_db / 20.0)
        } else {
            1.0
        };
        self.center_reduction = center_reduction;
        self.compressor_enabled = compressor_enabled;
        if !compressor_enabled {
            self.compressor_envelope = 0.0;
        }
        self.filters = std::array::from_fn(|i| {
            if equalizer_enabled {
                Biquad::peaking(BAND_FREQUENCIES_HZ[i], bands_db[i], self.sample_rate_hz)
            } else {
                Biquad::bypass()
            }
        });
        true
    }

    /// Applies stereo mid attenuation, preamp/EQ, then a linked-peak 4:1 compressor.
    /// The frame buffer and all filter/envelope state are fixed-size and allocated up front.
    #[inline]
    fn process_frame(&mut self, samples: &mut [f32; MAX_CHANNELS]) {
        if self.channels >= 2 && self.center_reduction > 0.0 {
            let left = samples[0];
            let right = samples[1];
            let mid = (left + right) * 0.5 * (1.0 - self.center_reduction);
            let side = (left - right) * 0.5;
            samples[0] = mid + side;
            samples[1] = mid - side;
        }

        let mut peak = 0.0_f32;
        for (channel, sample) in samples.iter_mut().enumerate().take(self.channels) {
            let mut processed = *sample * self.gain;
            for filter in &mut self.filters {
                processed = filter.process(processed, channel);
            }
            *sample = processed;
            peak = peak.max(processed.abs());
        }

        if self.compressor_enabled {
            let coefficient = if peak > self.compressor_envelope {
                self.compressor_attack
            } else {
                self.compressor_release
            };
            self.compressor_envelope =
                coefficient * self.compressor_envelope + (1.0 - coefficient) * peak;
            const THRESHOLD: f32 = 0.5;
            const RATIO: f32 = 4.0;
            if self.compressor_envelope > THRESHOLD {
                let compressed = THRESHOLD + (self.compressor_envelope - THRESHOLD) / RATIO;
                let reduction = compressed / self.compressor_envelope;
                for sample in samples.iter_mut().take(self.channels) {
                    *sample *= reduction;
                }
            }
        }
    }

    fn process(&mut self, input: &[u8], output: &mut [u8]) -> bool {
        let sample_size = std::mem::size_of::<i16>();
        let frame_size = self.channels * sample_size;
        if input.len() != output.len() || frame_size == 0 || input.len() % frame_size != 0 {
            return false;
        }

        let mut samples = [0.0_f32; MAX_CHANNELS];
        for (source, destination) in input
            .chunks_exact(frame_size)
            .zip(output.chunks_exact_mut(frame_size))
        {
            for (channel, sample) in samples.iter_mut().enumerate().take(self.channels) {
                let offset = channel * sample_size;
                *sample = f32::from(i16::from_ne_bytes([source[offset], source[offset + 1]])) / 32_768.0;
            }
            self.process_frame(&mut samples);
            for (channel, sample) in samples.iter().enumerate().take(self.channels) {
                let offset = channel * sample_size;
                let pcm = (*sample * 32_768.0).round();
                let clipped = pcm.clamp(f32::from(i16::MIN), f32::from(i16::MAX)) as i16;
                destination[offset..offset + sample_size].copy_from_slice(&clipped.to_ne_bytes());
            }
        }
        true
    }

    /// Processes interleaved native-endian IEEE-754 PCM Float32 samples.
    fn process_float32(&mut self, input: &[u8], output: &mut [u8]) -> bool {
        let sample_size = std::mem::size_of::<f32>();
        let frame_size = self.channels * sample_size;
        if input.len() != output.len() || frame_size == 0 || input.len() % frame_size != 0 {
            return false;
        }

        let mut samples = [0.0_f32; MAX_CHANNELS];
        for (source, destination) in input
            .chunks_exact(frame_size)
            .zip(output.chunks_exact_mut(frame_size))
        {
            for (channel, sample) in samples.iter_mut().enumerate().take(self.channels) {
                let offset = channel * sample_size;
                let decoded = f32::from_ne_bytes([
                    source[offset], source[offset + 1], source[offset + 2], source[offset + 3],
                ]);
                // Android PCM Float is normalized. Sanitize malformed non-finite samples before
                // they can poison persistent filter/compressor history.
                *sample = if decoded.is_finite() { decoded.clamp(-1.0, 1.0) } else { 0.0 };
            }
            self.process_frame(&mut samples);
            for (channel, sample) in samples.iter().enumerate().take(self.channels) {
                let offset = channel * sample_size;
                let clipped = if sample.is_finite() { sample.clamp(-1.0, 1.0) } else { 0.0 };
                destination[offset..offset + sample_size].copy_from_slice(&clipped.to_ne_bytes());
            }
        }
        true
    }

    fn reset(&mut self) {
        for filter in &mut self.filters {
            filter.reset();
        }
        self.compressor_envelope = 0.0;
    }
}

/// Opaque native handle passed across the JNI bridge.
#[repr(C)]
pub struct RovaAudioEngine {
    inner: Engine,
}

/// Creates an opaque handle owned by the caller. Release it exactly once with
/// `rova_audio_engine_destroy`; use a handle from only one audio-processing thread at a time.
#[no_mangle]
pub extern "C" fn rova_audio_engine_create(sample_rate_hz: u32, channels: u32) -> *mut RovaAudioEngine {
    let channels = channels as usize;
    if sample_rate_hz == 0 || channels == 0 || channels > MAX_CHANNELS {
        return ptr::null_mut();
    }
    Box::into_raw(Box::new(RovaAudioEngine {
        inner: Engine::new(sample_rate_hz, channels),
    }))
}

/// # Safety
/// `engine` must be a live handle returned by `rova_audio_engine_create`; `band_db` must point to
/// at least ten readable floats for the duration of the call. `center_reduction` must be normalized
/// to 0..=1; set it to zero to bypass stereo center reduction.
#[no_mangle]
pub unsafe extern "C" fn rova_audio_engine_configure(
    engine: *mut RovaAudioEngine,
    equalizer_enabled: u8,
    preamp_enabled: u8,
    preamp_db: f32,
    band_db: *const f32,
    band_count: usize,
    center_reduction: f32,
    compressor_enabled: u8,
) -> i32 {
    if engine.is_null() || band_db.is_null() || band_count != BAND_COUNT {
        return -1;
    }
    // SAFETY: Both pointers and the exact array length are part of this FFI function's contract.
    let bands = unsafe { std::slice::from_raw_parts(band_db, BAND_COUNT) };
    let mut gains = [0.0_f32; BAND_COUNT];
    gains.copy_from_slice(bands);
    // SAFETY: The live engine pointer is part of this FFI function's contract.
    let engine = unsafe { &mut *engine };
    if engine.inner.configure(
        equalizer_enabled != 0,
        preamp_enabled != 0,
        preamp_db,
        &gains,
        center_reduction,
        compressor_enabled != 0,
    ) {
        0
    } else {
        -1
    }
}

/// Processes interleaved native-endian signed PCM16 bytes through the configured DSP.
/// Returns the number of bytes written, or `-1` when the engine or buffers are invalid.
///
/// # Safety
/// `engine` must be live. `input` and `output` must each address `byte_count` readable/writable
/// bytes respectively, remain valid for the call, and not overlap.
#[no_mangle]
pub unsafe extern "C" fn rova_audio_engine_process(
    engine: *mut RovaAudioEngine,
    input: *const u8,
    output: *mut u8,
    byte_count: usize,
) -> i32 {
    if engine.is_null() || (byte_count > 0 && (input.is_null() || output.is_null())) {
        return -1;
    }
    if byte_count == 0 {
        return 0;
    }
    if byte_count > i32::MAX as usize {
        return -1;
    }

    let input_start = input as usize;
    let output_start = output as usize;
    let Some(input_end) = input_start.checked_add(byte_count) else {
        return -1;
    };
    let Some(output_end) = output_start.checked_add(byte_count) else {
        return -1;
    };
    if input_start < output_end && output_start < input_end {
        return -1;
    }

    // SAFETY: Buffer validity, length, and non-overlap are part of this FFI function's contract.
    let input = unsafe { std::slice::from_raw_parts(input, byte_count) };
    // SAFETY: Buffer validity, length, and non-overlap are part of this FFI function's contract.
    let output = unsafe { std::slice::from_raw_parts_mut(output, byte_count) };
    // SAFETY: The live engine pointer is part of this FFI function's contract.
    let engine = unsafe { &mut *engine };
    if engine.inner.process(input, output) {
        byte_count as i32
    } else {
        -1
    }
}

/// Processes interleaved native-endian IEEE-754 PCM Float32 bytes through the configured DSP.
/// Returns the number of bytes written, or `-1` when the engine or buffers are invalid.
///
/// # Safety
/// `engine` must be a live handle returned by `rova_audio_engine_create`; `input` and `output`
/// must each address `byte_count` readable/writable bytes respectively, remain valid for the call,
/// and not overlap.
#[no_mangle]
pub unsafe extern "C" fn rova_audio_engine_process_float32(
    engine: *mut RovaAudioEngine,
    input: *const u8,
    output: *mut u8,
    byte_count: usize,
) -> i32 {
    if engine.is_null() || (byte_count > 0 && (input.is_null() || output.is_null())) {
        return -1;
    }
    if byte_count == 0 {
        return 0;
    }
    if byte_count > i32::MAX as usize {
        return -1;
    }

    let input_start = input as usize;
    let output_start = output as usize;
    let Some(input_end) = input_start.checked_add(byte_count) else {
        return -1;
    };
    let Some(output_end) = output_start.checked_add(byte_count) else {
        return -1;
    };
    if input_start < output_end && output_start < input_end {
        return -1;
    }

    // SAFETY: Buffer validity, length, and non-overlap are part of this FFI function's contract.
    let input = unsafe { std::slice::from_raw_parts(input, byte_count) };
    // SAFETY: Buffer validity, length, and non-overlap are part of this FFI function's contract.
    let output = unsafe { std::slice::from_raw_parts_mut(output, byte_count) };
    // SAFETY: The live engine pointer is part of this FFI function's contract.
    let engine = unsafe { &mut *engine };
    if engine.inner.process_float32(input, output) {
        byte_count as i32
    } else {
        -1
    }
}

/// # Safety
/// `engine` must be a live handle returned by `rova_audio_engine_create`.
#[no_mangle]
pub unsafe extern "C" fn rova_audio_engine_reset(engine: *mut RovaAudioEngine) {
    if let Some(engine) = unsafe { engine.as_mut() } {
        engine.inner.reset();
    }
}

/// # Safety
/// `engine` must be a live handle returned by `rova_audio_engine_create` and may not be used after
/// this function returns.
#[no_mangle]
pub unsafe extern "C" fn rova_audio_engine_destroy(engine: *mut RovaAudioEngine) {
    if !engine.is_null() {
        // SAFETY: The ownership contract requires this allocation to be released exactly once.
        drop(unsafe { Box::from_raw(engine) });
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn samples_to_bytes(samples: &[i16]) -> Vec<u8> {
        samples.iter().flat_map(|sample| sample.to_ne_bytes()).collect()
    }

    fn bytes_to_samples(bytes: &[u8]) -> Vec<i16> {
        bytes
            .chunks_exact(2)
            .map(|sample| i16::from_ne_bytes([sample[0], sample[1]]))
            .collect()
    }

    fn float_samples_to_bytes(samples: &[f32]) -> Vec<u8> {
        samples.iter().flat_map(|sample| sample.to_ne_bytes()).collect()
    }

    fn bytes_to_float_samples(bytes: &[u8]) -> Vec<f32> {
        bytes
            .chunks_exact(4)
            .map(|sample| f32::from_ne_bytes([sample[0], sample[1], sample[2], sample[3]]))
            .collect()
    }

    #[test]
    fn bypass_is_bit_exact_for_interleaved_pcm16() {
        let samples = [i16::MIN, -12_000, -1, 0, 1, 900, i16::MAX, 17];
        let input = samples_to_bytes(&samples);
        let mut output = vec![0; input.len()];
        let mut engine = Engine::new(48_000, 2);
        assert!(engine.process(&input, &mut output));
        assert_eq!(input, output);
    }

    #[test]
    fn preamp_scales_and_saturates_pcm16() {
        let input = samples_to_bytes(&[1_000, -2_000, 20_000, -20_000]);
        let mut output = vec![0; input.len()];
        let mut engine = Engine::new(48_000, 2);
        let flat = [0.0; BAND_COUNT];
        assert!(engine.configure(false, true, 6.0, &flat, 0.0, false));
        assert!(engine.process(&input, &mut output));
        let output = bytes_to_samples(&output);
        assert_eq!(output[0], 1_995);
        assert_eq!(output[1], -3_991);
        assert_eq!(output[2], i16::MAX);
        assert_eq!(output[3], i16::MIN);
    }

    #[test]
    fn stereo_center_reduction_cancels_center_and_preserves_side_content() {
        let input = samples_to_bytes(&[8_000, 8_000, 8_000, -8_000]);
        let mut output = vec![0; input.len()];
        let mut engine = Engine::new(48_000, 2);
        let flat = [0.0; BAND_COUNT];
        assert!(engine.configure(false, false, 0.0, &flat, 1.0, false));
        assert!(engine.process(&input, &mut output));
        assert_eq!(bytes_to_samples(&output), [0, 0, 8_000, -8_000]);
    }

    #[test]
    fn compressor_reduces_sustained_peaks_with_linked_stereo_gain() {
        let input_samples = (0..20_000).flat_map(|_| [0.8_f32, -0.8_f32]).collect::<Vec<_>>();
        let input = float_samples_to_bytes(&input_samples);
        let mut output = vec![0; input.len()];
        let mut engine = Engine::new(48_000, 2);
        let flat = [0.0; BAND_COUNT];
        assert!(engine.configure(false, false, 0.0, &flat, 0.0, true));
        assert!(engine.process_float32(&input, &mut output));
        let output = bytes_to_float_samples(&output);
        let left = output[output.len() - 2];
        let right = output[output.len() - 1];
        assert!(left > 0.45 && left < 0.7, "compressed left sample was {left}");
        assert!((left + right).abs() < 1e-6, "linked compressor changed stereo balance");
    }

    #[test]
    fn pcm16_compressor_uses_the_same_normalized_threshold_as_float32() {
        let input = samples_to_bytes(&(0..20_000).flat_map(|_| [26_214_i16, -26_214_i16]).collect::<Vec<_>>());
        let mut output = vec![0; input.len()];
        let mut engine = Engine::new(48_000, 2);
        let flat = [0.0; BAND_COUNT];
        assert!(engine.configure(false, false, 0.0, &flat, 0.0, true));
        assert!(engine.process(&input, &mut output));
        let output = bytes_to_samples(&output);
        let left = output[output.len() - 2];
        let right = output[output.len() - 1];
        assert!((14_000..22_000).contains(&left), "compressed PCM16 sample was {left}");
        assert_eq!(i32::from(left) + i32::from(right), 0);
    }

    #[test]
    fn bypass_is_bit_exact_for_interleaved_float32() {
        let samples = [-1.0, -0.5, -0.0, 0.0, 0.1, 0.5, 1.0, 0.75];
        let input = float_samples_to_bytes(&samples);
        let mut output = vec![0; input.len()];
        let mut engine = Engine::new(48_000, 2);
        assert!(engine.process_float32(&input, &mut output));
        assert_eq!(input, output);
    }

    #[test]
    fn float32_preamp_scales_without_integer_quantization_and_clips() {
        let input = float_samples_to_bytes(&[0.25, -0.5, 0.75, -1.0]);
        let mut output = vec![0; input.len()];
        let mut engine = Engine::new(48_000, 2);
        let flat = [0.0; BAND_COUNT];
        assert!(engine.configure(false, true, 6.0, &flat, 0.0, false));
        assert!(engine.process_float32(&input, &mut output));
        let output = bytes_to_float_samples(&output);
        assert!((output[0] - 0.498_815).abs() < 0.001);
        assert!((output[1] + 0.997_63).abs() < 0.001);
        assert_eq!(output[2], 1.0);
        assert_eq!(output[3], -1.0);
    }

    #[test]
    fn float32_sanitizes_non_finite_samples_and_rejects_partial_frames() {
        let input = float_samples_to_bytes(&[f32::NAN, f32::INFINITY, f32::NEG_INFINITY, 0.25]);
        let mut output = vec![0; input.len()];
        let mut engine = Engine::new(48_000, 2);
        let flat = [0.0; BAND_COUNT];
        assert!(engine.configure(false, true, 6.0, &flat, 0.0, false));
        assert!(engine.process_float32(&input, &mut output));
        let output = bytes_to_float_samples(&output);
        assert_eq!(&output[..3], &[0.0, 0.0, 0.0]);
        assert!((output[3] - 0.498_815).abs() < 0.001);

        let mut short_output = [0_u8; 7];
        assert!(!engine.process_float32(&[0; 7], &mut short_output));
    }

    #[test]
    fn band_filters_are_finite_independent_and_skip_frequencies_above_nyquist() {
        let mut engine = Engine::new(22_050, 2);
        let gains = [0.0, 0.0, 0.0, -8.0, 0.0, 0.0, 0.0, 0.0, 0.0, 12.0];
        assert!(engine.configure(true, false, 0.0, &gains, 0.0, false));
        let samples = (0..4_000)
            .map(|i| if i % 2 == 0 { 16_000 } else { -16_000 })
            .collect::<Vec<i16>>();
        let input = samples_to_bytes(&samples);
        let mut output = vec![0; input.len()];
        assert!(engine.process(&input, &mut output));
        let output = bytes_to_samples(&output);
        assert_eq!(output.len(), samples.len());
        assert!(output.iter().any(|sample| *sample != 16_000 && *sample != -16_000));
        assert!(!engine.filters[9].active);
        assert!(engine.filters.iter().all(|filter| {
            filter.b0.is_finite() && filter.b1.is_finite() && filter.b2.is_finite()
                && filter.a1.is_finite() && filter.a2.is_finite()
        }));
    }

    #[test]
    fn invalid_configuration_and_partial_frames_are_rejected() {
        let mut engine = Engine::new(48_000, 2);
        let mut output = [0; 3];
        assert!(!engine.process(&[0; 3], &mut output));
        let mut bands = [0.0; BAND_COUNT];
        bands[3] = f32::NAN;
        assert!(!engine.configure(true, false, 0.0, &bands, 0.0, false));
        bands[3] = 12.5;
        assert!(!engine.configure(true, false, 0.0, &bands, 0.0, false));
        bands[3] = 0.0;
        assert!(!engine.configure(false, false, 0.0, &bands, f32::NAN, false));
        assert!(!engine.configure(false, false, 0.0, &bands, 1.01, false));
    }

    #[test]
    fn reset_clears_filter_history() {
        let mut engine = Engine::new(48_000, 1);
        let mut bands = [0.0; BAND_COUNT];
        bands[2] = 6.0;
        assert!(engine.configure(true, false, 0.0, &bands, 0.0, false));
        let impulse = samples_to_bytes(&[i16::MAX]);
        let mut output = [0; 2];
        assert!(engine.process(&impulse, &mut output));
        engine.reset();
        let silence = samples_to_bytes(&[0]);
        assert!(engine.process(&silence, &mut output));
        assert_eq!(bytes_to_samples(&output), [0]);
    }

    #[test]
    fn ffi_rejects_invalid_engine_parameters_and_null_handles() {
        assert!(rova_audio_engine_create(0, 2).is_null());
        assert!(rova_audio_engine_create(48_000, 0).is_null());
        assert!(rova_audio_engine_create(48_000, (MAX_CHANNELS + 1) as u32).is_null());

        let bands = [0.0; BAND_COUNT];
        // SAFETY: A null engine is explicitly checked before any pointer dereference.
        let result = unsafe {
            rova_audio_engine_configure(ptr::null_mut(), 0, 0, 0.0, bands.as_ptr(), BAND_COUNT, 0.0, 0)
        };
        assert_eq!(result, -1);
    }

    #[test]
    fn ffi_round_trip_preserves_bypass_pcm_and_releases_the_handle() {
        let handle = rova_audio_engine_create(48_000, 2);
        assert!(!handle.is_null());
        let input = samples_to_bytes(&[i16::MIN, -1, 0, i16::MAX]);
        let mut output = vec![0; input.len()];
        // SAFETY: The engine is live; both buffers are valid, equal-length, and non-overlapping.
        let written = unsafe {
            rova_audio_engine_process(handle, input.as_ptr(), output.as_mut_ptr(), input.len())
        };
        assert_eq!(written, input.len() as i32);
        assert_eq!(output, input);
        // SAFETY: This test owns the handle and destroys it exactly once.
        unsafe { rova_audio_engine_destroy(handle) };
    }

    #[test]
    fn ffi_round_trip_preserves_bypass_float32() {
        let handle = rova_audio_engine_create(48_000, 2);
        assert!(!handle.is_null());
        let input = float_samples_to_bytes(&[-1.0, -0.25, 0.0, 0.75]);
        let mut output = vec![0; input.len()];
        // SAFETY: The engine is live; both buffers are valid, equal-length, and non-overlapping.
        let written = unsafe {
            rova_audio_engine_process_float32(
                handle,
                input.as_ptr(),
                output.as_mut_ptr(),
                input.len(),
            )
        };
        assert_eq!(written, input.len() as i32);
        assert_eq!(output, input);
        // SAFETY: This test owns the handle and destroys it exactly once.
        unsafe { rova_audio_engine_destroy(handle) };
    }
}
