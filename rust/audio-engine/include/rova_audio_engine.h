#ifndef ROVA_AUDIO_ENGINE_H
#define ROVA_AUDIO_ENGINE_H

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef struct RovaAudioEngine RovaAudioEngine;

enum { ROVA_AUDIO_ENGINE_BAND_COUNT = 10 };

RovaAudioEngine *rova_audio_engine_create(uint32_t sample_rate_hz, uint32_t channels);
int32_t rova_audio_engine_configure(
    RovaAudioEngine *engine,
    uint8_t equalizer_enabled,
    uint8_t preamp_enabled,
    float preamp_db,
    const float *band_db,
    size_t band_count,
    /* Normalized 0..1 attenuation of centered stereo content; zero bypasses it. */
    float center_reduction,
    uint8_t compressor_enabled);
/* Interleaved native-endian signed PCM16. Input and output must not overlap. */
int32_t rova_audio_engine_process(
    RovaAudioEngine *engine,
    const uint8_t *input,
    uint8_t *output,
    size_t byte_count);
/* Interleaved native-endian IEEE-754 PCM Float32, normalized to [-1, 1]. */
int32_t rova_audio_engine_process_float32(
    RovaAudioEngine *engine,
    const uint8_t *input,
    uint8_t *output,
    size_t byte_count);
void rova_audio_engine_reset(RovaAudioEngine *engine);
void rova_audio_engine_destroy(RovaAudioEngine *engine);

#ifdef __cplusplus
}
#endif

#endif
