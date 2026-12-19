package com.ppdev.rovaplayerv2.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ppdev.rovaplayerv2.designsystem.*
import com.ppdev.rovaplayerv2.domain.*

enum class Section(val label: String, val icon: Int) {
    Playlists("Playlists", RovaIcons.Playlist), Artists("Artists", RovaIcons.Artist),
    Albums("Albums", RovaIcons.Album), Genres("Genres", RovaIcons.Genre),
    Songs("Songs", RovaIcons.Song), Folders("Folders", RovaIcons.Folder),
}

data class BrowseState(
    val music: Library,
    val playlists: List<Playlist>,
    val folders: List<MusicFolder>,
    val scanCount: Int?,
    val currentId: String?,
    val showFormats: Boolean,
) {
    fun size(section: Section) = when (section) {
        Section.Playlists -> playlists.size
        Section.Artists -> music.artists.size
        Section.Albums -> music.albums.size
        Section.Genres -> music.genres.size
        Section.Songs -> music.tracks.size
        Section.Folders -> folders.size
    }
}

class BrowseActions(
    val back: () -> Unit,
    val section: (Section) -> Unit,
    val album: (String) -> Unit,
    val artist: (String) -> Unit,
    val playlist: (String) -> Unit,
    val genre: (String) -> Unit,
    val folder: (MusicFolder) -> Unit,
    val play: (PlayerAction.Play) -> Unit,
    val more: (Track) -> Unit,
    val addToPlaylist: (List<Track>) -> Unit,
    val chooseFolder: () -> Unit,
)

@Composable
fun LibraryScreen(state: BrowseState, actions: BrowseActions, masterPane: Boolean = false) {
    var order by rememberSaveable { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf(false) }
    val categories = when (order) {
        1 -> Section.entries.sortedBy { it.label }
        2 -> Section.entries.sortedByDescending { state.size(it) }
        else -> Section.entries
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = gutter, end = gutter, top = 20.dp, bottom = 32.dp)) {
        item {
            ScreenTitle("Library") {
                Box {
                    IconAction(RovaIcons.Sort, "Sort library sections") { menu = true }
                    DropdownMenu(menu, { menu = false }) {
                        listOf("Default order", "Name", "Most items").forEachIndexed { i, label ->
                            DropdownMenuItem(text = { Text(label) }, onClick = { order = i; menu = false },
                                trailingIcon = { if (i == order) Glyph(RovaIcons.Check, 18.dp, colors.primary) })
                        }
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
        }
        items(categories, key = { it.name }) { category ->
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).rovaClick { actions.section(category) },
                horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Glyph(category.icon, tint = colors.primary)
                Text(category.label, Modifier.weight(1f), style = type.titleMedium)
                Text(state.size(category).toString(), style = Measured, color = colors.outline)
                Glyph(RovaIcons.Chevron, 18.dp, colors.outline)
            }
            HorizontalDivider()
        }
        if (state.music.tracks.isEmpty()) item { LibraryHint(state, actions) }
        else if (!masterPane) item {
            SectionHeader("Recently added", Modifier.padding(top = 28.dp, bottom = 12.dp))
            AlbumRows(state.music.albums, actions.album)
        }
    }
}

@Composable
internal fun LibraryHint(state: BrowseState, actions: BrowseActions) {
    Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (state.scanCount != null) {
            Hint("Scanning music · ${count(state.scanCount, "song")}")
            LinearProgressIndicator(Modifier.fillMaxWidth())
        } else {
            Hint(if (state.folders.isEmpty()) "Choose a folder to browse your music." else "No songs found in your music folders.")
            PillButton("Choose folder", RovaIcons.Folder, onClick = actions.chooseFolder)
        }
    }
}

@Composable
internal fun AlbumCarousel(albums: List<Album>, onAlbum: (String) -> Unit, artistView: Boolean = false) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(horizontal = gutter)) {
        items(albums, key = { it.id }) { album ->
            val subtitle = if (artistView) listOfNotNull(album.year, "Album").joinToString(" · ") else album.artist
            AlbumCard(album, { onAlbum(album.id) }, Modifier.width(if (artistView) 132.dp else 150.dp), subtitle)
        }
    }
}

/** Two rows, sized by the available pane rather than a fixed phone width. */
@Composable
internal fun AlbumRows(albums: List<Album>, onAlbum: (String) -> Unit, compact: Boolean = false) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = (maxWidth.value / 158).toInt().coerceIn(2, 5)
        Column(verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 20.dp)) {
            albums.take(columns * 2).chunked(columns).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 16.dp)) {
                    row.forEach { album ->
                        if (!compact) AlbumCard(album, { onAlbum(album.id) }, Modifier.weight(1f))
                        else Row(Modifier.weight(1f).heightIn(min = 56.dp).clip(shapes.medium)
                            .background(colors.surfaceContainerLow).rovaClick { onAlbum(album.id) }.padding(end = 8.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Artwork(album.cover, Modifier.size(56.dp), RectangleShape)
                            Text(album.title, style = type.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
internal fun ArtistRow(artist: Artist, actions: BrowseActions, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().heightIn(min = 68.dp).rovaClick { actions.artist(artist.name) },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Artwork(artist.albums.first().cover, Modifier.size(52.dp), CircleShape)
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(artist.name, style = type.bodyLarge)
            Text("${count(artist.albums.size, "album")} · ${count(artist.tracks.size, "song")}",
                style = type.bodySmall, color = colors.onSurfaceVariant)
        }
        Glyph(RovaIcons.Chevron, 18.dp, colors.outline)
    }
}

@Composable
internal fun PlayButtons(tracks: List<Track>, actions: BrowseActions, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val playable = tracks.any { it.stream.problem == null }
        PillButton("Play", RovaIcons.Play, Modifier.weight(1f), enabled = playable) {
            actions.play(PlayerAction.Play(tracks))
        }
        PillButton("Shuffle", RovaIcons.Shuffle, Modifier.weight(1f), primary = false, enabled = playable) {
            actions.play(PlayerAction.Play(tracks, shuffle = true))
        }
    }
}
