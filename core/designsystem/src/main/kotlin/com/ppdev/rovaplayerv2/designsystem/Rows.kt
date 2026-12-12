package com.ppdev.rovaplayerv2.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ppdev.rovaplayerv2.domain.Track
import com.ppdev.rovaplayerv2.domain.clock

@Composable
fun BackBar(onBack: () -> Unit, actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp).padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconAction(RovaIcons.Back, "Back", onClick = onBack)
        Spacer(Modifier.weight(1f))
        actions()
    }
}

@Composable
fun ScreenTitle(title: String, subtitle: String? = null, modifier: Modifier = Modifier, trailing: @Composable () -> Unit = {}) {
    Row(modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, Modifier.semantics { heading() }, style = type.displaySmall)
            if (subtitle != null) Text(subtitle, style = type.bodyMedium, color = colors.onSurfaceVariant)
        }
        trailing()
    }
}

@Composable
fun SectionHeader(title: String, modifier: Modifier = Modifier, seeAll: (() -> Unit)? = null) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f).semantics { heading() }, style = type.titleLarge)
        if (seeAll != null) TextAction("See all", onClick = seeAll)
    }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier, tint: Color = colors.outline) {
    Text(text.uppercase(), modifier.semantics { heading() }, color = tint, style = Overline)
}

@Composable
fun FormatTag(text: String?, compact: Boolean = false) {
    if (text == null) return
    Text(text, Modifier.background(colors.surfaceContainer, shapes.extraSmall).padding(horizontal = 7.dp, vertical = 3.dp),
        color = colors.onSurfaceVariant, style = Measured.copy(fontSize = if (compact) 10.sp else 11.sp, lineHeight = 15.sp))
}

@Composable
fun TrackRow(
    track: Track, isCurrent: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier,
    showFormat: Boolean = false, number: Int? = null, subtitle: String = track.subtitle,
    trailing: (@Composable () -> Unit)? = null,
) {
    val problem = track.stream.problem
    val titleColor = when {
        isCurrent -> colors.primary
        problem != null -> colors.onSurfaceVariant
        else -> colors.onSurface
    }
    Row(modifier.fillMaxWidth().heightIn(min = if (number != null) 52.dp else 64.dp).rovaClick(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (number == null) Artwork(track, Modifier.size(48.dp), shapes.small)
        if (isCurrent) Glyph(RovaIcons.Level, 18.dp, titleColor, "Current song")
        else if (number != null) Text("$number", Modifier.widthIn(min = 20.dp), style = Measured, color = colors.outline, textAlign = TextAlign.End)
        Column(Modifier.weight(1f).padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(track.title, style = if (isCurrent) type.titleMedium else type.bodyLarge,
                color = titleColor, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (problem != null) Text("Can’t play · $problem", style = type.bodyMedium, color = colors.error)
            else if (number == null) Text(subtitle, style = type.bodyMedium, color = colors.onSurfaceVariant,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (number != null && track.durationMs > 0) {
            Text(clock(track.durationMs), style = Measured.copy(fontSize = 12.sp), color = colors.outline)
        } else if (showFormat) FormatTag(track.stream.codec, compact = true)
        trailing?.invoke()
    }
}

@Composable
fun MenuRow(title: String, subtitle: String? = null, icon: Int? = null, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = if (subtitle == null) 52.dp else 68.dp).rovaClick(onClick = onClick)
        .padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (icon != null) Glyph(icon, tint = colors.primary)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = type.bodyLarge)
            if (subtitle != null) Text(subtitle, style = type.bodySmall, color = colors.onSurfaceVariant)
        }
        Glyph(RovaIcons.Chevron, 18.dp, colors.outline)
    }
}

@Composable
fun RovaSwitch(checked: Boolean, onChanged: ((Boolean) -> Unit)? = null) {
    Switch(checked, onCheckedChange = onChanged, colors = SwitchDefaults.colors(
        checkedThumbColor = colors.onPrimary, uncheckedThumbColor = colors.onSurfaceVariant,
        uncheckedBorderColor = colors.outline, uncheckedTrackColor = colors.surfaceContainerHighest,
    ))
}

@Composable
fun ToggleRow(title: String, subtitle: String, checked: Boolean, onChanged: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 68.dp).toggleable(checked, role = Role.Switch, onValueChange = onChanged)
        .padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = type.bodyLarge)
            Text(subtitle, style = type.bodySmall, color = colors.onSurfaceVariant)
        }
        RovaSwitch(checked)
    }
}

@Composable
fun InfoRow(label: String, value: String?) {
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.weight(.42f), style = type.bodyMedium, color = colors.onSurfaceVariant)
        Text(value ?: "Unknown", Modifier.weight(.58f), textAlign = TextAlign.End, style = Measured)
    }
}

@Composable
fun Hint(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier.padding(vertical = 12.dp), style = type.bodyMedium, color = colors.onSurfaceVariant)
}
