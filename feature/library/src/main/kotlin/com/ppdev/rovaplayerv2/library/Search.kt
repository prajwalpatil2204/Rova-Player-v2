package com.ppdev.rovaplayerv2.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.ppdev.rovaplayerv2.designsystem.*
import com.ppdev.rovaplayerv2.domain.Results
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun SearchField(query: String, change: (String) -> Unit) {
    val focus = LocalFocusManager.current
    OutlinedTextField(
        value = query, onValueChange = change, modifier = Modifier.fillMaxWidth(), singleLine = true,
        textStyle = type.bodyLarge, shape = shapes.medium,
        placeholder = { Text("Songs, albums, artists, genres", style = type.bodyMedium) },
        leadingIcon = { Glyph(RovaIcons.Search, 20.dp, colors.onSurfaceVariant, "Search your library") },
        trailingIcon = if (query.isNotEmpty()) {
            { IconAction(RovaIcons.Close, "Clear search", size = 18.dp) { change("") } }
        } else null,
        colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = colors.surfaceContainer,
            unfocusedContainerColor = colors.surfaceContainer, unfocusedBorderColor = colors.surfaceContainer),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
    )
}

@Composable
fun SearchScreen(state: BrowseState, actions: BrowseActions) {
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableIntStateOf(0) }
    val result by produceState(Results(), state.music, state.playlists, query) {
        value = withContext(Dispatchers.Default) { state.music.search(query, state.playlists) }
    }
    val top = result.albums.firstOrNull()?.takeIf { filter == 0 && it.title.contains(query.trim(), ignoreCase = true) }
    val songs = if (filter == 0 || filter == 1) result.songs else emptyList()
    val albums = if (filter == 0 || filter == 2) result.albums.drop(if (top == null) 0 else 1) else emptyList()
    val artists = if (filter == 0 || filter == 3) result.artists else emptyList()
    val playlists = if (filter == 0 || filter == 4) result.playlists else emptyList()
    val genres = if (filter == 0 || filter == 5) result.genres else emptyList()
    Column(Modifier.fillMaxSize().padding(horizontal = gutter).padding(top = 20.dp)) {
        ScreenTitle("Search", modifier = Modifier.padding(bottom = 12.dp))
        SearchField(query, { query = it })
        ChoiceChips(listOf("All", "Songs", "Albums", "Artists", "Playlists", "Genres"), filter, Modifier.padding(vertical = 10.dp)) { filter = it }
        key(query, filter) {
            LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = 32.dp)) {
                if (query.isBlank()) {
                    if (state.music.tracks.isEmpty()) item { LibraryHint(state, actions) }
                    else item { Hint("Search for a song, album, artist, playlist or genre in your library.") }
                    return@LazyColumn
                }
                if (top != null) item {
                    SectionLabel("Top result", Modifier.padding(bottom = 10.dp))
                    Row(Modifier.fillMaxWidth().clip(shapes.large).background(colors.surfaceContainerLow)
                        .rovaClick { actions.album(top.id) }.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Artwork(top.cover, Modifier.size(80.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            val start = top.title.indexOf(query.trim(), ignoreCase = true)
                            val highlight = colors.primary
                            Text(buildAnnotatedString {
                                append(top.title)
                                if (start >= 0) addStyle(SpanStyle(color = highlight), start, start + query.trim().length)
                            }, style = type.titleMedium)
                            Text(listOfNotNull("Album", top.artist, top.year).joinToString(" · "),
                                style = type.bodyMedium, color = colors.onSurfaceVariant)
                        }
                    }
                }
                if (songs.isNotEmpty()) item { ResultLabel("Songs") }
                items(songs) { Song(it, songs, state, actions, format = false) }
                if (albums.isNotEmpty()) item { ResultLabel("Albums") }
                items(albums) { AlbumListRow(it, actions) }
                if (artists.isNotEmpty()) item { ResultLabel("Artists") }
                items(artists) { ArtistRow(it, actions) }
                if (playlists.isNotEmpty()) item { ResultLabel("Playlists") }
                items(playlists) { PlaylistRow(it, state.music, actions) }
                if (genres.isNotEmpty()) item { ResultLabel("Genres") }
                items(genres, key = { it.id }) { GenreRow(it, actions) }
                if (top == null && songs.isEmpty() && albums.isEmpty() && artists.isEmpty() && playlists.isEmpty() && genres.isEmpty()) {
                    item { Hint("No matches for “${query.trim()}”.") }
                }
            }
        }
    }
}

@Composable
private fun ResultLabel(title: String) = SectionLabel(title, Modifier.padding(top = 20.dp, bottom = 6.dp))
