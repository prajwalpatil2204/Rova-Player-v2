package com.ppdev.rovaplayerv2.playback

import androidx.annotation.Keep
import java.nio.ByteBuffer

/** Thin JNI owner for the allocation-free Rust PCM16/Float32 EQ, preamp and dynamics engine. */
@Keep
internal object RustAudioEngine {
    private val libraryLoaded: Boolean = try {
        System.loadLibrary("rova_audio_engine")
        true
    } catch (_: LinkageError) {
        false
    } catch (_: SecurityException) {
        false
    }

    @Volatile private var healthy = libraryLoaded
    val available: Boolean get() = healthy

    fun create(sampleRateHz: Int, channels: Int): Long = nativeOr(0L) {
        nativeCreate(sampleRateHz, channels)
    }

    fun configure(
        handle: Long, equalizerEnabled: Boolean, preampEnabled: Boolean,
        preampDb: Float, bandDb: FloatArray, centerReduction: Float, compressorEnabled: Boolean,
    ): Boolean = handle != 0L && nativeOr(false) {
        nativeConfigure(handle, equalizerEnabled, preampEnabled, preampDb, bandDb, centerReduction, compressorEnabled)
    }

    fun process(
        handle: Long, input: ByteBuffer, inputOffset: Int,
        output: ByteBuffer, outputOffset: Int, byteCount: Int,
    ): Int = if (handle == 0L) -1 else nativeOr(-1) {
        nativeProcess(handle, input, inputOffset, output, outputOffset, byteCount)
    }

    fun processFloat32(
        handle: Long, input: ByteBuffer, inputOffset: Int,
        output: ByteBuffer, outputOffset: Int, byteCount: Int,
    ): Int = if (handle == 0L) -1 else nativeOr(-1) {
        nativeProcessFloat32(handle, input, inputOffset, output, outputOffset, byteCount)
    }

    fun reset(handle: Long) {
        if (handle == 0L || !libraryLoaded) return
        try {
            nativeReset(handle)
        } catch (_: LinkageError) {
            healthy = false
        } catch (_: RuntimeException) {
            healthy = false
        }
    }

    fun release(handle: Long) {
        if (handle == 0L || !libraryLoaded) return
        try {
            nativeRelease(handle)
        } catch (_: LinkageError) {
            healthy = false
        } catch (_: RuntimeException) {
            healthy = false
        }
    }

    private inline fun <T> nativeOr(fallback: T, call: () -> T): T {
        if (!healthy) return fallback
        return try {
            call()
        } catch (_: LinkageError) {
            healthy = false
            fallback
        } catch (_: RuntimeException) {
            healthy = false
            fallback
        }
    }

    private external fun nativeCreate(sampleRateHz: Int, channels: Int): Long
    private external fun nativeConfigure(
        handle: Long, equalizerEnabled: Boolean, preampEnabled: Boolean,
        preampDb: Float, bandDb: FloatArray, centerReduction: Float, compressorEnabled: Boolean,
    ): Boolean
    private external fun nativeProcess(
        handle: Long, input: ByteBuffer, inputOffset: Int,
        output: ByteBuffer, outputOffset: Int, byteCount: Int,
    ): Int
    private external fun nativeProcessFloat32(
        handle: Long, input: ByteBuffer, inputOffset: Int,
        output: ByteBuffer, outputOffset: Int, byteCount: Int,
    ): Int
    private external fun nativeReset(handle: Long)
    private external fun nativeRelease(handle: Long)
}
