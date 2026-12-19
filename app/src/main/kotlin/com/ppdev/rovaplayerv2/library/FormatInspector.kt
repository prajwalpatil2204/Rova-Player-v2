package com.ppdev.rovaplayerv2.library

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import androidx.media3.decoder.ffmpeg.FfmpegLibrary
import com.ppdev.rovaplayerv2.domain.AudioDecoder
import com.ppdev.rovaplayerv2.domain.Stream

internal fun inspectStream(context: Context, uri: Uri): Stream {
    val extractor = MediaExtractor()
    return try {
        extractor.setDataSource(context, uri, null)
        val audio = (0 until extractor.trackCount).asSequence().map(extractor::getTrackFormat)
            .firstOrNull { it.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: return Stream()
        fun field(key: String) = runCatching { audio.getInteger(key) }.getOrNull()?.takeIf { it > 0 }
        val mime = audio.getString(MediaFormat.KEY_MIME)
        // PCM encoding on a compressed track can describe the decoder output, not the file.
        val pcmBits = if (mime == "audio/raw") when (field(MediaFormat.KEY_PCM_ENCODING)) {
            AudioFormat.ENCODING_PCM_8BIT -> 8
            AudioFormat.ENCODING_PCM_16BIT -> 16
            AudioFormat.ENCODING_PCM_24BIT_PACKED -> 24
            AudioFormat.ENCODING_PCM_FLOAT, AudioFormat.ENCODING_PCM_32BIT -> 32
            else -> null
        } else null
        Stream(
            mime = mime, sampleRate = field(MediaFormat.KEY_SAMPLE_RATE),
            bitDepth = field("bits-per-sample") ?: pcmBits, channels = field(MediaFormat.KEY_CHANNEL_COUNT),
            bitrate = field(MediaFormat.KEY_BIT_RATE),
        )
    } catch (_: Exception) {
        // Media3 can still try to extract a file the platform inspector doesn't understand.
        Stream()
    } finally {
        try { extractor.release() } catch (_: Exception) { /* Preserve the inspection result. */ }
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class DecoderProbe {
    private val codecs by lazy {
        runCatching { MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filterNot { it.isEncoder } }.getOrNull()
    }
    private val cache = mutableMapOf<ProbeKey, Stream>()

    fun evaluate(stream: Stream, backend: AudioDecoder): Stream {
        val mime = stream.mime ?: return stream.copy(decoder = null, decoderIssue = null)
        if (mime == "audio/raw") return stream.copy(decoder = "PCM · no decoder needed", decoderIssue = null)
        val key = ProbeKey(backend, mime, stream.sampleRate, stream.channels)
        val report = cache.getOrPut(key) {
            runCatching {
                when (backend) {
                    AudioDecoder.Android -> findAndroid(stream, mime)
                    AudioDecoder.FFmpeg -> findFfmpeg(stream, mime)
                }
            }.getOrElse {
                stream.copy(
                    decoder = null,
                    decoderIssue = if (backend == AudioDecoder.FFmpeg) "FFmpeg decoder check failed" else "Android decoder check failed",
                )
            }
        }
        return stream.copy(decoder = report.decoder, decoderIssue = report.decoderIssue)
    }

    private fun findAndroid(stream: Stream, mime: String): Stream {
        val availableCodecs = codecs ?: return stream.copy(decoder = null, decoderIssue = "Android decoder list unavailable")
        val decoders = availableCodecs.filter { mime in it.supportedTypes }
        if (decoders.isEmpty()) return stream.copy(decoder = null, decoderIssue = "No Android decoder")
        var channelsFit = false
        for (decoder in decoders) {
            val caps = runCatching { decoder.getCapabilitiesForType(mime).audioCapabilities }.getOrNull() ?: continue
            val channels = stream.channels
            if (channels != null && channels > caps.maxInputChannelCount) continue
            channelsFit = true
            if (stream.sampleRate?.let(caps::isSampleRateSupported) != false) {
                return stream.copy(decoder = decoder.name, decoderIssue = null)
            }
        }
        return stream.copy(
            decoder = null,
            decoderIssue = if (channelsFit) "Sample rate not supported" else "Too many channels",
        )
    }

    private fun findFfmpeg(stream: Stream, mime: String): Stream {
        val decoder = FfmpegLibrary.getDecoderName(mime)
        if (decoder != null) return stream.copy(decoder = decoder, decoderIssue = null)
        val issue = if (FfmpegLibrary.isAvailable()) "Unsupported by this FFmpeg build" else "FFmpeg native library unavailable"
        return stream.copy(decoder = null, decoderIssue = issue)
    }

    private data class ProbeKey(
        val backend: AudioDecoder,
        val mime: String,
        val sampleRate: Int?,
        val channels: Int?,
    )
}
