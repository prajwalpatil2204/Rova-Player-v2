package com.ppdev.rovaplayerv2.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsAndQueueTest {
    @Test fun lrcParserExpandsRepeatedTimesAppliesOffsetAndSorts() {
        val lines = parseLyrics("""
            [ar:Example]
            [offset:250]
            [00:03.20][00:04.3]second phrase
            [00:01.1]first phrase
            [00:09.00]
        """.trimIndent())
        assertEquals(listOf(850L, 2_950L, 4_050L), lines.map { it.timeMs })
        assertEquals(listOf("first phrase", "second phrase", "second phrase"), lines.map { it.text })
    }

    @Test fun activeLyricUsesTheLastTimestampAtOrBeforePosition() {
        val lines = listOf(LyricLine(1_000, "one"), LyricLine(2_000, "two"))
        assertEquals(-1, lines.currentLine(0))
        assertEquals(0, lines.currentLine(1_999))
        assertEquals(1, lines.currentLine(2_000))
    }

    @Test fun savedQueueDropsMissingAndUnsupportedTracksWithoutChangingTheCurrentSong() {
        val playable = Track("ok", "Okay", "Artist", "Album", durationMs = 10_000,
            stream = Stream(mime = "audio/flac", decoder = "flac"))
        val unsupported = Track("bad", "Unsupported", "Artist", "Album", stream = Stream(mime = "audio/flac", decoderIssue = "No decoder"))
        val library = Library(listOf(playable, unsupported))
        val restored = SavedQueue(listOf("gone", "bad", "ok"), index = 2, positionMs = 9_000).restore(library)
        assertEquals(SavedQueue(listOf("ok"), index = 0, positionMs = 9_000), restored)
        assertEquals(SavedQueue(listOf("ok"), index = 0, positionMs = 9_999),
            SavedQueue(listOf("ok"), index = 0, positionMs = Long.MAX_VALUE).restore(library))
        assertNull(SavedQueue(listOf("bad", "ok"), index = 0, positionMs = 0).restore(library))
        assertNull(SavedQueue(listOf("gone"), index = 0, positionMs = -1).restore(library))
    }

    @Test fun dolbyFormatsAreRejectedOnlyWhenTheDecoderProbeReportsAProblem() {
        assertNull(Stream(mime = "audio/ac3").problem)
        assertNull(Stream(mime = "audio/eac3-joc").problem)
        assertEquals("No decoder", Stream(mime = "audio/ac4", decoderIssue = "No decoder").problem)
    }

    @Test fun dspSettingsAreBoundedAndPresetsDescribeTheActiveChain() {
        val active = DspSettings(eqEnabled = true, preampEnabled = true, preampDb = 3f)
        assertEquals("Preamp +3.0 dB → EQ · Flat", active.description)
        assertEquals("Custom", active.copy(bands = List(10) { if (it == 2) 0.5f else 0f }).preset)
        assertFalse(DspSettings().eqEnabled)
        val vocalEffect = active.copy(centerReductionEnabled = true, centerReduction = .65f, compressorEnabled = true)
        assertEquals("Preamp +3.0 dB → EQ · Flat → Center reduction · 65% → Compressor", vocalEffect.description)
        assertTrue(runCatching { DspSettings(preampDb = 12.5f) }.isFailure)
        assertTrue(runCatching { DspSettings(bands = listOf(0f)) }.isFailure)
        assertTrue(runCatching { DspSettings(centerReduction = 1.01f) }.isFailure)
        assertTrue(runCatching { Settings(appVolume = 1.01f) }.isFailure)
        assertTrue(runCatching { Settings(playbackSpeed = 1.03f) }.isFailure)
        assertEquals("×0.90", playbackSpeedLabel(.90f))
    }
}
