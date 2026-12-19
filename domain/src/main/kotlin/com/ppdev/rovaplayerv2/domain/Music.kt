package com.ppdev.rovaplayerv2.domain

import java.text.Normalizer
import java.util.Locale

private val searchWhitespace = Regex("\\s+")
private fun genreKey(value: String) = searchableText(value)

private fun searchableText(value: String): String {
    val decomposed = Normalizer.normalize(value, Normalizer.Form.NFD)
    val withoutMarks = buildString(decomposed.length) {
        for (character in decomposed) {
            when (Character.getType(character)) {
                Character.NON_SPACING_MARK.toInt(), Character.COMBINING_SPACING_MARK.toInt(),
                Character.ENCLOSING_MARK.toInt() -> Unit
                else -> append(character)
            }
        }
    }
    return withoutMarks.lowercase(Locale.ROOT).replace(searchWhitespace, " ").trim()
}

private fun searchTokens(value: String) = searchableText(value).split(searchWhitespace).filter(String::isNotBlank)

private data class SearchFields(val all: String, val primary: String) {
    fun matches(tokens: List<String>) = tokens.all { all.contains(it) }
    fun matchesPrimary(tokens: List<String>) = tokens.all { primary.contains(it) }
}

private fun searchFields(primary: String, vararg additional: String?): SearchFields = SearchFields(
    all = searchableText((listOf(primary) + additional.filterNotNull()).joinToString(" ")),
    primary = searchableText(primary),
)

/** The ID is the opaque document URI, not a title or a filesystem path. */
data class Track(
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val albumArtist: String = artist,
    val number: Int? = null,
    val year: Int? = null,
    val genre: String? = null,
    val durationMs: Long = 0,
    val stream: Stream = Stream(),
    val folder: String = "",
    val folderUri: String? = null,
    val fileName: String = title,
    val size: Long = 0,
    val modified: Long = 0,
    val artwork: Cover? = null,
    val lyricsUri: String? = null,
) {
    val albumId: String get() = albumKey(albumArtist, album)
    val subtitle: String get() = "$artist · $album"
}

fun albumKey(artist: String, title: String) = "${artist.length}:$artist$title"

data class Cover(val path: String, val dominantColor: Int?)
data class MusicFolder(val uri: String, val name: String)

class Album(val tracks: List<Track>) {
    val cover = tracks.first()
    val id = cover.albumId
    val title = cover.album
    val artist = cover.albumArtist
    val year = tracks.mapNotNull { it.year }.maxOrNull()
    val modified = tracks.maxOf { it.modified }
    val format = cover.stream.tag?.takeIf { tag -> tracks.all { it.stream.tag == tag } }
}

class Artist(val name: String, val albums: List<Album>) {
    val tracks = albums.flatMap { it.tracks }
}

data class Genre(val id: String, val name: String, val tracks: List<Track>)

/** Built once per scan. Every screen, search result and queue entry uses the same track IDs. */
class Library(input: List<Track> = emptyList()) {
    val byId = input.associateBy { it.id }
    val tracks = byId.values.sortedByDescending { it.modified }
    val albums = tracks.groupBy { it.albumId }.values.map { group ->
        Album(group.sortedWith(compareBy({ it.number ?: Int.MAX_VALUE }, { it.title })))
    }
    val byAlbum = albums.associateBy { it.id }
    val artists = albums.groupBy { it.artist }.map { (name, albums) ->
        Artist(name, albums.sortedByDescending { it.year })
    }.sortedBy { it.name.lowercase() }
    val genres = tracks.mapNotNull { track ->
        track.genre?.trim()?.replace(searchWhitespace, " ")?.takeIf(String::isNotEmpty)?.let { it to track }
    }.groupBy { genreKey(it.first) }.map { (id, entries) ->
        val name = entries.map { it.first }.distinct()
            .minWithOrNull(compareBy<String> { it.lowercase(Locale.ROOT) }.thenBy { it }) ?: id
        Genre(id, name, entries.map { it.second })
    }.sortedWith(compareBy<Genre> { it.name.lowercase(Locale.ROOT) }.thenBy { it.name })
    val byGenre = genres.associateBy(Genre::id)
    // Search runs on each keystroke; normalize metadata once when this library snapshot is built.
    private val trackSearchFields = tracks.associate { track ->
        track.id to searchFields(track.title, track.artist, track.albumArtist, track.album,
            track.genre, track.fileName, track.folder)
    }
    private val albumSearchFields = albums.associate { album ->
        album.id to searchFields(album.title, album.artist, album.year?.toString(),
            album.tracks.mapNotNull { it.genre }.joinToString(" "))
    }
    private val artistSearchFields = artists.associate { artist ->
        artist.name to searchFields(artist.name, artist.tracks.mapNotNull { it.genre }.joinToString(" "))
    }
    private val genreSearchFields = genres.associate { genre -> genre.id to searchFields(genre.name) }

    fun resolve(ids: List<String>) = ids.mapNotNull(byId::get)
    fun recentAlbums(history: List<String>) = resolve(history).mapNotNull { byAlbum[it.albumId] }.distinctBy { it.id }

    fun search(query: String, playlists: List<Playlist>): Results {
        val tokens = searchTokens(query)
        if (tokens.isEmpty()) return Results()
        return Results(
            songs = tracks.filter { trackSearchFields.getValue(it.id).matches(tokens) }
                .sortedByDescending { trackSearchFields.getValue(it.id).matchesPrimary(tokens) },
            albums = albums.filter { albumSearchFields.getValue(it.id).matches(tokens) }
                .sortedByDescending { albumSearchFields.getValue(it.id).matchesPrimary(tokens) },
            artists = artists.filter { artistSearchFields.getValue(it.name).matches(tokens) },
            playlists = playlists.filter { searchFields(it.name).matches(tokens) },
            genres = genres.filter { genreSearchFields.getValue(it.id).matches(tokens) },
        )
    }
}

data class Results(
    val songs: List<Track> = emptyList(),
    val albums: List<Album> = emptyList(),
    val artists: List<Artist> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val genres: List<Genre> = emptyList(),
)

const val FAVORITES = "favorites"

data class Playlist(
    val id: String,
    val name: String,
    val trackIds: List<String> = emptyList(),
    val modified: Long = 0,
) {
    fun add(ids: List<String>) = copy(trackIds = (trackIds + ids).distinct())
    fun remove(id: String) = copy(trackIds = trackIds - id)
}

fun count(n: Int, singular: String) = "$n $singular${if (n == 1) "" else "s"}"
fun List<Track>.summary(): String {
    val minutes = sumOf { it.durationMs } / 60_000
    val duration = when {
        minutes >= 60 -> " · ${minutes / 60} h ${minutes % 60} min"
        minutes > 0 -> " · $minutes min"
        else -> ""
    }
    return count(size, "song") + duration
}

fun clock(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1000
    return if (seconds < 3600) String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
    else String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
}
