package com.ppdev.rovaplayerv2.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicTest {
    @Test fun albumKeysAreUnambiguousAndIndependentOfAlbumTitle() {
        assertEquals(albumKey("A", "BC"), albumKey("A", "BC"))
        assertFalse(albumKey("A", "BC") == albumKey("AB", "C"))
    }

    @Test fun qualityRequiresAnObservedCodecAndSampleRate() {
        assertEquals(Quality.HiRes, Stream(mime = "audio/flac", sampleRate = 96_000).quality)
        assertEquals(Quality.Lossless, Stream(mime = "audio/alac", sampleRate = 48_000).quality)
        assertEquals(Quality.Lossy, Stream(mime = "audio/opus", sampleRate = 48_000).quality)
        assertNull(Stream(mime = "audio/flac").quality)
        assertNull(Stream(mime = "audio/unknown", sampleRate = 96_000).quality)
    }

    @Test fun libraryGroupsAlbumsByAlbumArtistAndOrdersTracks() {
        val library = Library(listOf(
            track("two", artist = "Guest", albumArtist = "Main", album = "Record", number = 2),
            track("other", artist = "Other", albumArtist = "Main", album = "Other record", number = 1),
            track("one", artist = "Main", albumArtist = "Main", album = "Record", number = 1),
            track("same-title-different-artist", artist = "Different", albumArtist = "Different", album = "Record", number = 1),
        ))
        val album = library.byAlbum.getValue(albumKey("Main", "Record"))
        assertEquals(listOf("one", "two"), album.tracks.map { it.id })
        assertEquals(3, library.albums.size)
        assertEquals(listOf("Different", "Main"), library.artists.map { it.name })
    }

    @Test fun searchAndRecentAlbumsResolveCanonicalLibraryEntries() {
        val first = track("a", artist = "Mara", albumArtist = "Mara", album = "Low Tide", title = "Blue Hour", modified = 3)
        val second = track("b", artist = "Mara", albumArtist = "Mara", album = "Low Tide", title = "Still Water", modified = 2)
        val library = Library(listOf(first, second))
        assertEquals(listOf("a", "b"), library.search("mara", emptyList()).songs.map { it.id })
        assertEquals("Low Tide", library.search("tide", emptyList()).albums.single().title)
        assertEquals(listOf("Low Tide"), library.recentAlbums(listOf("a", "b", "a")).map { it.title })
        assertTrue(library.search("missing", emptyList()).songs.isEmpty())
    }

    private fun track(
        id: String, artist: String = "Artist", albumArtist: String = artist,
        album: String = "Album", title: String = id, number: Int? = null, modified: Long = 0,
    ) = Track(id, title, artist, album, albumArtist, number = number, modified = modified)
}
