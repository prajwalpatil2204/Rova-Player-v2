package com.ppdev.rovaplayerv2.domain

import java.util.Locale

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

    fun resolve(ids: List<String>) = ids.mapNotNull(byId::get)
    fun recentAlbums(history: List<String>) = resolve(history).mapNotNull { byAlbum[it.albumId] }.distinctBy { it.id }

    fun search(query: String, playlists: List<Playlist>): Results {
        val q = query.trim()
        if (q.isEmpty()) return Results()
        fun String.matchesQuery() = contains(q, ignoreCase = true)
        return Results(
            tracks.filter { it.title.matchesQuery() || it.artist.matchesQuery() || it.album.matchesQuery() }
                .sortedByDescending { it.title.matchesQuery() },
            albums.filter { it.title.matchesQuery() || it.artist.matchesQuery() }
                .sortedByDescending { it.title.matchesQuery() },
            artists.filter { it.name.matchesQuery() },
            playlists.filter { it.name.matchesQuery() },
        )
    }
}

data class Results(
    val songs: List<Track> = emptyList(),
    val albums: List<Album> = emptyList(),
    val artists: List<Artist> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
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
