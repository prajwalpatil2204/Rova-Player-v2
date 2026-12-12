package com.ppdev.rovaplayerv2.library

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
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

internal class DecoderProbe {
    private val codecs by lazy {
        runCatching { MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filterNot { it.isEncoder } }.getOrNull()
    }
    private val cache = mutableMapOf<Triple<String, Int?, Int?>, Stream>()

    fun evaluate(stream: Stream): Stream {
        val mime = stream.mime ?: return stream
        if (stream.problem != null) return stream
        if (mime == "audio/raw") return stream.copy(decoder = "PCM · no decoder needed")
        val key = Triple(mime, stream.sampleRate, stream.channels)
        val report = cache.getOrPut(key) { runCatching { find(stream, mime) }.getOrDefault(stream) }
        return stream.copy(decoder = report.decoder, decoderIssue = report.decoderIssue)
    }

    private fun find(stream: Stream, mime: String): Stream {
        val decoders = codecs?.filter { mime in it.supportedTypes } ?: return stream
        if (decoders.isEmpty()) return stream.copy(decoderIssue = "No decoder")
        var channelsFit = false
        for (decoder in decoders) {
            val caps = decoder.getCapabilitiesForType(mime).audioCapabilities ?: continue
            val channels = stream.channels
            if (channels != null && channels > caps.maxInputChannelCount) continue
            channelsFit = true
            if (stream.sampleRate?.let(caps::isSampleRateSupported) != false) {
                return stream.copy(decoder = decoder.name)
            }
        }
        return stream.copy(decoderIssue = if (channelsFit) "Sample rate not supported" else "Too many channels")
    }
}
