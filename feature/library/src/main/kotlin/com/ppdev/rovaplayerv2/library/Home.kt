package com.ppdev.rovaplayerv2.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ppdev.rovaplayerv2.designsystem.*
import com.ppdev.rovaplayerv2.domain.*
import kotlinx.coroutines.flow.StateFlow

@Composable
fun HomeScreen(
    state: BrowseState, actions: BrowseActions, history: List<String>, playback: Playback,
    positionMs: StateFlow<Long>, onExpand: () -> Unit, onToggle: () -> Unit, onSettings: () -> Unit,
) {
    val recent = remember(state.music, history) { state.music.recentAlbums(history) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 20.dp, bottom = 28.dp)) {
        item {
            ScreenTitle("Home", modifier = Modifier.padding(start = gutter, end = gutter - 8.dp)) {
                IconAction(RovaIcons.Settings, "Settings", onClick = onSettings)
            }
        }
        if (state.music.tracks.isEmpty()) {
            item { Welcome(state, actions) }
            return@LazyColumn
        }
        item {
            val current = playback.track
            val start = state.music.tracks.firstOrNull { it.stream.problem == null }
            val track = current ?: start
            if (track != null) {
                val play = { actions.play(PlayerAction.Play(state.music.tracks, track)) }
                Box(Modifier.fillMaxWidth().padding(horizontal = gutter).padding(top = spacing.section),
                    contentAlignment = Alignment.CenterStart) {
                    Row(Modifier.widthIn(max = 620.dp).fillMaxWidth().clip(shapes.large).background(colors.surfaceContainer)
                        .rovaClick(onClick = if (current != null) onExpand else play).padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(spacing.lg)) {
                        Artwork(track, Modifier.size(88.dp).shadow(8.dp, shapes.medium))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            SectionLabel(if (current != null) "Continue" else "Start listening")
                            Text(track.title, style = type.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(track.subtitle, style = type.bodyMedium, color = colors.onSurfaceVariant,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (current != null && playback.durationMs > 0) {
                                val position by positionMs.collectAsStateWithLifecycle()
                                ProgressLine(position, playback.durationMs, Modifier.padding(top = 6.dp).height(3.dp))
                            }
                        }
                        PlayPause(playback.playing, if (current == null) play else onToggle,
                            background = colors.primary, tint = colors.onPrimary)
                    }
                }
            }
        }
        item {
            HomeSection(if (recent.isEmpty()) "Albums" else "Recently played") { actions.section(Section.Albums) }
            AlbumCarousel(recent.ifEmpty { state.music.albums }.take(12), actions.album)
        }
        item {
            HomeSection("Recently added") { actions.section(Section.Albums) }
            Box(Modifier.padding(horizontal = gutter)) { AlbumRows(state.music.albums, actions.album, compact = true) }
        }
        item { HomeSection("Your playlists") { actions.section(Section.Playlists) } }
        items(state.playlists.take(4), key = { it.id }) { playlist ->
            PlaylistRow(playlist, state.music, actions, Modifier.padding(horizontal = gutter))
        }
    }
}

@Composable
private fun HomeSection(title: String, onClick: () -> Unit) {
    SectionHeader(title, Modifier.padding(start = gutter, top = 26.dp, end = gutter - 12.dp, bottom = 8.dp), onClick)
}

@Composable
private fun Welcome(state: BrowseState, actions: BrowseActions) {
    Column(Modifier.fillMaxWidth().padding(horizontal = gutter, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        CoverFan(emptyList())
        Text("Rova Player", style = type.headlineSmall)
        if (state.scanCount != null) {
            LibraryHint(state, actions)
        } else {
            val firstRun = state.folders.isEmpty()
            Text(if (firstRun) "Choose a folder to start listening. Your music stays on your device."
                else "No songs found. Choose another folder or rescan after adding music.",
                Modifier.widthIn(max = 300.dp), style = type.bodyLarge, color = colors.onSurfaceVariant, textAlign = TextAlign.Center)
            PillButton("Choose music folder", RovaIcons.Folder, Modifier.padding(top = 8.dp), onClick = actions.chooseFolder)
            if (!firstRun) TextAction("Manage folders") { actions.section(Section.Folders) }
        }
    }
}

@Composable
internal fun CoverFan(albums: List<Album>) {
    Box(Modifier.widthIn(max = 372.dp).fillMaxWidth().height(176.dp)) {
        listOf(1, 2, 0).forEach { index ->
            val modifier = when (index) {
                1 -> Modifier.align(Alignment.BottomStart).size(136.dp).rotate(-4f)
                2 -> Modifier.align(Alignment.BottomEnd).size(136.dp).rotate(4f)
                else -> Modifier.align(Alignment.TopCenter).size(160.dp).shadow(16.dp, shapes.medium)
            }
            val track = albums.getOrNull(index)?.cover
            if (track != null) Artwork(track, modifier, large = true)
            else if (albums.isEmpty()) CoverMotif(if (index == 2) 3 else index, modifier.clip(shapes.medium))
        }
    }
}
