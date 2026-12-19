package com.ppdev.rovaplayerv2.library

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.palette.graphics.Palette
import com.ppdev.rovaplayerv2.domain.*
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException

internal data class ScanResult(val library: Library, val folders: List<MusicFolder>, val skipped: Int)

/** Runs on Dispatchers.IO. Only walks trees explicitly granted by the system folder picker. */
internal class LibraryScanner(private val context: Context) {
    private inline fun <T> attemptOrNull(block: () -> T): T? = try {
        block()
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        null
    }

    private val resolver = context.contentResolver
    private val index = TrackIndex(context.filesDir)
    private val artworkDir = File(context.filesDir, "artwork")
    private val probe = DecoderProbe()

    private data class DocumentFile(
        val id: String, val name: String, val mime: String, val modified: Long, val size: Long,
    ) {
        val directory get() = mime == Document.MIME_TYPE_DIR
        val base get() = name.substringBeforeLast('.').lowercase()
        // This only selects candidates for inspection; never use an extension as a format tag.
        val music get() = mime.startsWith("audio/") || name.substringAfterLast('.').lowercase() in audioExtensions
    }

    private fun documents(uri: Uri): List<DocumentFile> {
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_SIZE)
        return checkNotNull(resolver.query(uri, columns, null, null, null)).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(DocumentFile(cursor.getString(0), cursor.getString(1).orEmpty(),
                        cursor.getString(2).orEmpty(), cursor.getLong(3), cursor.getLong(4)))
                }
            }
        }
    }

    suspend fun scan(audioDecoder: AudioDecoder, onProgress: (Int) -> Unit): ScanResult {
        val coroutine = currentCoroutineContext()
        val roots = resolver.persistedUriPermissions.filter { it.isReadPermission && DocumentsContract.isTreeUri(it.uri) }
        val cached = index.read().associateBy { it.id }
        val tracks = mutableListOf<Track>()
        val folders = mutableListOf<MusicFolder>()
        val covers = mutableMapOf<String, Cover>()
        val visited = hashSetOf<Pair<String, String>>()
        var skipped = 0
        artworkDir.mkdirs()

        for (permission in roots) {
            val tree = permission.uri
            fun uri(id: String) = DocumentsContract.buildDocumentUriUsingTree(tree, id)
            val root = DocumentsContract.getTreeDocumentId(tree)
            val name = attemptOrNull { documents(uri(root)).first().name }
                ?: root.substringAfterLast('/').substringAfterLast(':').ifBlank { "Music" }
            folders.add(MusicFolder(tree.toString(), name))
            val pending = ArrayDeque<Pair<String, String>>()
            pending.add(root to name)
            while (pending.isNotEmpty()) {
                coroutine.ensureActive()
                val (id, path) = pending.removeFirst()
                if (!visited.add(tree.toString() to id)) continue
                val children = attemptOrNull { documents(DocumentsContract.buildChildDocumentsUriUsingTree(tree, id)) }
                if (children == null) {
                    skipped++
                    continue
                }
                val lyrics = children.filter { it.name.endsWith(".lrc", ignoreCase = true) }.associateBy { it.base }
                for (file in children) {
                    coroutine.ensureActive()
                    if (file.directory) {
                        pending.add(file.id to "$path/${file.name}")
                        continue
                    }
                    if (!file.music || !visited.add(tree.toString() to file.id)) continue
                    val source = uri(file.id)
                    val existing = cached[source.toString()]?.takeIf {
                        it.modified > 0 && it.modified == file.modified && it.size == file.size && it.fileName == file.name &&
                            it.artwork?.let { cover -> File(cover.path).isFile } != false
                    }
                    val track = existing ?: attemptOrNull { readTrack(file, path, source, covers) }
                    if (track == null) {
                        skipped++
                        continue
                    }
                    track.artwork?.let { covers.putIfAbsent(track.albumId, it) }
                    tracks.add(track.copy(folder = path, folderUri = tree.toString(), stream = probe.evaluate(track.stream, audioDecoder),
                        lyricsUri = lyrics[file.base]?.let { uri(it.id).toString() }))
                    if (tracks.size % 10 == 0) onProgress(tracks.size)
                }
            }
        }
        coroutine.ensureActive()
        val items = tracks.map { it.copy(artwork = covers[it.albumId]) }
        if (index.write(items)) {
            val files = covers.values.mapTo(hashSetOf()) { it.path }
            artworkDir.listFiles()?.filterNot { it.path in files }?.forEach { it.delete() }
        }
        return ScanResult(Library(items), folders, skipped)
    }

    private fun readTrack(file: DocumentFile, path: String, uri: Uri, covers: Map<String, Cover>): Track {
        val reader = MediaMetadataRetriever()
        try {
            val readable = attemptOrNull { reader.setDataSource(context, uri); true } == true
            fun meta(key: Int): String? = if (readable) attemptOrNull {
                reader.extractMetadata(key)?.trim()?.takeIf(String::isNotBlank)
            } else null
            val artist = meta(MediaMetadataRetriever.METADATA_KEY_ARTIST) ?: "Unknown artist"
            val albumArtist = meta(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST) ?: artist
            val album = meta(MediaMetadataRetriever.METADATA_KEY_ALBUM) ?: path.substringAfterLast('/')
            val key = albumKey(albumArtist, album)
            val artwork = covers[key] ?: attemptOrNull { reader.embeddedPicture?.let(::cover) }
            val stream = inspectStream(context, uri)
            val bitrate = stream.bitrate ?: meta(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull()?.takeIf { it > 0 }
            return Track(
                id = uri.toString(), title = meta(MediaMetadataRetriever.METADATA_KEY_TITLE) ?: file.name.substringBeforeLast('.'),
                artist = artist, album = album, albumArtist = albumArtist, folder = path,
                durationMs = meta(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0,
                number = meta(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER)?.substringBefore('/')?.toIntOrNull(),
                year = meta(MediaMetadataRetriever.METADATA_KEY_YEAR)?.take(4)?.toIntOrNull(),
                genre = meta(MediaMetadataRetriever.METADATA_KEY_GENRE), stream = stream.copy(bitrate = bitrate),
                artwork = artwork, modified = file.modified, size = file.size, fileName = file.name,
            )
        } finally {
            try { reader.release() } catch (_: Exception) { /* Metadata is already copied. */ }
        }
    }

    private fun cover(bytes: ByteArray): Cover? {
        if (bytes.isEmpty() || bytes.size > MAX_EMBEDDED_ART_BYTES) return null
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        if (options.outWidth <= 0 || options.outHeight <= 0 ||
            maxOf(options.outWidth, options.outHeight) > MAX_ART_DIMENSION) return null
        options.inJustDecodeBounds = false
        options.inSampleSize = 1
        while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > 1200) {
            options.inSampleSize = (options.inSampleSize * 2).coerceAtMost(1 shl 16)
            if (options.inSampleSize == 1 shl 16) break
        }
        val image = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
        try {
            val file = File(artworkDir, "${UUID.randomUUID()}.jpg")
            val written = try {
                file.outputStream().use { image.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            } catch (_: Exception) {
                file.delete()
                return null
            }
            if (!written) {
                file.delete()
                return null
            }
            val dominant = try { Palette.from(image).generate().dominantSwatch?.rgb }
                catch (_: Exception) { null }
            return Cover(file.path, dominant)
        } finally {
            image.recycle()
        }
    }

    private companion object {
        const val MAX_EMBEDDED_ART_BYTES = 16 * 1024 * 1024
        const val MAX_ART_DIMENSION = 100_000
        val audioExtensions = setOf("flac", "mp3", "m4a", "wav", "ogg", "opus", "aac", "alac", "aiff", "wma", "ac3")
    }
}
