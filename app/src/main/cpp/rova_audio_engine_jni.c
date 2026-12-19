#include <jni.h>
#include <stdint.h>
#include <stddef.h>

#include "rova_audio_engine.h"

#define BAND_COUNT ROVA_AUDIO_ENGINE_BAND_COUNT

JNIEXPORT jlong JNICALL
Java_com_ppdev_rovaplayerv2_playback_RustAudioEngine_nativeCreate(
    JNIEnv *env, jobject self, jint sample_rate_hz, jint channels) {
    (void)env;
    (void)self;
    if (sample_rate_hz <= 0 || channels <= 0) {
        return 0;
    }
    RovaAudioEngine *engine = rova_audio_engine_create((uint32_t)sample_rate_hz, (uint32_t)channels);
    return (jlong)(intptr_t)engine;
}

JNIEXPORT jboolean JNICALL
Java_com_ppdev_rovaplayerv2_playback_RustAudioEngine_nativeConfigure(
    JNIEnv *env, jobject self, jlong handle, jboolean equalizer_enabled,
    jboolean preamp_enabled, jfloat preamp_db, jfloatArray band_db,
    jfloat center_reduction, jboolean compressor_enabled) {
    (void)self;
    if (handle == 0 || band_db == NULL || (*env)->GetArrayLength(env, band_db) != BAND_COUNT) {
        return JNI_FALSE;
    }
    jfloat gains[BAND_COUNT];
    (*env)->GetFloatArrayRegion(env, band_db, 0, BAND_COUNT, gains);
    if ((*env)->ExceptionCheck(env)) {
        return JNI_FALSE;
    }
    const int32_t result = rova_audio_engine_configure(
        (RovaAudioEngine *)(intptr_t)handle,
        equalizer_enabled == JNI_TRUE,
        preamp_enabled == JNI_TRUE,
        (float)preamp_db,
        gains,
        BAND_COUNT,
        (float)center_reduction,
        compressor_enabled == JNI_TRUE);
    return result == 0 ? JNI_TRUE : JNI_FALSE;
}

typedef int32_t (*RovaAudioProcessFn)(
    RovaAudioEngine *engine,
    const uint8_t *input,
    uint8_t *output,
    size_t byte_count);

static jint process_audio_buffers(
    JNIEnv *env, jlong handle,
    jobject input_buffer, jint input_offset,
    jobject output_buffer, jint output_offset,
    jint byte_count, RovaAudioProcessFn process_fn) {
    if (handle == 0 || input_buffer == NULL || output_buffer == NULL
        || input_offset < 0 || output_offset < 0 || byte_count < 0) {
        return -1;
    }
    const jlong input_capacity = (*env)->GetDirectBufferCapacity(env, input_buffer);
    const jlong output_capacity = (*env)->GetDirectBufferCapacity(env, output_buffer);
    if (input_capacity < 0 || output_capacity < 0
        || (jlong)input_offset + byte_count > input_capacity
        || (jlong)output_offset + byte_count > output_capacity) {
        return -1;
    }
    uint8_t *input = (uint8_t *)(*env)->GetDirectBufferAddress(env, input_buffer);
    uint8_t *output = (uint8_t *)(*env)->GetDirectBufferAddress(env, output_buffer);
    if (input == NULL || output == NULL) {
        return -1;
    }
    return process_fn(
        (RovaAudioEngine *)(intptr_t)handle,
        input + input_offset,
        output + output_offset,
        (size_t)byte_count);
}

JNIEXPORT jint JNICALL
Java_com_ppdev_rovaplayerv2_playback_RustAudioEngine_nativeProcess(
    JNIEnv *env, jobject self, jlong handle,
    jobject input_buffer, jint input_offset,
    jobject output_buffer, jint output_offset,
    jint byte_count) {
    (void)self;
    return process_audio_buffers(
        env, handle, input_buffer, input_offset, output_buffer, output_offset,
        byte_count, rova_audio_engine_process);
}

JNIEXPORT jint JNICALL
Java_com_ppdev_rovaplayerv2_playback_RustAudioEngine_nativeProcessFloat32(
    JNIEnv *env, jobject self, jlong handle,
    jobject input_buffer, jint input_offset,
    jobject output_buffer, jint output_offset,
    jint byte_count) {
    (void)self;
    return process_audio_buffers(
        env, handle, input_buffer, input_offset, output_buffer, output_offset,
        byte_count, rova_audio_engine_process_float32);
}

JNIEXPORT void JNICALL
Java_com_ppdev_rovaplayerv2_playback_RustAudioEngine_nativeReset(
    JNIEnv *env, jobject self, jlong handle) {
    (void)env;
    (void)self;
    if (handle != 0) {
        rova_audio_engine_reset((RovaAudioEngine *)(intptr_t)handle);
    }
}

JNIEXPORT void JNICALL
Java_com_ppdev_rovaplayerv2_playback_RustAudioEngine_nativeRelease(
    JNIEnv *env, jobject self, jlong handle) {
    (void)env;
    (void)self;
    if (handle != 0) {
        rova_audio_engine_destroy((RovaAudioEngine *)(intptr_t)handle);
    }
}
