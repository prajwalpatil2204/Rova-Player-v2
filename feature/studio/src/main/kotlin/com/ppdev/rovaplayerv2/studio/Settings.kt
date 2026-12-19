package com.ppdev.rovaplayerv2.studio

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ppdev.rovaplayerv2.designsystem.*
import com.ppdev.rovaplayerv2.domain.AudioDecoder
import com.ppdev.rovaplayerv2.domain.PcmOutputFormat
import com.ppdev.rovaplayerv2.domain.Settings
import com.ppdev.rovaplayerv2.domain.ThemeMode
import com.ppdev.rovaplayerv2.domain.count

@Composable
fun SettingsScreen(
    settings: Settings, change: (Settings) -> Unit, folderCount: Int, scanning: Boolean,
    folders: () -> Unit, rescan: () -> Unit, effects: () -> Unit, studio: () -> Unit,
    devices: () -> Unit, notifications: () -> Unit, licenses: () -> Unit, back: () -> Unit,
) {
    StudioPage("Settings", back) {
        Group("Appearance") {
            Row(Modifier.fillMaxWidth().padding(vertical = 14.dp).background(colors.surfaceContainer, CircleShape)
                .padding(4.dp).selectableGroup()) {
                ThemeMode.entries.forEach { mode ->
                    val selected = settings.theme == mode
                    Box(Modifier.weight(1f).heightIn(min = 48.dp)
                        .background(if (selected) colors.surfaceContainerLow else Color.Transparent, CircleShape)
                        .selectable(selected, role = Role.RadioButton, onClick = { change(settings.copy(theme = mode)) }),
                        contentAlignment = Alignment.Center) {
                        Text(mode.name, style = type.labelMedium, textAlign = TextAlign.Center,
                            color = if (selected) colors.onSurface else colors.onSurfaceVariant)
                    }
                }
            }
            ToggleRow("Tint player with artwork", "Mix the cover’s colour into Now Playing and album details.", settings.tintArtwork) {
                change(settings.copy(tintArtwork = it))
            }
            if (Build.VERSION.SDK_INT >= 31) ToggleRow("Use wallpaper colours", "Replace the amber accent with Material You.", settings.wallpaperColors) {
                change(settings.copy(wallpaperColors = it))
            }
        }
        Group("Library") {
            MenuRow("Music folders", "${count(folderCount, "folder")} · chosen with the system picker", onClick = folders)
            HorizontalDivider()
            if (scanning) Hint("Scanning music…") else MenuRow("Rescan library", "Find new songs and update tags", onClick = rescan)
            HorizontalDivider()
            ToggleRow("Show format in song lists", "Codec tags from the stream", settings.showFormats) {
                change(settings.copy(showFormats = it))
            }
        }
        Group("Playback") {
            Row(Modifier.fillMaxWidth().padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Application volume", Modifier.weight(1f), style = type.labelLarge, color = colors.onSurface)
                Text("${(settings.appVolume * 100).toInt()}%", style = Measured, color = colors.primary)
            }
            AudioSlider(
                settings.appVolume,
                "Application volume",
                "${(settings.appVolume * 100).toInt()} percent",
                Modifier.fillMaxWidth(),
                range = 0f..1f,
                step = .01f,
                bipolar = false,
                onChange = { change(settings.copy(appVolume = it)) },
            )
            Hint("Changes Rova's playback level only; Android's system media volume is unchanged.")
            HorizontalDivider()
            MenuRow("Headphones and interruptions", "Audio focus and pause on disconnect", onClick = effects)
            HorizontalDivider()
            MenuRow("Notifications", "Manage playback controls in Android", onClick = notifications)
        }
        Group("Audio") {
            Text(
                "Choose one decoder. Unsupported streams are filtered; Rova won’t fall back to the other engine.",
                Modifier.padding(top = 12.dp), style = type.bodyMedium, color = colors.onSurfaceVariant,
            )
            val decoders = listOf(AudioDecoder.Android, AudioDecoder.FFmpeg)
            ChoiceChips(
                labels = listOf("Android", "FFmpeg"),
                selected = decoders.indexOf(settings.audioDecoder),
                modifier = Modifier.padding(vertical = 10.dp),
            ) { index -> change(settings.copy(audioDecoder = decoders[index])) }
            Text(
                "PCM output format",
                Modifier.padding(top = 8.dp), style = type.labelLarge, color = colors.onSurface,
            )
            Text(
                "Default uses Media3’s normal output. Float 32 requests floating-point PCM where the decoder and output path support it; Android may still convert it.",
                Modifier.padding(top = 4.dp), style = type.bodySmall, color = colors.onSurfaceVariant,
            )
            val pcmFormats = listOf(PcmOutputFormat.Default, PcmOutputFormat.Float32)
            ChoiceChips(
                labels = listOf("Default", "Float 32"),
                selected = pcmFormats.indexOf(settings.pcmOutputFormat),
                modifier = Modifier.padding(vertical = 10.dp),
            ) { index -> change(settings.copy(pcmOutputFormat = pcmFormats[index])) }
            Hint("Rova currently outputs through Media3 AudioTrack and Android's system mixer. Exclusive USB/DoP/Native DSD and forced hardware sample rates aren't supported.")
            HorizontalDivider()
            MenuRow("Audio Studio", "Equalizer, DSP chain, output and formats", onClick = studio)
            HorizontalDivider()
            MenuRow("Device audio capabilities", "Outputs and formats reported by Android", onClick = devices)
        }
        Group("About") {
            InfoRow("Rova Player", "1.0")
            HorizontalDivider()
            MenuRow("Open-source licences", "AndroidX, Kotlin and fonts", onClick = licenses)
        }
    }
}
