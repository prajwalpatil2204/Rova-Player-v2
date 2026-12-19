package com.ppdev.rovaplayerv2.player

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ppdev.rovaplayerv2.designsystem.*
import com.ppdev.rovaplayerv2.domain.*
import kotlinx.coroutines.flow.StateFlow

@Composable
fun LyricsScreen(
    state: Playback, positionMs: StateFlow<Long>, lines: List<LyricLine>?, tint: Boolean,
    dispatch: (PlayerAction) -> Unit, back: () -> Unit, queue: () -> Unit,
) {
    val track = state.track ?: return
    val surface = colors.artworkSurface(if (tint) track.artwork?.dominantColor else null)
    Column(Modifier.fillMaxSize().background(surface).padding(vertical = 12.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = gutter), horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            IconAction(RovaIcons.Collapse, "Back to Now Playing", onClick = back)
            Artwork(track, Modifier.size(48.dp), shapes.small)
            Column(Modifier.weight(1f)) {
                Text(track.title, style = type.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(track.artist, style = type.bodyMedium, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = gutter, vertical = 12.dp), contentAlignment = Alignment.Center) {
            when {
                lines == null -> Hint("Reading lyrics…")
                lines.isEmpty() -> Column {
                    Text("No synced lyrics", style = type.titleLarge)
                    Hint("Place ${track.fileName.substringBeforeLast('.')}.lrc beside the song and rescan your library.")
                }
                else -> TimedLines(lines, positionMs) { dispatch(PlayerAction.Seek(it)) }
            }
        }
        Column(Modifier.padding(horizontal = gutter)) {
            if (!lines.isNullOrEmpty()) Text("Synced · from the .lrc file beside the track", style = type.labelSmall, color = colors.onSurfaceVariant)
            PlaybackScrubber(state, positionMs, dispatch)
            Spacer(Modifier.height(12.dp))
            TransportControls(state, dispatch, surface, onCloseLyrics = back, onQueue = queue)
        }
    }
}

@Composable
private fun TimedLines(lines: List<LyricLine>, positionMs: StateFlow<Long>, seek: (Long) -> Unit) {
    val scroll = rememberLazyListState()
    val position by positionMs.collectAsStateWithLifecycle()
    val active by remember(lines) { derivedStateOf { lines.currentLine(position) } }
    LaunchedEffect(lines, active) {
        if (active >= 0) scroll.animateScrollToItem(active, -(scroll.layoutInfo.viewportEndOffset / 3))
    }
    LazyColumn(Modifier.fillMaxSize(), state = scroll, contentPadding = PaddingValues(vertical = 28.dp)) {
        itemsIndexed(lines) { i, line ->
            val ink by animateColorAsState(if (i == active) colors.onSurface else colors.onSurfaceVariant,
                tween(400, easing = EaseDrawer), label = "Lyric")
            Text(line.text, Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics { selected = i == active }
                .rovaClick("Seek to ${clock(line.timeMs)}") { seek(line.timeMs) }.padding(vertical = 10.dp),
                style = type.headlineSmall, color = ink)
        }
    }
}
