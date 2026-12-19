package com.ppdev.rovaplayerv2.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ppdev.rovaplayerv2.designsystem.*
import com.ppdev.rovaplayerv2.domain.*
import java.util.Locale

@Composable
fun OutputScreen(outputs: List<AudioOutput>, back: () -> Unit) {
    val active = outputs.firstOrNull { it.active }
    StudioPage("Output & devices", back) {
        Group("Playing through") {
            Text(active?.name ?: "System default", Modifier.padding(top = 16.dp), style = type.titleLarge)
            if (active != null) Capabilities(active)
            Hint(if (active == null) "Android selects the route. The active output hasn't been reported."
                else "Capabilities reported by Android for the media route, not the actual output sample rate.")
        }
        SectionLabel("Connected outputs", Modifier.padding(top = 24.dp, bottom = 8.dp))
        if (outputs.isEmpty()) Hint("No outputs reported by Android.")
        outputs.forEach { device ->
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                val icon = when (device.type) {
                    OutputType.Usb -> RovaIcons.Usb
                    OutputType.Bluetooth -> RovaIcons.Bluetooth
                    OutputType.Wired -> RovaIcons.Headphones
                    OutputType.Speaker -> RovaIcons.Phone
                    OutputType.Other -> RovaIcons.Output
                }
                Glyph(icon, tint = if (device.active) colors.primary else colors.onSurfaceVariant)
                Column(Modifier.weight(1f)) {
                    Text(device.name, style = type.bodyLarge)
                    val rates = device.rates.joinToString(" · ", transform = ::sampleRateLabel)
                    Text(rates.ifEmpty { "Rates not reported" }, style = Measured, color = colors.onSurfaceVariant)
                }
                if (device.active) Glyph(RovaIcons.Check, 18.dp, colors.primary, "Current media route")
            }
            HorizontalDivider()
        }
        Hint("Android chooses the output and may resample audio in the system mixer.")
    }
}

@Composable
private fun Capabilities(device: AudioOutput) {
    InfoRow("Sample rates", device.rates.joinToString(" · ", transform = ::sampleRateLabel).ifEmpty { null })
    InfoRow("Encodings", device.encodings.joinToString(" · ").ifEmpty { null })
    InfoRow("Channels", device.channels.joinToString(" · ").ifEmpty { null })
}

private data class ReportGroup(val title: String, val source: String, val values: List<Pair<String, String?>>)

private fun report(
    track: Track, active: AudioOutput?, settings: Settings, nativeDspAvailable: Boolean,
): List<ReportGroup> {
    val stream = track.stream
    val decoderSource = when (settings.audioDecoder) {
        AudioDecoder.Android -> "Android MediaCodecList"
        AudioDecoder.FFmpeg -> "FFmpeg native build"
    }
    return listOf(
        ReportGroup("Stream", "Read from the file", listOf(
            "Codec" to stream.codec, "Stream MIME" to stream.mime,
            "Sample rate" to stream.sampleRate?.let { "$it Hz" }, "Bit depth" to stream.bitDepth?.let { "$it-bit" },
            "Channels" to stream.channels?.toString(), "Average bitrate" to stream.bitrate?.let { "${it / 1000} kbps" },
            "Duration" to track.durationMs.takeIf { it > 0 }?.let(::clock),
        )),
        ReportGroup("Decode", decoderSource, listOf(
            "Reported decoder" to stream.decoder, "Restriction" to stream.problem,
        ).filterNot { it.first == "Restriction" && it.second == null }),
        ReportGroup("Output path", "Current settings", listOf(
            "Engine" to "Media3 ExoPlayer",
            "Rust DSP" to if (nativeDspAvailable) settings.dsp.description else "Unavailable · bypassed",
            "App volume" to "${(settings.appVolume * 100).toInt()}%",
            "Playback rate" to "${playbackSpeedLabel(settings.playbackSpeed)} · ${settings.pitchSemitones} semitones",
            "PCM output" to when (settings.pcmOutputFormat) {
                PcmOutputFormat.Default -> "Default"
                PcmOutputFormat.Float32 -> "Float 32 requested · where supported"
            },
            "Output" to active?.name,
            "Mixer" to "Android system mixer", "Bit-perfect" to "No",
        )),
        ReportGroup("File", "Storage", listOf(
            "Location" to "${track.folder}/${track.fileName}",
            "Size" to track.size.takeIf { it > 0 }?.let { String.format(Locale.ROOT, "%.1f MB", it / 1_000_000.0) },
        )),
    )
}

@Composable
fun TrackInfoScreen(
    track: Track, outputs: List<AudioOutput>, settings: Settings, nativeDspAvailable: Boolean,
    copy: (String) -> Unit, back: () -> Unit,
) {
    val active = outputs.firstOrNull { it.active }
    val groups = report(track, active, settings, nativeDspAvailable)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        BackBar(back) {
            TextAction("Copy report") {
                copy(buildString {
                    appendLine("${track.title} · ${track.subtitle}")
                    groups.forEach { group ->
                        appendLine("\n${group.title} · ${group.source}")
                        group.values.forEach { (label, value) -> appendLine("$label: ${value ?: "Unknown"}") }
                    }
                })
            }
        }
        Column(Modifier.padding(horizontal = gutter).padding(top = 16.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Artwork(track, Modifier.size(72.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(track.title, style = type.titleLarge)
                    Text(listOfNotNull(track.subtitle, track.number?.let { "Track $it" }).joinToString(" · "),
                        style = type.bodyMedium, color = colors.onSurfaceVariant)
                }
            }
            if (track.stream.problem != null || active?.supports(track.stream) == true) {
                val problem = track.stream.problem
                val color = if (problem != null) colors.error else colors.tertiary
                Row(Modifier.fillMaxWidth().background(color.copy(alpha = .10f), shapes.medium).padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Glyph(if (problem != null) RovaIcons.Warning else RovaIcons.Check, 20.dp, color)
                    Column(Modifier.weight(1f)) {
                        Text(if (problem == null) "Supported on this device" else "Can’t play · $problem", style = type.labelMedium, color = color)
                        if (problem == null) Text("The selected ${settings.audioDecoder.name} decoder and current output report this format as playable.",
                            style = type.labelSmall, color = colors.onSurfaceVariant)
                    }
                }
            }
            groups.forEach { group ->
                Column {
                    Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        SectionLabel(group.title, Modifier.weight(1f))
                        Text(group.source, Modifier.weight(1f), style = type.labelSmall, color = colors.outline, textAlign = TextAlign.End)
                    }
                    group.values.forEach { (key, value) -> InfoRow(key, value); HorizontalDivider() }
                }
            }
            Column(Modifier.background(colors.surfaceContainerLow, shapes.large).padding(16.dp)) {
                SectionLabel("About this report")
                Hint("The codec is read from the audio stream, not the file extension. Unknown means a value wasn’t reported. A lossless source doesn’t imply bit-perfect output.")
            }
        }
    }
}
