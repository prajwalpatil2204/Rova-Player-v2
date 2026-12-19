package com.ppdev.rovaplayerv2.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ppdev.rovaplayerv2.designsystem.*
import com.ppdev.rovaplayerv2.domain.Genre
import com.ppdev.rovaplayerv2.domain.Track
import com.ppdev.rovaplayerv2.domain.count

@Composable
fun GenresScreen(state: BrowseState, actions: BrowseActions) {
    val genres = state.music.genres
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 28.dp)) {
        item {
            BackBar(actions.back)
            Column(Modifier.padding(horizontal = gutter, vertical = 16.dp)) {
                ScreenTitle("Genres", count(genres.size, "genre"))
                if (genres.isEmpty()) {
                    if (state.music.tracks.isEmpty()) LibraryHint(state, actions)
                    else Hint("No genre tags found. Add genre metadata to your music and rescan the library.")
                }
            }
        }
        items(genres, key = Genre::id) { genre ->
            GenreRow(genre, actions, Modifier.padding(horizontal = gutter))
        }
    }
}

@Composable
internal fun GenreRow(genre: Genre, actions: BrowseActions, modifier: Modifier = Modifier) {
    val tracks = genre.tracks
    val albumCount = tracks.map(Track::albumId).distinct().size
    Row(modifier.fillMaxWidth().heightIn(min = 68.dp).rovaClick { actions.genre(genre.id) },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Artwork(tracks.first(), Modifier.size(52.dp), CircleShape)
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(genre.name, style = type.bodyLarge)
            Text("${count(tracks.size, "song")} · ${count(albumCount, "album")}",
                style = type.bodySmall, color = colors.onSurfaceVariant)
        }
        Glyph(RovaIcons.Chevron, 18.dp, colors.outline)
    }
}

@Composable
fun GenreScreen(genre: Genre, state: BrowseState, actions: BrowseActions) {
    val tracks = genre.tracks
    LazyColumn(Modifier.fillMaxSize().background(colors.surface), contentPadding = PaddingValues(bottom = 28.dp)) {
        item {
            BackBar(actions.back) {
                IconAction(RovaIcons.Playlist, "Add genre songs to playlist") { actions.addToPlaylist(tracks) }
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = gutter, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Artwork(tracks.first(), Modifier.size(208.dp).shadow(20.dp, shapes.large), shapes.large, large = true)
                Text(genre.name, Modifier.padding(top = 18.dp), style = type.headlineSmall, textAlign = TextAlign.Center)
                Text("${count(tracks.size, "song")} · ${count(tracks.map(Track::albumId).distinct().size, "album")}",
                    Modifier.padding(top = 4.dp), style = type.bodyMedium, color = colors.onSurfaceVariant)
                PlayButtons(tracks, actions, Modifier.padding(top = 20.dp))
            }
            SectionHeader("Songs", Modifier.padding(horizontal = gutter).padding(bottom = 4.dp))
        }
        items(tracks, key = Track::id) { track ->
            Song(track, tracks, state, actions, Modifier.padding(start = gutter, end = 8.dp))
            HorizontalDivider(Modifier.padding(horizontal = gutter))
        }
    }
}
