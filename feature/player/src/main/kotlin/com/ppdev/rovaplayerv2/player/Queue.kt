package com.ppdev.rovaplayerv2.player

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.ppdev.rovaplayerv2.designsystem.*
import com.ppdev.rovaplayerv2.domain.*
import kotlin.math.roundToInt

@Composable
fun QueueScreen(state: Playback, tint: Boolean, dispatch: (PlayerAction) -> Unit, back: () -> Unit) {
    val track = state.track ?: return
    val shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    Column(Modifier.fillMaxSize().background(colors.artworkSurface(if (tint) track.artwork?.dominantColor else null))) {
        Row(Modifier.fillMaxWidth().padding(horizontal = gutter, vertical = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Artwork(track, Modifier.size(56.dp), shapes.small)
            Column(Modifier.weight(1f).rovaClick("Close queue", onClick = back)) {
                Text(track.title, style = type.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(track.artist, style = type.bodyMedium, color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            PlayPause(state.playing, { dispatch(PlayerAction.Toggle) })
        }
        Column(Modifier.weight(1f).clip(shape).background(colors.surfaceContainerLow)) {
            Box(Modifier.align(Alignment.CenterHorizontally).size(80.dp, 48.dp).rovaClick("Close queue", onClick = back),
                contentAlignment = Alignment.Center) {
                Box(Modifier.size(36.dp, 4.dp).background(colors.outline, CircleShape))
            }
            QueuePane(state, dispatch)
        }
    }
}

@Composable
internal fun QueuePane(state: Playback, dispatch: (PlayerAction) -> Unit) {
    val next = state.upcoming
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
        item {
            Row(Modifier.padding(start = gutter, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Up next", style = type.titleLarge)
                    Text(remember(next) { next.map { it.track }.summary() }, style = type.bodySmall, color = colors.onSurfaceVariant)
                }
                if (next.isNotEmpty()) TextAction("Clear") { dispatch(PlayerAction.ClearUpcoming) }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = gutter, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ChoiceChip("Shuffle", state.shuffle, RovaIcons.Shuffle) { dispatch(PlayerAction.Shuffle) }
                ChoiceChip(state.repeat.label, state.repeat != Repeat.Off,
                    if (state.repeat == Repeat.One) RovaIcons.RepeatOne else RovaIcons.Repeat) { dispatch(PlayerAction.CycleRepeat) }
            }
        }
        itemsIndexed(next, key = { _, item -> "${item.index}:${item.track.id}" }) { index, item ->
            QueueRow(item, index, next.lastIndex, state.shuffle, dispatch)
        }
        item {
            val hint = when {
                next.isEmpty() -> "No more songs in the queue."
                state.shuffle -> "Turn off shuffle to reorder. Swipe left to remove a song."
                else -> "Drag a handle to reorder or swipe left to remove a song."
            }
            Hint(hint, Modifier.padding(horizontal = gutter))
        }
    }
}

@Composable
private fun QueueRow(item: QueueEntry, row: Int, last: Int, shuffled: Boolean, dispatch: (PlayerAction) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    var x by remember { mutableFloatStateOf(0f) }
    var y by remember { mutableFloatStateOf(0f) }
    var height by remember { mutableIntStateOf(1) }
    val action by rememberUpdatedState(dispatch)
    val track = item.track
    val index = item.index
    Row(Modifier.fillMaxWidth().zIndex(if (y != 0f) 1f else 0f).onSizeChanged { height = it.height }
        .graphicsLayer { translationX = x; translationY = y }
        .background(if (y != 0f) colors.surfaceContainerHighest else colors.surfaceContainerLow, shapes.medium)
        .pointerInput(index) {
            detectHorizontalDragGestures(onDragCancel = { x = 0f }, onDragEnd = {
                if (x < -size.width * .28f) action(PlayerAction.Remove(index))
                x = 0f
            }) { change, dx -> change.consume(); x = (x + dx).coerceAtMost(0f) }
        }.padding(start = gutter, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).heightIn(min = 60.dp).rovaClick("Play this song") { dispatch(PlayerAction.Jump(index)) },
            horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Artwork(track, Modifier.size(44.dp), shapes.small)
            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                Text(track.title, style = type.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val length = if (track.durationMs > 0) " · ${clock(track.durationMs)}" else ""
                Text(track.artist + length, style = type.bodySmall, color = colors.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Box {
            val drag = if (shuffled) Modifier else Modifier.pointerInput(index, row, last) {
                detectVerticalDragGestures(onDragCancel = { y = 0f }, onDragEnd = {
                    val delta = (y / height).roundToInt().coerceIn(-row, last - row)
                    if (delta != 0) action(PlayerAction.Move(index, index + delta))
                    y = 0f
                }) { event, dy ->
                    event.consume()
                    y = (y + dy).coerceIn(-row * height.toFloat(), (last - row) * height.toFloat())
                }
            }
            IconAction(if (shuffled) RovaIcons.More else RovaIcons.Drag, "Queue options for ${track.title}",
                drag, size = 20.dp, tint = colors.onSurfaceVariant) { menu = true }
            DropdownMenu(menu, { menu = false }) {
                if (!shuffled && row > 0) DropdownMenuItem(text = { Text("Move up") }, onClick = {
                    menu = false; dispatch(PlayerAction.Move(index, index - 1))
                })
                if (!shuffled && row < last) DropdownMenuItem(text = { Text("Move down") }, onClick = {
                    menu = false; dispatch(PlayerAction.Move(index, index + 1))
                })
                DropdownMenuItem(text = { Text("Remove from queue") }, onClick = { menu = false; dispatch(PlayerAction.Remove(index)) })
            }
        }
    }
}
