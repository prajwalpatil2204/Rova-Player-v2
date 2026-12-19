package com.ppdev.rovaplayerv2

import android.content.Context
import android.content.SharedPreferences
import com.ppdev.rovaplayerv2.domain.*
import org.json.JSONArray
import org.json.JSONObject

internal const val SETTINGS_KEY = "settings"
internal const val HISTORY_KEY = "history"
private const val QUEUE_KEY = "queue"
private const val INDEX_KEY = "index"
private const val POSITION_KEY = "position"
private const val PLAYLISTS_KEY = "playlists"
private const val MAX_SETTINGS_CHARS = 64 * 1024
private const val MAX_JSON_CHARS = 8 * 1024 * 1024
private const val MAX_QUEUE_CHARS = 4 * 1024 * 1024
private const val MAX_PLAYLISTS = 500
private const val MAX_TRACK_IDS = 10_000
private const val MAX_QUEUE_ITEMS = 20_000
private const val MAX_HISTORY_ITEMS = 100
private const val MAX_URI_CHARS = 8_192
private const val MAX_PLAYLIST_NAME_CHARS = 100

internal fun Context.preferences(): SharedPreferences = getSharedPreferences("rova", Context.MODE_PRIVATE)

private fun SharedPreferences.readString(key: String, fallback: String? = null): String? = try {
    getString(key, fallback)
} catch (_: Exception) {
    edit().remove(key).apply()
    null
}

private fun SharedPreferences.removeIfPresent(vararg keys: String) {
    if (keys.any { contains(it) }) edit().also { editor -> keys.forEach { editor.remove(it) } }.apply()
}

private fun SharedPreferences.jsonArray(key: String, fallback: String = "[]"): JSONArray? {
    val raw = readString(key, fallback) ?: return null
    if (raw.length > MAX_JSON_CHARS) {
        edit().remove(key).apply()
        return null
    }
    return try {
        JSONArray(raw)
    } catch (_: Exception) {
        edit().remove(key).apply()
        null
    }
}

private fun JSONArray.strings(limit: Int, maxLength: Int): List<String> = buildList {
    for (i in 0 until minOf(length(), limit)) {
        val value = opt(i) as? String ?: continue
        if (value.isNotBlank() && value.length <= maxLength) add(value)
    }
}

private fun JSONArray.strictStrings(limit: Int, maxLength: Int): List<String>? {
    if (length() > limit) return null
    val result = ArrayList<String>(length())
    for (i in 0 until length()) {
        val value = opt(i) as? String ?: return null
        if (value.isBlank() || value.length > maxLength) return null
        result.add(value)
    }
    return result
}

private fun JSONObject.string(key: String): String? = opt(key) as? String

private fun themeMode(value: String?): ThemeMode = when (value?.lowercase()) {
    "system" -> ThemeMode.System
    "light" -> ThemeMode.Light
    "dark" -> ThemeMode.Dark
    else -> ThemeMode.Dark
}

private fun audioDecoder(value: String?): AudioDecoder = when (value?.lowercase()) {
    "ffmpeg" -> AudioDecoder.FFmpeg
    "android" -> AudioDecoder.Android
    else -> AudioDecoder.Android
}

private fun pcmOutputFormat(value: String?): PcmOutputFormat = when (value?.lowercase()) {
    "float32" -> PcmOutputFormat.Float32
    else -> PcmOutputFormat.Default
}

private fun SharedPreferences.resetSettings(): Settings {
    edit().remove(SETTINGS_KEY).apply()
    return Settings()
}

internal fun SharedPreferences.settings(): Settings {
    val raw = readString(SETTINGS_KEY) ?: return Settings()
    if (raw.length > MAX_SETTINGS_CHARS) return resetSettings()
    return try {
        val data = JSONObject(raw)
        if (data.has("schema") && data.optInt("schema", -1) != 1) return Settings()
        val gains = data.optJSONArray("gains") ?: return resetSettings()
        if (gains.length() != bandFrequencies.size) return resetSettings()
        Settings(
            theme = themeMode(data.string("theme")),
            tintArtwork = data.optBoolean("tint", true),
            wallpaperColors = data.optBoolean("dynamic"),
            showFormats = data.optBoolean("formats", true),
            pauseOnDisconnect = data.optBoolean("noisy", true),
            audioFocus = data.optBoolean("focus", true),
            audioDecoder = audioDecoder(data.string("audioDecoder")),
            pcmOutputFormat = pcmOutputFormat(data.string("pcmOutputFormat")),
            appVolume = data.optDouble("appVolume", 1.0).toFloat(),
            playbackSpeed = data.optDouble("playbackSpeed", 1.0).toFloat(),
            pitchSemitones = data.optInt("pitchSemitones", 0),
            dsp = DspSettings(
                eqEnabled = data.optBoolean("eq"),
                bands = List(bandFrequencies.size) { gains.getDouble(it).toFloat() },
                preampEnabled = data.optBoolean("preamp"),
                preampDb = data.optDouble("db", 0.0).toFloat(),
                centerReductionEnabled = data.optBoolean("centerReductionEnabled"),
                centerReduction = data.optDouble("centerReduction", 0.5).toFloat(),
                compressorEnabled = data.optBoolean("compressorEnabled"),
            ),
        )
    } catch (_: Exception) {
        resetSettings()
    }
}

internal fun SharedPreferences.save(settings: Settings) {
    val data = JSONObject().apply {
        put("schema", 1)
        // Persist stable identifiers rather than enum implementation names.
        put("theme", settings.theme.name.lowercase())
        put("tint", settings.tintArtwork)
        put("dynamic", settings.wallpaperColors)
        put("formats", settings.showFormats)
        put("noisy", settings.pauseOnDisconnect)
        put("focus", settings.audioFocus)
        put("audioDecoder", if (settings.audioDecoder == AudioDecoder.FFmpeg) "ffmpeg" else "android")
        put("pcmOutputFormat", if (settings.pcmOutputFormat == PcmOutputFormat.Float32) "float32" else "default")
        put("appVolume", settings.appVolume.toDouble())
        put("playbackSpeed", settings.playbackSpeed.toDouble())
        put("pitchSemitones", settings.pitchSemitones)
        put("eq", settings.dsp.eqEnabled)
        put("gains", JSONArray(settings.dsp.bands))
        put("preamp", settings.dsp.preampEnabled)
        put("db", settings.dsp.preampDb.toDouble())
        put("centerReductionEnabled", settings.dsp.centerReductionEnabled)
        put("centerReduction", settings.dsp.centerReduction.toDouble())
        put("compressorEnabled", settings.dsp.compressorEnabled)
    }
    edit().putString(SETTINGS_KEY, data.toString()).apply()
}

private fun normalizeIds(ids: Iterable<String>, limit: Int, maxChars: Int, charBudget: Int): Pair<List<String>, Int> {
    val result = ArrayList<String>(minOf(limit, 256))
    val seen = HashSet<String>()
    var remaining = charBudget
    for (id in ids) {
        if (result.size >= limit) break
        if (id.isBlank() || id.length > maxChars || !seen.add(id)) continue
        val cost = JSONObject.quote(id).length + 1
        if (cost > remaining) break
        result.add(id)
        remaining -= cost
    }
    return result to remaining
}

internal fun SharedPreferences.playlists(): List<Playlist> {
    val fallback = Playlist(FAVORITES, "Liked songs")
    val data = jsonArray(PLAYLISTS_KEY) ?: return listOf(fallback)
    val decoded = buildList {
        for (i in 0 until minOf(data.length(), MAX_PLAYLISTS)) {
            val entry = data.optJSONObject(i) ?: continue
            val id = entry.string("id")?.takeIf { it.isNotBlank() && it.length <= 128 } ?: continue
            val name = entry.string("name")?.trim()?.take(MAX_PLAYLIST_NAME_CHARS).orEmpty()
            if (id != FAVORITES && name.isBlank()) continue
            val ids = entry.optJSONArray("ids")?.strings(MAX_TRACK_IDS, MAX_URI_CHARS).orEmpty().distinct()
            add(Playlist(id, name, ids, entry.optLong("modified").coerceAtLeast(0)))
        }
    }.distinctBy(Playlist::id)
    val favorite = decoded.firstOrNull { it.id == FAVORITES }
        ?.copy(name = "Liked songs") ?: fallback
    return listOf(favorite) + decoded.filterNot { it.id == FAVORITES }
}

internal fun SharedPreferences.savePlaylists(playlists: List<Playlist>) {
    val unique = playlists.asSequence()
        .filter { it.id.isNotBlank() && it.id.length <= 128 }
        .distinctBy(Playlist::id)
        .filter { it.id == FAVORITES || it.name.isNotBlank() }
        .toList()
    val favorites = unique.firstOrNull { it.id == FAVORITES } ?: Playlist(FAVORITES, "Liked songs")
    val ordered = listOf(favorites) + unique.filterNot { it.id == FAVORITES }.take(MAX_PLAYLISTS - 1)
    var remainingChars = MAX_JSON_CHARS / 2
    val data = JSONArray()
    ordered.forEach { playlist ->
        val (ids, budget) = normalizeIds(playlist.trackIds, MAX_TRACK_IDS, MAX_URI_CHARS, remainingChars)
        remainingChars = budget
        val name = if (playlist.id == FAVORITES) "Liked songs" else playlist.name.trim().take(MAX_PLAYLIST_NAME_CHARS)
        data.put(JSONObject().put("id", playlist.id).put("name", name)
            .put("ids", JSONArray(ids)).put("modified", playlist.modified.coerceAtLeast(0)))
    }
    edit().putString(PLAYLISTS_KEY, data.toString()).apply()
}

internal fun SharedPreferences.history(): List<String> =
    jsonArray(HISTORY_KEY)?.strings(MAX_HISTORY_ITEMS, MAX_URI_CHARS)?.distinct().orEmpty()

internal fun SharedPreferences.saveHistory(ids: List<String>) {
    val clean = normalizeIds(ids, MAX_HISTORY_ITEMS, MAX_URI_CHARS, MAX_JSON_CHARS / 4).first
    val data = JSONArray().apply { clean.forEach { put(it) } }
    edit().putString(HISTORY_KEY, data.toString()).apply()
}

/** Reject oversized/invalid snapshots rather than silently restoring a different queue. */
internal fun SharedPreferences.clearSavedQueue() = removeIfPresent(QUEUE_KEY, INDEX_KEY, POSITION_KEY)

/** Store only the changing checkpoint fields; avoid rebuilding the queue JSON every few seconds. */
internal fun SharedPreferences.checkpointQueue(index: Int, positionMs: Long): Boolean {
    if (index < 0) return false
    val raw = readString(QUEUE_KEY) ?: run {
        clearSavedQueue()
        return false
    }
    if (raw.length > MAX_QUEUE_CHARS) {
        clearSavedQueue()
        return false
    }
    val savedIndex = try { getInt(INDEX_KEY, -1) } catch (_: Exception) { -1 }
    val savedPosition = try { getLong(POSITION_KEY, 0) } catch (_: Exception) { Long.MIN_VALUE }
    val position = positionMs.coerceAtLeast(0)
    if (savedIndex == index && savedPosition == position) return true
    edit().putInt(INDEX_KEY, index).putLong(POSITION_KEY, position).apply()
    return true
}

internal fun SharedPreferences.saveQueue(ids: List<String>, index: Int, positionMs: Long): Boolean {
    if (ids.isEmpty() || ids.size > MAX_QUEUE_ITEMS || index !in ids.indices) {
        clearSavedQueue()
        return false
    }
    var chars = 2L
    for (id in ids) {
        if (id.isBlank() || id.length > MAX_URI_CHARS) {
            clearSavedQueue()
            return false
        }
        chars += JSONObject.quote(id).length + 1L
        if (chars > MAX_QUEUE_CHARS) {
            clearSavedQueue()
            return false
        }
    }
    val data = JSONArray().apply { ids.forEach { put(it) } }
    val encoded = data.toString()
    if (encoded.length > MAX_QUEUE_CHARS) {
        clearSavedQueue()
        return false
    }
    edit().putString(QUEUE_KEY, encoded).putInt(INDEX_KEY, index)
        .putLong(POSITION_KEY, positionMs.coerceAtLeast(0)).apply()
    return true
}

internal fun SharedPreferences.savedQueue(): SavedQueue {
    val array = jsonArray(QUEUE_KEY)
    val ids = array?.strictStrings(MAX_QUEUE_ITEMS, MAX_URI_CHARS)
    if (ids == null) {
        clearSavedQueue()
        return SavedQueue(emptyList(), -1, 0)
    }
    val index = try { getInt(INDEX_KEY, -1) } catch (_: Exception) { -1 }
    val position = try { getLong(POSITION_KEY, 0) } catch (_: Exception) { 0 }
    if (ids.isEmpty() || index !in ids.indices) {
        clearSavedQueue()
        return SavedQueue(emptyList(), -1, 0)
    }
    return SavedQueue(ids, index, position.coerceAtLeast(0))
}
