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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ppdev.rovaplayerv2.designsystem.*
import com.ppdev.rovaplayerv2.domain.*

@Composable
fun StudioScreen(
    track: Track?, outputs: List<AudioOutput>, settings: Settings, nativeDspAvailable: Boolean,
    equalizer: () -> Unit, effects: () -> Unit, devices: () -> Unit, info: () -> Unit,
) {
    val output = outputs.firstOrNull { it.active }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = gutter, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)) {
        ScreenTitle("Audio Studio", if (track != null) "Signal path for ${track.title}" else "Audio processing and output")
        Row(Modifier.fillMaxWidth().background(colors.surfaceContainerLow, shapes.large).padding(4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).background(colors.surfaceContainer, shapes.medium).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SectionLabel("Engine")
                Text(if (nativeDspAvailable) "Media3 · Rust DSP" else "Media3 · DSP bypassed", style = type.labelLarge)
            }
            Column(Modifier.weight(1f).rovaClick(onClick = devices).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SectionLabel("Output")
                Text(output?.name ?: "System default", style = type.labelLarge, color = colors.onSurfaceVariant)
            }
        }
        if (track != null) {
            Column(Modifier.fillMaxWidth().background(colors.surfaceContainerLow, shapes.large)
                .padding(start = 16.dp, end = 12.dp, bottom = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SectionLabel("Signal path", Modifier.weight(1f))
                    TextAction("Details", onClick = info)
                }
                val stages = listOf(
                    "Source" to (track.stream.tag ?: "Unknown"),
                    "Decoder" to (track.stream.problem ?: track.stream.decoder ?: "Unknown"),
                    "DSP chain" to if (nativeDspAvailable) settings.dsp.description else "Bypassed · Rust engine unavailable",
                    "Rate conversion" to "Managed by Android mixer",
                    "Output" to "${output?.name ?: "System default"} · AudioTrack",
                )
                stages.forEachIndexed { i, (title, value) ->
                    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Box(Modifier.fillMaxHeight().width(12.dp), contentAlignment = Alignment.TopCenter) {
                            Box(Modifier.fillMaxHeight().width(2.dp).padding(top = if (i == 0) 8.dp else 0.dp)
                                .then(if (i == stages.lastIndex) Modifier else Modifier.background(colors.surfaceContainerHighest)))
                            Box(Modifier.padding(top = 5.dp).size(10.dp).background(colors.primary, CircleShape))
                        }
                        Column(Modifier.weight(1f).heightIn(min = 52.dp).padding(bottom = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(title, style = type.labelMedium)
                            Text(value, style = Measured.copy(fontSize = 12.sp), color = colors.onSurfaceVariant)
                        }
                    }
                }
            }
        } else Hint("Play a song to see its format and signal path.")
        if (!nativeDspAvailable) Hint("Rust audio engine unavailable. Playback still works, but equalizer and preamp processing are bypassed.")
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Tool("Equalizer", "10-band · Preamp", RovaIcons.Equalizer, equalizer)
                Tool("Effects & DSP", "Chain · Playback", RovaIcons.Studio, effects)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Tool("Output", "Routes · Capabilities", RovaIcons.Output, devices)
                if (track != null) Tool("Track format", "Stream · Decoder", RovaIcons.Info, info)
                else Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun RowScope.Tool(title: String, subtitle: String, icon: Int, onClick: () -> Unit) {
    Column(Modifier.weight(1f).clip(shapes.medium).background(colors.surfaceContainer).rovaClick(onClick = onClick).padding(14.dp)) {
        Glyph(icon, 22.dp, colors.primary)
        Spacer(Modifier.height(12.dp))
        Text(title, style = type.labelLarge)
        Text(subtitle, style = type.labelSmall, color = colors.onSurfaceVariant)
    }
}

@Composable
internal fun Group(title: String, content: @Composable ColumnScope.() -> Unit) {
    SectionLabel(title, Modifier.padding(top = 24.dp, bottom = 10.dp))
    Column(Modifier.fillMaxWidth().background(colors.surfaceContainerLow, shapes.large).padding(horizontal = 16.dp), content = content)
}

@Composable
internal fun StudioPage(title: String, back: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        BackBar(back)
        Column(Modifier.padding(horizontal = gutter).padding(top = 14.dp, bottom = 32.dp)) {
            ScreenTitle(title)
            content()
        }
    }
}

@Composable
fun EffectsScreen(
    settings: Settings, nativeDspAvailable: Boolean, change: (Settings) -> Unit, back: () -> Unit, equalizer: () -> Unit,
) {
    val dsp = settings.dsp
    StudioPage("Effects & DSP", back) {
        Hint(if (nativeDspAvailable) "Rust processes decoded PCM in order. Turn a processor off to bypass it."
            else "The Rust engine isn’t loaded. Playback passes through without DSP processing.")
        Group("Playback rate and pitch") {
            Text("Playback speed", Modifier.padding(top = 12.dp), style = type.labelLarge)
            ChoiceChips(
                labels = playbackSpeeds.map(::playbackSpeedLabel),
                selected = playbackSpeeds.indexOf(settings.playbackSpeed),
                modifier = Modifier.padding(vertical = 8.dp),
            ) { index -> change(settings.copy(playbackSpeed = playbackSpeeds[index])) }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Pitch shift", Modifier.weight(1f), style = type.labelLarge)
                Text("${if (settings.pitchSemitones > 0) "+" else ""}${settings.pitchSemitones} semitones",
                    style = Measured, color = colors.primary)
            }
            AudioSlider(
                settings.pitchSemitones.toFloat(),
                "Pitch shift",
                "${settings.pitchSemitones} semitones",
                Modifier.fillMaxWidth(),
                range = -12f..12f,
                step = 1f,
                onChange = { change(settings.copy(pitchSemitones = it.toInt())) },
            )
            Hint("Media3 adjusts speed and pitch in software; this does not change or guarantee the hardware output sample rate.")
        }
        Group("Processing chain") {
            ToggleRow("1   Preamp", "${gainLabel(dsp.preampDb)} dB", dsp.preampEnabled) {
                change(settings.copy(dsp = dsp.copy(preampEnabled = it)))
            }
            HorizontalDivider()
            ToggleRow("2   Equalizer", "${dsp.preset} · 10 bands", dsp.eqEnabled) {
                change(settings.copy(dsp = dsp.copy(eqEnabled = it)))
            }
            HorizontalDivider()
            ToggleRow("3   Stereo center reduction", "Attenuate centered content in a stereo mix.", dsp.centerReductionEnabled) {
                change(settings.copy(dsp = dsp.copy(centerReductionEnabled = it)))
            }
            if (dsp.centerReductionEnabled) {
                Text("Center reduction · ${(dsp.centerReduction * 100).toInt()}%",
                    Modifier.padding(top = 8.dp), style = type.bodySmall, color = colors.onSurfaceVariant)
                AudioSlider(
                    dsp.centerReduction,
                    "Stereo center reduction",
                    "${(dsp.centerReduction * 100).toInt()} percent",
                    Modifier.fillMaxWidth(),
                    range = 0f..1f,
                    step = .01f,
                    bipolar = false,
                    onChange = { change(settings.copy(dsp = dsp.copy(centerReductionEnabled = true, centerReduction = it))) },
                )
                Hint("This karaoke-style effect only processes the front left and right channels; results depend on the mix.")
            }
            HorizontalDivider()
            ToggleRow("4   Compressor", "Fixed 4:1 compression above −6 dBFS to soften louder peaks.", dsp.compressorEnabled) {
                change(settings.copy(dsp = dsp.copy(compressorEnabled = it)))
            }
            HorizontalDivider()
            MenuRow("Adjust equalizer and preamp", onClick = equalizer)
        }
        Hint(if (nativeDspAvailable) "Rova’s Rust engine processes Media3-decoded PCM16 or Float32. Android still controls final routing and mixing."
            else "The Rust DSP library is not available in this build; the audio sink is currently bypassed.")
        Group("Playback behaviour") {
            ToggleRow("Pause when headphones disconnect", "Pause when a wired or Bluetooth connection is lost.", settings.pauseOnDisconnect) {
                change(settings.copy(pauseOnDisconnect = it))
            }
            HorizontalDivider()
            ToggleRow("Pause for interruptions", "Give up audio focus for calls and navigation prompts.", settings.audioFocus) {
                change(settings.copy(audioFocus = it))
            }
        }
    }
}
