package com.ppdev.rovaplayerv2.library

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ppdev.rovaplayerv2.designsystem.*
import com.ppdev.rovaplayerv2.domain.*
import kotlinx.coroutines.launch

@Composable
fun SongsScreen(state: BrowseState, actions: BrowseActions, folder: MusicFolder? = null) {
    var sort by rememberSaveable { mutableIntStateOf(0) }
    var filter by rememberSaveable { mutableIntStateOf(0) }
    val songs = remember(state.music, folder, sort, filter) {
        val tracks = state.music.tracks.filter { t ->
            (folder == null || t.folderUri == folder.uri) && when (filter) {
                1 -> t.stream.quality == Quality.Lossless || t.stream.quality == Quality.HiRes
                2 -> t.stream.quality == Quality.HiRes
                3 -> t.stream.quality == Quality.Lossy
                else -> true
            }
        }
        when (sort) {
            0 -> tracks.sortedBy { it.title.lowercase() }
            2 -> tracks.sortedBy { it.artist.lowercase() }
            3 -> tracks.sortedWith(compareBy({ it.album.lowercase() }, { it.number }))
            else -> tracks
        }
    }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val showIndex = sort == 0 && songs.size > 40
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                BackBar(actions.back) {
                    SortPicker(listOf("Title A–Z", "Recently added", "Artist", "Album"), sort) { sort = it }
                }
                Column(Modifier.padding(horizontal = gutter, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    ScreenTitle(folder?.name ?: "Songs", remember(songs) { songs.summary() })
                    PlayButtons(songs, actions)
                    ChoiceChips(listOf("All", "Lossless", "Hi-res", "Lossy"), filter) { filter = it }
                    if (state.music.tracks.isEmpty()) LibraryHint(state, actions)
                    else if (songs.isEmpty()) Hint("No songs match this filter.")
                }
            }
            items(songs, key = { it.id }) { track ->
                Song(track, songs, state, actions, Modifier.padding(start = gutter, end = if (showIndex) 26.dp else 8.dp))
            }
        }
        if (showIndex) {
            val sections = remember(songs) {
                val letters = songs.map { it.title.firstOrNull()?.uppercaseChar()?.takeIf(Char::isLetter) ?: '#' }
                letters.distinct().map { it to letters.indexOf(it) }
            }
            val displayed = sections.filterIndexed { i, _ -> i % (1 + sections.size / 12) == 0 }
            Column(Modifier.align(Alignment.CenterEnd).width(24.dp).fillMaxHeight(.45f)
                .pointerInput(displayed) {
                    fun jump(y: Float) {
                        val letter = (y / size.height * displayed.size).toInt().coerceIn(displayed.indices)
                        scope.launch { listState.scrollToItem(displayed[letter].second + 1) }
                    }
                    detectVerticalDragGestures(onDragStart = { jump(it.y) }) { event, _ -> event.consume(); jump(event.position.y) }
                }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceEvenly) {
                displayed.forEach { (letter, _) ->
                    Text("$letter", style = Measured.copy(fontSize = 10.sp, lineHeight = 12.sp), color = colors.outline)
                }
            }
        }
    }
}

@Composable
internal fun Song(track: Track, queue: List<Track>, state: BrowseState, actions: BrowseActions,
    modifier: Modifier = Modifier, format: Boolean = state.showFormats) {
    TrackRow(track, state.currentId == track.id, { actions.play(PlayerAction.Play(queue, track)) },
        modifier, showFormat = format) {
        IconAction(RovaIcons.More, "Options for ${track.title}", size = 20.dp) { actions.more(track) }
    }
}

@Composable
fun AlbumsScreen(state: BrowseState, actions: BrowseActions, recent: List<String> = emptyList()) {
    var sort by rememberSaveable { mutableIntStateOf(if (recent.isEmpty()) 0 else 3) }
    var list by rememberSaveable { mutableStateOf(false) }
    val albums = remember(state.music, sort, recent) {
        when (sort) {
            1 -> state.music.albums.sortedBy { it.title.lowercase() }
            2 -> state.music.albums.sortedBy { it.artist.lowercase() }
            3 -> state.music.recentAlbums(recent)
            else -> state.music.albums
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val columns = if (list) 1 else ((maxWidth - gutter * 2).value / 168).toInt().coerceIn(2, 6)
        LazyVerticalGrid(GridCells.Fixed(columns), contentPadding = PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(if (list) 6.dp else 20.dp)) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    BackBar(actions.back) {
                        SortPicker(listOfNotNull("Recently added", "Title A–Z", "Artist", if (recent.isNotEmpty()) "Recently played" else null), sort) { sort = it }
                        IconAction(if (list) RovaIcons.Grid else RovaIcons.List, if (list) "Grid view" else "List view") { list = !list }
                    }
                    ScreenTitle("Albums", count(albums.size, "album"), Modifier.padding(horizontal = gutter).padding(top = 14.dp))
                    if (albums.isEmpty()) Box(Modifier.padding(horizontal = gutter)) { LibraryHint(state, actions) }
                }
            }
            items(albums.size, key = { albums[it].id }) { index ->
                val album = albums[index]
                if (list) AlbumListRow(album, actions, Modifier.padding(horizontal = gutter))
                else {
                    val edge = gutter - 8.dp
                    AlbumCard(album, { actions.album(album.id) }, Modifier.padding(
                        start = if (index % columns == 0) gutter else edge / (columns - 1),
                        end = if (index % columns == columns - 1) gutter else edge / (columns - 1)))
                }
            }
        }
    }
}

@Composable
internal fun AlbumListRow(album: Album, actions: BrowseActions, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().heightIn(min = 68.dp).rovaClick { actions.album(album.id) },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Artwork(album.cover, Modifier.size(56.dp), shapes.small)
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            Text(album.title, style = type.bodyLarge)
            Text(album.artist, style = type.bodyMedium, color = colors.onSurfaceVariant)
        }
        Glyph(RovaIcons.Chevron, 18.dp, colors.outline)
    }
}

@Composable
fun AlbumScreen(album: Album, state: BrowseState, actions: BrowseActions, tint: Boolean) {
    val surface = colors.artworkSurface(if (tint) album.cover.artwork?.dominantColor else null)
    LazyColumn(Modifier.fillMaxSize().background(surface), contentPadding = PaddingValues(bottom = 28.dp)) {
        item {
            BackBar(actions.back) {
                IconAction(RovaIcons.Playlist, "Add album to playlist") { actions.addToPlaylist(album.tracks) }
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = gutter, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Artwork(album.cover, Modifier.size(236.dp).shadow(24.dp, shapes.large), shapes.large, large = true)
                Spacer(Modifier.height(16.dp))
                Text(album.title, style = type.headlineSmall, textAlign = TextAlign.Center)
                Box(Modifier.heightIn(min = 48.dp).rovaClick { actions.artist(album.artist) }, contentAlignment = Alignment.Center) {
                    Text(album.artist, color = colors.primary, style = type.titleMedium)
                }
                Text(listOfNotNull(album.cover.genre, album.year, album.tracks.summary()).joinToString(" · "),
                    style = type.bodySmall, color = colors.onSurfaceVariant, textAlign = TextAlign.Center)
                if (album.format != null) {
                    Spacer(Modifier.height(12.dp))
                    FormatTag(album.format)
                }
                PlayButtons(album.tracks, actions, Modifier.padding(top = 20.dp))
            }
        }
        itemsIndexed(album.tracks, key = { _, track -> track.id }) { index, track ->
            TrackRow(track, state.currentId == track.id, { actions.play(PlayerAction.Play(album.tracks, track)) },
                Modifier.padding(start = gutter, end = 8.dp), number = track.number ?: (index + 1)) {
                IconAction(RovaIcons.More, "Options for ${track.title}", size = 18.dp) { actions.more(track) }
            }
            HorizontalDivider(Modifier.padding(horizontal = gutter))
        }
    }
}

@Composable
fun ArtistsScreen(state: BrowseState, actions: BrowseActions) {
    var sort by rememberSaveable { mutableIntStateOf(0) }
    val artists = remember(state.music, sort) {
        when (sort) {
            1 -> state.music.artists.sortedByDescending { it.albums.size }
            2 -> state.music.artists.sortedByDescending { it.tracks.size }
            else -> state.music.artists
        }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            BackBar(actions.back) { SortPicker(listOf("Name", "Most albums", "Most songs"), sort) { sort = it } }
            ScreenTitle("Artists", "${count(artists.size, "artist")} · grouped by album artist",
                Modifier.padding(horizontal = gutter, vertical = 16.dp))
            if (artists.isEmpty()) Box(Modifier.padding(horizontal = gutter)) { LibraryHint(state, actions) }
        }
        items(artists, key = { it.name }) { ArtistRow(it, actions, Modifier.padding(horizontal = gutter)) }
    }
}

@Composable
fun ArtistScreen(artist: Artist, state: BrowseState, actions: BrowseActions) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            BackBar(actions.back) {
                IconAction(RovaIcons.Playlist, "Add artist to playlist") { actions.addToPlaylist(artist.tracks) }
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = gutter, vertical = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                CoverFan(artist.albums)
                Text(artist.name, Modifier.padding(top = 20.dp), style = type.displaySmall, textAlign = TextAlign.Center)
                Text("${count(artist.albums.size, "album")} · ${artist.tracks.summary()}",
                    Modifier.padding(top = 4.dp), style = type.bodyMedium, color = colors.onSurfaceVariant)
                PlayButtons(artist.tracks, actions, Modifier.padding(top = 20.dp))
            }
            SectionHeader("Albums", Modifier.padding(horizontal = gutter).padding(bottom = 12.dp))
            AlbumCarousel(artist.albums, actions.album, artistView = true)
            SectionHeader("Songs", Modifier.padding(horizontal = gutter).padding(top = 20.dp, bottom = 4.dp))
        }
        items(artist.tracks, key = { it.id }) { track ->
            Song(track, artist.tracks, state, actions, Modifier.padding(start = gutter, end = 8.dp))
        }
    }
}
