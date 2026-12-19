package com.ppdev.rovaplayerv2.designsystem

import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

fun Modifier.rovaClick(
    label: String? = null, enabled: Boolean = true, pressScale: Float = .98f, onClick: () -> Unit,
): Modifier = composed {
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) pressScale else 1f, tween(160, easing = EaseOut), label = "Press")
    graphicsLayer { scaleX = scale; scaleY = scale }
        .clickable(interactions, indication = null, enabled = enabled, onClickLabel = label, role = Role.Button, onClick = onClick)
}

@Composable
fun Glyph(icon: Int, size: Dp = 24.dp, tint: Color = colors.onSurface, label: String? = null) {
    Icon(painterResource(icon), label, Modifier.size(size), tint = tint)
}

@Composable
fun IconAction(
    icon: Int, label: String, modifier: Modifier = Modifier, size: Dp = 24.dp,
    tint: Color = colors.onSurface, enabled: Boolean = true, onClick: () -> Unit,
) {
    Box(modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).clip(CircleShape)
        .rovaClick(enabled = enabled, pressScale = .96f, onClick = onClick), contentAlignment = Alignment.Center) {
        Glyph(icon, size, if (enabled) tint else tint.copy(alpha = .38f), label)
    }
}

@Composable
fun PlayPause(
    playing: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier,
    size: Dp = 48.dp, iconSize: Dp = 24.dp, background: Color = Color.Transparent,
    tint: Color = colors.onSurface,
) {
    val label = if (playing) "Pause" else "Play"
    Box(modifier.size(size).clip(CircleShape).background(background)
        .semantics { contentDescription = label }.rovaClick(pressScale = .96f, onClick = onClick),
        contentAlignment = Alignment.Center) {
        AnimatedContent(playing, transitionSpec = {
            (fadeIn(tween(200)) + scaleIn(tween(200, easing = EaseOut), initialScale = .5f)) togetherWith fadeOut(tween(150))
        }, label = "Transport") { active ->
            Glyph(if (active) RovaIcons.Pause else RovaIcons.Play, iconSize, tint)
        }
    }
}

@Composable
fun PillButton(
    label: String, icon: Int, modifier: Modifier = Modifier, primary: Boolean = true,
    enabled: Boolean = true, onClick: () -> Unit,
) {
    val bg = if (primary) colors.primary else colors.surfaceContainer
    val fg = if (primary) colors.onPrimary else colors.onSurface
    Row(modifier.heightIn(min = 48.dp).clip(CircleShape).background(bg.copy(alpha = if (enabled) 1f else .45f))
        .rovaClick(enabled = enabled, pressScale = .96f, onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically) {
        Glyph(icon, 18.dp, fg)
        Text(label, style = type.labelLarge, color = fg)
    }
}

@Composable
fun TextAction(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(modifier.heightIn(min = 48.dp).rovaClick(pressScale = .96f, onClick = onClick).padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center) {
        Text(label, style = type.labelLarge, color = colors.primary)
    }
}

@Composable
fun ChoiceChips(labels: List<String>, selected: Int, modifier: Modifier = Modifier, onSelect: (Int) -> Unit) {
    LazyRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        itemsIndexed(labels) { index, label ->
            ChoiceChip(label, index == selected) { onSelect(index) }
        }
    }
}

@Composable
fun ChoiceChip(label: String, selected: Boolean, icon: Int? = null, onClick: () -> Unit) {
    val fill by animateColorAsState(if (selected) colors.onSurface else colors.surfaceContainer, tween(150), label = "Chip")
    val ink = if (selected) colors.surface else colors.onSurface
    Box(Modifier.heightIn(min = 48.dp).selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
        contentAlignment = Alignment.Center) {
        Row(Modifier.clip(CircleShape).background(fill)
            .border(1.dp, if (selected) Color.Transparent else colors.outlineVariant, CircleShape)
            .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (icon != null) Glyph(icon, 16.dp, ink)
            Text(label, color = ink, style = type.bodyMedium)
        }
    }
}

@Composable
fun SortPicker(labels: List<String>, index: Int, onSort: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(Modifier.heightIn(min = 48.dp).rovaClick("Sort") { open = true }.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(labels[index], style = type.bodyMedium, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Glyph(RovaIcons.Collapse, 16.dp, colors.onSurfaceVariant)
        }
        DropdownMenu(open, { open = false }) {
            labels.forEachIndexed { i, label ->
                DropdownMenuItem(text = { Text(label) }, onClick = { open = false; onSort(i) },
                    trailingIcon = { if (i == index) Glyph(RovaIcons.Check, 18.dp, colors.primary) })
            }
        }
    }
}

@Composable
fun ProgressLine(positionMs: Long, durationMs: Long, modifier: Modifier = Modifier) {
    val value = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val progress by animateFloatAsState(value, tween(if (value > 0) 220 else 0), label = "Progress")
    Box(modifier.fillMaxWidth().clip(CircleShape).background(colors.surfaceContainerHighest)) {
        Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(colors.primary, CircleShape))
    }
}
