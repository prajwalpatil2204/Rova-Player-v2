package com.ppdev.rovaplayerv2.library

import android.util.AtomicFile
import com.ppdev.rovaplayerv2.domain.Cover
import com.ppdev.rovaplayerv2.domain.Stream
import com.ppdev.rovaplayerv2.domain.Track
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** A disposable metadata cache. Persisted folder grants, not this file, define the library. */
internal class TrackIndex(directory: File) {
    private val file = AtomicFile(File(directory, "tracks-v1.jsonl"))

    fun read(): List<Track> {
        if (file.baseFile.length() > MAX_INDEX_BYTES) return emptyList()
        return try {
            file.openRead().bufferedReader(Charsets.UTF_8).useLines { lines ->
                val tracks = ArrayList<Track>()
                for (line in lines) {
                    if (tracks.size >= MAX_TRACKS) break
                    if (line.length > MAX_RECORD_CHARS) continue
                    try {
                        tracks.add(decode(JSONObject(line)))
                    } catch (_: Exception) {
                        // One interrupted/corrupt row should not discard every other cached tag.
                    }
                }
                tracks
            }
        } catch (_: IOException) {
            emptyList()
        } catch (_: SecurityException) {
            emptyList()
        }
    }

    fun write(tracks: List<Track>): Boolean {
        if (tracks.size > MAX_TRACKS) return false
        var output: java.io.FileOutputStream? = null
        try {
            val outputStream = file.startWrite()
            output = outputStream
            val writer = outputStream.bufferedWriter(Charsets.UTF_8)
            var estimatedSize = 0L
            for (track in tracks) {
                val line = encode(track).toString()
                estimatedSize += line.toByteArray(Charsets.UTF_8).size + 1L
                if (line.length > MAX_RECORD_CHARS || estimatedSize > MAX_INDEX_BYTES) {
                    file.failWrite(outputStream)
                    output = null
                    return false
                }
                writer.append(line).append('\n')
            }
            writer.flush()
            file.finishWrite(outputStream)
            output = null
            return true
        } catch (_: IOException) {
            output?.let { runCatching { file.failWrite(it) } }
            return false
        } catch (_: SecurityException) {
            output?.let { runCatching { file.failWrite(it) } }
            return false
        } catch (_: Exception) {
            output?.let { runCatching { file.failWrite(it) } }
            return false
        }
    }

    private fun encode(t: Track) = JSONObject().apply {
        put("id", t.id)
        put("title", t.title)
        put("artist", t.artist)
        put("album", t.album)
        put("albumArtist", t.albumArtist)
        put("number", t.number)
        put("year", t.year)
        put("genre", t.genre)
        put("duration", t.durationMs)
        put("folder", t.folder)
        put("folderUri", t.folderUri)
        put("fileName", t.fileName)
        put("size", t.size)
        put("modified", t.modified)
        put("cover", t.artwork?.path)
        put("tint", t.artwork?.dominantColor)
        put("lyrics", t.lyricsUri)
        put("mime", t.stream.mime)
        put("sampleRate", t.stream.sampleRate)
        put("bitDepth", t.stream.bitDepth)
        put("channels", t.stream.channels)
        put("bitrate", t.stream.bitrate)
    }

    // Decoder support is device-dependent and is re-evaluated on every scan.
    private fun decode(o: JSONObject) = with(o) {
        fun text(key: String) = optString(key).takeIf { it.isNotEmpty() }
        fun number(key: String) = optInt(key).takeIf { has(key) }
        Track(
            id = getString("id"), title = getString("title"), artist = getString("artist"),
            album = getString("album"), albumArtist = getString("albumArtist"), number = number("number"),
            year = number("year"), genre = text("genre"), durationMs = getLong("duration").coerceAtLeast(0),
            folder = getString("folder"), folderUri = text("folderUri"), fileName = getString("fileName"),
            size = getLong("size").coerceAtLeast(0), modified = getLong("modified").coerceAtLeast(0),
            artwork = text("cover")?.let { Cover(it, number("tint")) }, lyricsUri = text("lyrics"),
            stream = Stream(text("mime"), number("sampleRate"), number("bitDepth"), number("channels"), number("bitrate")),
        )
    }

    private companion object {
        const val MAX_TRACKS = 100_000
        const val MAX_RECORD_CHARS = 1024 * 1024
        const val MAX_INDEX_BYTES = 128L * 1024 * 1024
    }
}
