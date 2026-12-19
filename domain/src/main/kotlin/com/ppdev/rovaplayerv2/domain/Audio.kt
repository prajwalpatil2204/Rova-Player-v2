package com.ppdev.rovaplayerv2.domain

enum class Quality { HiRes, Lossless, Lossy }

/** Only extractor results go here. A document provider's MIME type is a discovery hint, not evidence. */
data class Stream(
    val mime: String? = null,
    val sampleRate: Int? = null,
    val bitDepth: Int? = null,
    val channels: Int? = null,
    val bitrate: Int? = null,
    val decoder: String? = null,
    val decoderIssue: String? = null,
) {
    val codec: String? get() = when (mime) {
        "audio/raw" -> "PCM"
        "audio/alac" -> "ALAC"
        "audio/flac" -> "FLAC"
        "audio/mpeg" -> "MP3"
        "audio/aac", "audio/mp4a-latm" -> "AAC"
        "audio/opus" -> "Opus"
        "audio/vorbis" -> "Vorbis"
        "audio/ac3" -> "AC-3"
        "audio/eac3" -> "E-AC-3"
        "audio/eac3-joc" -> "E-AC-3 JOC"
        "audio/ac4" -> "AC-4"
        else -> mime?.removePrefix("audio/")?.uppercase()
    }

    val quality: Quality? get() = when (codec) {
        "FLAC", "ALAC", "PCM" -> sampleRate?.let { if (it > 48_000) Quality.HiRes else Quality.Lossless }
        "MP3", "AAC", "Opus", "Vorbis", "AC-3", "E-AC-3", "E-AC-3 JOC", "AC-4" -> Quality.Lossy
        else -> null
    }

    /** Decoder availability is probed for the selected backend; do not blacklist a codec by name. */
    val problem: String? get() = decoderIssue

    val tag: String? get() = codec?.let {
        val resolution = if (quality == Quality.Lossy) bitrate?.let { b -> "${b / 1000} kbps" }
        else bitDepth?.let { bits -> "$bits-bit" }
        listOfNotNull(it, resolution, sampleRate?.let(::sampleRateLabel)).joinToString(" · ")
    }
}

fun sampleRateLabel(hz: Int) = "${(hz / 1000.0).toString().removeSuffix(".0")} kHz"

enum class OutputType { Usb, Bluetooth, Wired, Speaker, Other }

data class AudioOutput(
    val name: String,
    val type: OutputType,
    val rates: List<Int>,
    val channels: List<Int>,
    val encodings: List<String>,
    val active: Boolean,
) {
    fun supports(stream: Stream): Boolean = active && stream.decoder != null && stream.problem == null &&
        stream.sampleRate in rates && stream.channels in channels && encodings.any { it.startsWith("PCM") }
}

enum class ThemeMode { System, Light, Dark }

enum class AudioDecoder { Android, FFmpeg }

/** Playback-rate presets offered in the compact Sound Studio control. */
val playbackSpeeds = listOf(.90f, .95f, 1f, 1.05f, 1.10f, 1.15f, 1.20f)

fun playbackSpeedLabel(speed: Float) = "×" + String.format(java.util.Locale.ROOT, "%.2f", speed)

/** Preferred PCM encoding offered to Media3's audio sink. The device route may still convert it. */
enum class PcmOutputFormat {
    /** Media3's usual output mode, which uses PCM16 for the sink. */
    Default,

    /** Request normalized IEEE-754 Float32 PCM where the decoder and route support it. */
    Float32,
}

data class Settings(
    val theme: ThemeMode = ThemeMode.Dark,
    val tintArtwork: Boolean = true,
    val wallpaperColors: Boolean = false,
    val showFormats: Boolean = true,
    val pauseOnDisconnect: Boolean = true,
    val audioFocus: Boolean = true,
    val audioDecoder: AudioDecoder = AudioDecoder.Android,
    val pcmOutputFormat: PcmOutputFormat = PcmOutputFormat.Default,
    /** App-local playback volume. This does not change Android's media volume. */
    val appVolume: Float = 1f,
    val playbackSpeed: Float = 1f,
    /** Semitone offset, applied by Media3's time-stretching playback path. */
    val pitchSemitones: Int = 0,
    val dsp: DspSettings = DspSettings(),
) {
    init {
        require(appVolume.isFinite() && appVolume in 0f..1f)
        require(playbackSpeeds.contains(playbackSpeed))
        require(pitchSemitones in -12..12)
    }
}

val bandFrequencies = listOf(31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)
val presets = mapOf(
    "Flat" to List(10) { 0f },
    "Warm" to listOf(3f, 2.5f, 1.5f, .5f, 0f, -.5f, -1f, -1.5f, -2f, -2.5f),
    "Bright" to listOf(-1f, -1f, -.5f, 0f, 0f, .5f, 1.5f, 2.5f, 3.5f, 4f),
    "Vocal" to listOf(-2f, -1.5f, -1f, 0f, 1.5f, 3f, 2.5f, 1f, 0f, -1f),
)

data class DspSettings(
    val eqEnabled: Boolean = false,
    val bands: List<Float> = presets.getValue("Flat"),
    val preampEnabled: Boolean = false,
    val preampDb: Float = 0f,
    val centerReductionEnabled: Boolean = false,
    /** Amount of centered stereo content to attenuate, from 0 (none) to 1 (remove). */
    val centerReduction: Float = .5f,
    val compressorEnabled: Boolean = false,
) {
    init {
        require(bands.size == bandFrequencies.size && bands.all { it.isFinite() && it in -12f..12f })
        require(preampDb.isFinite() && preampDb in -12f..12f)
        require(centerReduction.isFinite() && centerReduction in 0f..1f)
    }

    val preset: String get() = presets.entries.firstOrNull { it.value == bands }?.key ?: "Custom"
    val preamp: Float get() = if (preampEnabled) preampDb else 0f
    val description: String get() = listOfNotNull(
        if (preampEnabled) "Preamp ${gainLabel(preampDb)} dB" else null,
        if (eqEnabled) "EQ · $preset" else null,
        if (centerReductionEnabled) "Center reduction · ${(centerReduction * 100).toInt()}%" else null,
        if (compressorEnabled) "Compressor" else null,
    ).joinToString(" → ").ifEmpty { "Bypassed" }
}

fun gainLabel(db: Float) = (if (db > 0) "+" else "") + db.toString().replace('-', '−')
