package com.ppdev.rovaplayerv2.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.unit.dp
import com.ppdev.rovaplayerv2.designsystem.*
import com.ppdev.rovaplayerv2.domain.*
import java.util.UUID

@Composable
fun PlaylistsScreen(state: BrowseState, actions: BrowseActions, save: (Playlist) -> Unit) {
    var create by rememberSaveable { mutableStateOf(false) }
    var sort by rememberSaveable { mutableIntStateOf(0) }
    val playlists = remember(state.playlists, sort) {
        when (sort) {
            1 -> state.playlists.sortedBy { it.name.lowercase() }
            2 -> state.playlists.sortedByDescending { it.trackIds.size }
            else -> state.playlists.sortedByDescending { it.modified }
        }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            BackBar(actions.back) { SortPicker(listOf("Last modified", "Name", "Most songs"), sort) { sort = it } }
            ScreenTitle("Playlists", count(playlists.size, "playlist"), Modifier.padding(horizontal = gutter, vertical = 16.dp))
            Row(Modifier.fillMaxWidth().padding(horizontal = gutter).heightIn(min = 76.dp).rovaClick { create = true },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.size(60.dp).background(colors.surfaceContainer, shapes.medium), contentAlignment = Alignment.Center) {
                    Glyph(RovaIcons.Add, tint = colors.primary)
                }
                Text("New playlist", style = type.titleMedium, color = colors.primary)
            }
        }
        items(playlists, key = { it.id }) { playlist ->
            PlaylistRow(playlist, state.music, actions, Modifier.padding(horizontal = gutter))
        }
    }
    if (create) PlaylistNameDialog(null, { create = false }) {
        val playlist = Playlist(UUID.randomUUID().toString(), it)
        save(playlist)
        actions.playlist(playlist.id)
    }
}

@Composable
internal fun PlaylistRow(playlist: Playlist, library: Library, actions: BrowseActions, modifier: Modifier = Modifier) {
    val tracks = remember(playlist, library) { library.resolve(playlist.trackIds) }
    Row(modifier.fillMaxWidth().heightIn(min = 76.dp).rovaClick { actions.playlist(playlist.id) },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        PlaylistMosaic(tracks, Modifier.size(60.dp))
        Column(Modifier.weight(1f).padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(playlist.name, style = type.bodyLarge)
            Text(tracks.summary(), style = type.bodySmall, color = colors.onSurfaceVariant)
        }
        Glyph(RovaIcons.Chevron, 18.dp, colors.outline)
    }
}

@Composable
fun PlaylistScreen(
    playlist: Playlist, state: BrowseState, actions: BrowseActions,
    save: (Playlist) -> Unit, delete: (Playlist) -> Unit,
) {
    val tracks = remember(playlist, state.music) { state.music.resolve(playlist.trackIds) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var rename by rememberSaveable { mutableStateOf(false) }
    var confirm by rememberSaveable { mutableStateOf(false) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            BackBar(actions.back) {
                TextAction(if (editing) "Done" else "Edit") { editing = !editing }
                IconAction(RovaIcons.Add, "Add songs") { choosing = true }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = gutter, vertical = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.Bottom) {
                PlaylistMosaic(tracks, Modifier.fillMaxWidth(.42f).widthIn(max = 180.dp).aspectRatio(1f)
                    .shadow(16.dp, shapes.large), shapes.large)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SectionLabel("Playlist")
                    Text(playlist.name, style = type.headlineSmall)
                    Text(tracks.summary(), style = type.bodyMedium, color = colors.onSurfaceVariant)
                }
            }
            if (editing && playlist.id != FAVORITES) {
                Row(Modifier.padding(horizontal = gutter), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextAction("Rename") { rename = true }
                    TextAction("Delete playlist") { confirm = true }
                }
            }
            if (tracks.isNotEmpty()) PlayButtons(tracks, actions, Modifier.padding(horizontal = gutter).padding(bottom = 16.dp))
            else Column(Modifier.padding(horizontal = gutter)) {
                Hint("This playlist is empty.")
                if (state.music.tracks.isEmpty()) LibraryHint(state, actions)
                else PillButton("Add songs", RovaIcons.Add) { choosing = true }
            }
        }
        items(tracks, key = { it.id }) { track ->
            TrackRow(track, track.id == state.currentId, { actions.play(PlayerAction.Play(tracks, track)) },
                Modifier.padding(start = gutter, end = 8.dp), subtitle = track.artist) {
                if (editing) IconAction(RovaIcons.Close, "Remove ${track.title}") { save(playlist.remove(track.id)) }
                else IconAction(RovaIcons.More, "Options for ${track.title}") { actions.more(track) }
            }
        }
    }
    if (rename) PlaylistNameDialog(playlist.name, { rename = false }) { save(playlist.copy(name = it)) }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false }, title = { Text("Delete ${playlist.name}?") },
        text = { Text("Your music files will not be deleted.") },
        confirmButton = { TextButton(onClick = { confirm = false; actions.back(); delete(playlist) }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } },
    )
    if (choosing) {
        var query by rememberSaveable { mutableStateOf("") }
        val selected = remember(playlist) { mutableStateListOf<String>().also { it.addAll(playlist.trackIds) } }
        val songs = remember(state.music, query) {
            if (query.isBlank()) state.music.tracks else state.music.search(query, emptyList()).songs
        }
        AlertDialog(
            onDismissRequest = { choosing = false }, title = { Text("Choose songs") },
            text = {
                Column {
                    SearchField(query, { query = it })
                    if (songs.isEmpty()) Hint("No matching songs.")
                    LazyColumn(Modifier.heightIn(max = 360.dp)) {
                        items(songs, key = { it.id }) { track ->
                            val checked = track.id in selected
                            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).rovaClick {
                                if (checked) selected.remove(track.id) else selected.add(track.id)
                            }, verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                                    Text(track.title, style = type.bodyLarge)
                                    Text(track.artist, style = type.bodySmall, color = colors.onSurfaceVariant)
                                }
                                Checkbox(checked, onCheckedChange = null)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { save(playlist.copy(trackIds = selected.toList())); choosing = false }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { choosing = false }) { Text("Cancel") } },
        )
    }
}

@Composable
fun PlaylistNameDialog(initial: String?, close: () -> Unit, confirm: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(initial.orEmpty()) }
    val action = if (initial == null) "Create" else "Save"
    AlertDialog(onDismissRequest = close, title = { Text(if (initial == null) "New playlist" else "Rename playlist") },
        text = {
            OutlinedTextField(name, { name = it.take(100) }, label = { Text("Playlist name") }, singleLine = true, shape = shapes.medium)
        }, confirmButton = {
            TextButton(onClick = { close(); confirm(name.trim()) }, enabled = name.isNotBlank()) { Text(action) }
        }, dismissButton = { TextButton(onClick = close) { Text("Cancel") } })
}
