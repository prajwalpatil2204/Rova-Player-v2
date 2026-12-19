package com.ppdev.rovaplayerv2

import android.content.SharedPreferences
import com.ppdev.rovaplayerv2.domain.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PreferencesTest {
    @Test fun malformedPreferencePayloadsFallBackAndAreRemoved() {
        val prefs = MemoryPreferences(mapOf(
            "playlists" to "{broken",
            HISTORY_KEY to "[not valid",
            "queue" to "[also broken",
            "index" to 1,
            "position" to 42L,
            SETTINGS_KEY to "not json",
        ))

        assertEquals(listOf(Playlist(FAVORITES, "Liked songs")), prefs.playlists())
        assertTrue(prefs.history().isEmpty())
        assertEquals(SavedQueue(emptyList(), -1, 0), prefs.savedQueue())
        assertEquals(Settings(), prefs.settings())
        listOf("playlists", HISTORY_KEY, "queue", "index", "position", SETTINGS_KEY)
            .forEach { assertFalse("$it should be removed", prefs.contains(it)) }
    }

    @Test fun settingsRoundTripAndInvalidDspFallsBackSafely() {
        val prefs = MemoryPreferences()
        val settings = Settings(
            theme = ThemeMode.Light,
            tintArtwork = false,
            wallpaperColors = true,
            showFormats = false,
            pauseOnDisconnect = false,
            audioFocus = false,
            audioDecoder = AudioDecoder.FFmpeg,
            pcmOutputFormat = PcmOutputFormat.Float32,
            appVolume = .74f,
            playbackSpeed = 1.15f,
            pitchSemitones = 4,
            dsp = DspSettings(eqEnabled = true, bands = List(10) { if (it == 3) 4f else 0f },
                preampEnabled = true, preampDb = -2.5f, centerReductionEnabled = true,
                centerReduction = .65f, compressorEnabled = true),
        )

        prefs.save(settings)
        assertEquals(settings, prefs.settings())

        prefs.edit().putString(SETTINGS_KEY,
            """{"schema":1,"gains":[0,0,0,0,0,0,0,0,0,0],"db":999}""").apply()
        assertEquals(Settings(), prefs.settings())
        assertFalse(prefs.contains(SETTINGS_KEY))
    }

    @Test fun unknownAudioPreferencesFallBackToDefaults() {
        val gains = "[0,0,0,0,0,0,0,0,0,0]"
        val unknown = MemoryPreferences(mapOf(
            SETTINGS_KEY to """{"schema":1,"gains":$gains,"audioDecoder":"future-backend","pcmOutputFormat":"float64"}""",
        ))
        val legacy = MemoryPreferences(mapOf(
            SETTINGS_KEY to """{"schema":1,"gains":$gains}""",
        ))

        assertEquals(AudioDecoder.Android, unknown.settings().audioDecoder)
        assertEquals(PcmOutputFormat.Default, unknown.settings().pcmOutputFormat)
        assertEquals(1f, unknown.settings().appVolume)
        assertEquals(1f, unknown.settings().playbackSpeed)
        assertEquals(0, unknown.settings().pitchSemitones)
        assertEquals(AudioDecoder.Android, legacy.settings().audioDecoder)
        assertEquals(PcmOutputFormat.Default, legacy.settings().pcmOutputFormat)
        assertEquals(1f, legacy.settings().appVolume)
        assertEquals(1f, legacy.settings().playbackSpeed)
        assertFalse(legacy.settings().dsp.centerReductionEnabled)
        assertFalse(legacy.settings().dsp.compressorEnabled)
    }

    @Test fun outOfRangeSoundControlsAreDiscardedAsOneInvalidSettingsSnapshot() {
        val gains = "[0,0,0,0,0,0,0,0,0,0]"
        val prefs = MemoryPreferences(mapOf(
            SETTINGS_KEY to """{"schema":1,"gains":$gains,"appVolume":1.2,"playbackSpeed":1.03,"pitchSemitones":13}""",
        ))

        assertEquals(Settings(), prefs.settings())
        assertFalse(prefs.contains(SETTINGS_KEY))
    }

    @Test fun playlistsAlwaysIncludeFavoritesAndIgnoreMalformedEntries() {
        val prefs = MemoryPreferences()
        prefs.edit().putString("playlists", """
            [
              {"id":"mix","name":"Road trip","ids":["content://one",5,"content://two"],"modified":12},
              {"id":"empty-name","name":"   ","ids":[]},
              {"id":"mix","name":"duplicate","ids":[]},
              null,
              {"id":"favorites","name":"wrong title","ids":["content://liked"]}
            ]
        """.trimIndent()).apply()

        assertEquals(listOf(
            Playlist(FAVORITES, "Liked songs", listOf("content://liked")),
            Playlist("mix", "Road trip", listOf("content://one", "content://two"), 12),
        ), prefs.playlists())
    }

    @Test fun playlistWritesNormalizeNamesIdsAndFavoriteInvariant() {
        val prefs = MemoryPreferences()
        prefs.savePlaylists(listOf(
            Playlist("road", "  Road trip  ", listOf("content://one", "content://one", " "), -1),
            Playlist(FAVORITES, "renamed", listOf("content://liked")),
        ))

        assertEquals(listOf(
            Playlist(FAVORITES, "Liked songs", listOf("content://liked")),
            Playlist("road", "Road trip", listOf("content://one"), 0),
        ), prefs.playlists())
    }

    @Test fun savedQueueRejectsInvalidRowsAndMaintainsIndexAlignment() {
        val prefs = MemoryPreferences()
        assertTrue(prefs.saveQueue(listOf("content://first", "content://current", "content://last"), 1, -5))
        assertEquals(SavedQueue(listOf("content://first", "content://current", "content://last"), 1, 0),
            prefs.savedQueue())

        prefs.edit().putString("queue", "[\"content://first\",42,\"content://current\"]")
            .putInt("index", 2).putLong("position", 123).apply()
        assertEquals(SavedQueue(emptyList(), -1, 0), prefs.savedQueue())
        assertFalse(prefs.contains("queue"))
    }

    @Test fun rejectedQueueSnapshotClearsThePreviousQueueInsteadOfRestoringStaleData() {
        val prefs = MemoryPreferences()
        assertTrue(prefs.saveQueue(listOf("content://old"), 0, 900))

        assertFalse(prefs.saveQueue(listOf("x".repeat(8_193)), 0, 0))
        assertEquals(SavedQueue(emptyList(), -1, 0), prefs.savedQueue())
    }

    @Test fun savingAnEmptyQueueClearsStalePersistedQueueState() {
        val prefs = MemoryPreferences()
        assertTrue(prefs.saveQueue(listOf("content://old"), 0, 900))

        assertFalse(prefs.saveQueue(emptyList(), -1, 0))
        assertEquals(SavedQueue(emptyList(), -1, 0), prefs.savedQueue())
    }

    @Test fun checkpointUpdatesOnlyTheSavedPositionAndQueueIndex() {
        val prefs = MemoryPreferences()
        assertTrue(prefs.saveQueue(listOf("content://one", "content://two"), 0, 100))

        assertTrue(prefs.checkpointQueue(1, 700))
        assertEquals(SavedQueue(listOf("content://one", "content://two"), 1, 700), prefs.savedQueue())

        val empty = MemoryPreferences()
        assertFalse(empty.checkpointQueue(0, 100))
        assertFalse(empty.contains("queue"))
    }
}

/** Isolated in-memory SharedPreferences fake so corruption handling is testable on the JVM. */
private class MemoryPreferences(initial: Map<String, Any?> = emptyMap()) : SharedPreferences {
    private val values = initial.toMutableMap()

    override fun getAll(): MutableMap<String, *> {
        val copy = mutableMapOf<String, Any?>()
        values.forEach { (key, value) -> copy[key] = if (value is Set<*>) value.toMutableSet() else value }
        return copy
    }

    override fun getString(key: String?, defValue: String?): String? = when {
        !values.containsKey(key) -> defValue
        values[key] == null -> null
        values[key] is String -> values[key] as String
        else -> throw ClassCastException("Preference is not a String")
    }

    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = when {
        !values.containsKey(key) -> defValues
        values[key] == null -> null
        values[key] is Set<*> -> (values[key] as Set<String>).toMutableSet()
        else -> throw ClassCastException("Preference is not a String set")
    }

    override fun getInt(key: String?, defValue: Int): Int = if (!values.containsKey(key)) defValue
        else values[key] as? Int ?: throw ClassCastException("Preference is not an Int")
    override fun getLong(key: String?, defValue: Long): Long = if (!values.containsKey(key)) defValue
        else values[key] as? Long ?: throw ClassCastException("Preference is not a Long")
    override fun getFloat(key: String?, defValue: Float): Float = if (!values.containsKey(key)) defValue
        else values[key] as? Float ?: throw ClassCastException("Preference is not a Float")
    override fun getBoolean(key: String?, defValue: Boolean): Boolean = if (!values.containsKey(key)) defValue
        else values[key] as? Boolean ?: throw ClassCastException("Preference is not a Boolean")
    override fun contains(key: String?): Boolean = values.containsKey(key)
    override fun edit(): SharedPreferences.Editor = MemoryEditor()
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

    private inner class MemoryEditor : SharedPreferences.Editor {
        private val updates = mutableMapOf<String, Any?>()
        private val removals = mutableSetOf<String>()
        private var clearFirst = false

        override fun putString(key: String?, value: String?): SharedPreferences.Editor = update(key, value)
        override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor =
            update(key, values?.toMutableSet())
        override fun putInt(key: String?, value: Int): SharedPreferences.Editor = update(key, value)
        override fun putLong(key: String?, value: Long): SharedPreferences.Editor = update(key, value)
        override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = update(key, value)
        override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = update(key, value)

        private fun update(key: String?, value: Any?): SharedPreferences.Editor {
            requireNotNull(key)
            removals.remove(key)
            if (value == null) removals.add(key) else updates[key] = value
            return this
        }

        override fun remove(key: String?): SharedPreferences.Editor {
            requireNotNull(key)
            updates.remove(key)
            removals.add(key)
            return this
        }

        override fun clear(): SharedPreferences.Editor {
            clearFirst = true
            return this
        }

        override fun commit(): Boolean {
            applyChanges()
            return true
        }

        override fun apply() = applyChanges()

        private fun applyChanges() {
            if (clearFirst) values.clear()
            removals.forEach { values.remove(it) }
            values.putAll(updates)
        }
    }
}
