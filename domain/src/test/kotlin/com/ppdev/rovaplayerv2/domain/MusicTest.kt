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

    @Test fun genresNormalizeWhitespaceAndCaseAndSearchByTag() {
        val library = Library(listOf(
            track("new-jazz", title = "Blue", genre = " jazz  ", modified = 3),
            track("old-jazz", title = "Night", genre = "Jazz", modified = 2),
            track("rock", genre = "Rock", modified = 1),
            track("plain-cafe", genre = "Cafe"),
            track("accented-cafe", genre = "Café", modified = -1),
            track("untagged", genre = "  \t "),
        ))

        assertEquals(listOf("Cafe", "Jazz", "Rock"), library.genres.map { it.name })
        val cafe = library.byGenre.getValue("cafe")
        assertEquals(listOf("plain-cafe", "accented-cafe"), cafe.tracks.map { it.id })
        val jazz = library.byGenre.getValue("jazz")
        assertEquals(listOf("new-jazz", "old-jazz"), jazz.tracks.map { it.id })

        val results = library.search(" JAZZ ", emptyList())
        assertEquals(listOf("Jazz"), results.genres.map { it.name })
        assertEquals(listOf("new-jazz", "old-jazz"), results.songs.map { it.id })
        assertEquals(listOf("Cafe"), library.search("café", emptyList()).genres.map { it.name })
    }

    @Test fun searchMatchesAllTermsAcrossMetadataAndIgnoresAccents() {
        val library = Library(listOf(
            track("joga", artist = "Björk", albumArtist = "Björk", album = "Debut", title = "Jóga", fileName = "01-Joga.flac"),
            track("duet", artist = "Guest", albumArtist = "Björk", album = "Debut", title = "Duet", fileName = "02-duet.flac"),
            track("ambient", artist = "Else", albumArtist = "Else", album = "Other", title = "Track", folder = "Ambient Set"),
        ))

        assertEquals(listOf("joga"), library.search("bjork joga", emptyList()).songs.map { it.id })
        assertEquals(listOf("duet"), library.search("bjork duet", emptyList()).songs.map { it.id })
        assertEquals(listOf("joga"), library.search("01-joga.flac", emptyList()).songs.map { it.id })
        assertEquals(listOf("ambient"), library.search("ambient set", emptyList()).songs.map { it.id })
    }

    private fun track(
        id: String, artist: String = "Artist", albumArtist: String = artist,
        album: String = "Album", title: String = id, number: Int? = null,
        genre: String? = null, fileName: String = title, folder: String = "", modified: Long = 0,
    ) = Track(id, title, artist, album, albumArtist, number = number, genre = genre,
        fileName = fileName, folder = folder, modified = modified)
}
