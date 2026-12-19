package com.ppdev.rovaplayerv2

import android.app.Application
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ppdev.rovaplayerv2.domain.*
import com.ppdev.rovaplayerv2.library.LibraryScanner
import com.ppdev.rovaplayerv2.playback.PlayerConnection
import com.ppdev.rovaplayerv2.playback.audioRoutes
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class CollectionState(
    val music: Library = Library(),
    val folders: List<MusicFolder> = emptyList(),
    val scanCount: Int? = 0,
)

internal class RovaViewModel(app: Application) : AndroidViewModel(app) {
    private val events = Channel<String>(Channel.BUFFERED)
    val messages = events.receiveAsFlow()
    private val prefs = app.preferences()
    private val resolver = app.contentResolver
    private val scanner = LibraryScanner(app)
    private val scanLock = Mutex()
    private var scan: Job? = null
    private val scanGeneration = java.util.concurrent.atomic.AtomicLong()
    private val connection = PlayerConnection(app, viewModelScope, ::message)
    val player: PlaybackController = connection
    val outputs = app.audioRoutes().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val collectionState = MutableStateFlow(CollectionState())
    val collection = collectionState.asStateFlow()
    private val settingsState: MutableStateFlow<Settings> = MutableStateFlow(prefs.settings())
    val settings: StateFlow<Settings> = settingsState.asStateFlow()
    private val playlistState: MutableStateFlow<List<Playlist>> = MutableStateFlow(prefs.playlists())
    val playlists: StateFlow<List<Playlist>> = playlistState.asStateFlow()
    private val historyState: MutableStateFlow<List<String>> = MutableStateFlow(prefs.history())
    val history: StateFlow<List<String>> = historyState.asStateFlow()
    private val historyListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == HISTORY_KEY) historyState.value = prefs.history()
    }

    init {
        prefs.registerOnSharedPreferenceChangeListener(historyListener)
        rescan(manual = false)
    }

    fun message(text: String) { events.trySend(text) }

    fun changeSettings(value: Settings) {
        if (value == settings.value) return
        val decoderChanged = value.audioDecoder != settings.value.audioDecoder
        settingsState.value = value
        prefs.save(value)
        if (decoderChanged) rescan(manual = false)
    }

    fun savePlaylist(playlist: Playlist) {
        val value = playlist.copy(modified = System.currentTimeMillis())
        val updated = listOf(value) + playlists.value.filterNot { it.id == value.id }
        playlistState.value = updated
        prefs.savePlaylists(updated)
    }

    fun deletePlaylist(playlist: Playlist) {
        if (playlist.id == FAVORITES) return
        val updated = playlists.value.filterNot { it.id == playlist.id }
        playlistState.value = updated
        prefs.savePlaylists(updated)
    }

    fun like(track: Track) {
        val liked = playlists.value.first { it.id == FAVORITES }
        savePlaylist(if (track.id in liked.trackIds) liked.remove(track.id) else liked.add(listOf(track.id)))
    }

    fun addFolder(uri: Uri) {
        try {
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            rescan()
        } catch (_: Exception) {
            message("Could not save access to this folder. Try another music folder.")
        }
    }

    fun forgetFolder(folder: MusicFolder) {
        try {
            resolver.releasePersistableUriPermission(Uri.parse(folder.uri), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: Exception) {
            // The permission may already have been revoked by the document provider.
        }
        rescan()
    }

    fun rescan(manual: Boolean = true) {
        val audioDecoder = settings.value.audioDecoder
        val generation = scanGeneration.incrementAndGet()
        scan?.cancel()
        collectionState.update { it.copy(scanCount = 0) }
        scan = viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    scanLock.withLock {
                        scanner.scan(audioDecoder) { count ->
                            if (generation == scanGeneration.get()) collectionState.update { it.copy(scanCount = count) }
                        }
                    }
                }
                if (generation != scanGeneration.get()) return@launch
                collectionState.value = CollectionState(result.library, result.folders, scanCount = null)
                connection.updateLibrary(result.library)
                if (result.skipped > 0) message("Skipped ${count(result.skipped, "unreadable item")}")
                else if (manual) message("Library updated · ${count(result.library.tracks.size, "song")}")
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (generation == scanGeneration.get()) {
                    collectionState.update { it.copy(scanCount = null) }
                    message("Unable to scan your music. Check your folder access and try again.")
                }
            }
        }
    }

    suspend fun lyrics(track: Track): List<LyricLine> = withContext(Dispatchers.IO) {
        val uri = track.lyricsUri ?: return@withContext emptyList()
        try {
            resolver.openInputStream(Uri.parse(uri))?.bufferedReader(Charsets.UTF_8)?.use { reader ->
                val limit = 512 * 1024
                val text = StringBuilder(minOf(limit, 16 * 1024))
                val buffer = CharArray(8 * 1024)
                while (text.length < limit) {
                    currentCoroutineContext().ensureActive()
                    val read = reader.read(buffer, 0, minOf(buffer.size, limit - text.length))
                    if (read <= 0) break
                    text.append(buffer, 0, read)
                }
                parseLyrics(text.toString())
            }.orEmpty()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            emptyList()
        }
    }

    override fun onCleared() {
        prefs.unregisterOnSharedPreferenceChangeListener(historyListener)
        connection.release()
        super.onCleared()
    }
}
