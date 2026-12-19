package com.ppdev.rovaplayerv2.playback

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.ppdev.rovaplayerv2.domain.*
import com.ppdev.rovaplayerv2.preferences
import com.ppdev.rovaplayerv2.savedQueue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.*
import java.io.File

/** The service owns the queue. The activity only binds to its session, including after recreation. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class PlayerConnection(
    private val context: Context,
    private val scope: CoroutineScope,
    private val message: (String) -> Unit,
) : PlaybackController, Player.Listener {
    private var controller: MediaController? = null
    private var library: Library? = null
    private var restored = false
    private var restoring = false
    private var restoreJob: Job? = null
    private var released = false
    private val playback = MutableStateFlow(Playback())
    override val state = playback.asStateFlow()
    override val positionMs = flow {
        while (true) {
            emit(controller?.currentPosition?.coerceAtLeast(0) ?: 0L)
            delay(250)
        }
    }.stateIn(scope, SharingStarted.WhileSubscribed(), 0L)

    private val connection = MediaController.Builder(context,
        SessionToken(context, ComponentName(context, PlaybackService::class.java))).buildAsync()

    init {
        connection.addListener({
            if (!released && !connection.isCancelled) {
                controller = runCatching { connection.get() }.getOrNull()
                controller?.addListener(this) ?: message("Could not connect to the playback service")
                sync()
            }
        }, ContextCompat.getMainExecutor(context))
    }

    fun updateLibrary(value: Library) {
        library = value
        sync()
    }

    private fun sync() {
        val player = controller ?: return
        val music = library ?: return
        if (!restored) {
            if (player.mediaItemCount > 0) {
                // Do not replace a queue that the live session has already restored or received.
                restored = true
            } else {
                restoreSavedQueue()
            }
        }
        for (i in player.mediaItemCount - 1 downTo 0) {
            val track = music.byId[player.getMediaItemAt(i).mediaId]
            if (track == null || track.stream.problem != null) player.removeMediaItem(i)
        }
        publish(player)
    }

    private fun restoreSavedQueue() {
        if (restoring || restored || released) return
        restoring = true
        restoreJob = scope.launch {
            var syncAfter = false
            try {
                // SharedPreferences JSON can contain thousands of IDs; do not parse it on the UI thread.
                val saved = withContext(Dispatchers.IO) { context.preferences().savedQueue() }
                val liveController = controller
                val liveLibrary = library
                if (!released && !restored && liveController != null && liveLibrary != null) {
                    when {
                        liveController.mediaItemCount > 0 -> {
                            restored = true
                            syncAfter = true
                        }
                        saved.ids.isEmpty() -> {
                            restored = true
                            syncAfter = true
                        }
                        else -> {
                            val queue = saved.restore(liveLibrary)
                            if (queue != null) {
                                restored = true
                                liveController.setMediaItems(
                                    liveLibrary.resolve(queue.ids).map { it.toMediaItem() }, queue.index, queue.positionMs,
                                )
                                syncAfter = true
                            } else if (liveLibrary.tracks.isNotEmpty()) {
                                // The completed scan confirms no current item in this queue is playable.
                                restored = true
                                syncAfter = true
                            }
                        }
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (!released) {
                    restored = true
                    syncAfter = true
                    message("Could not restore the saved playback queue")
                }
            } finally {
                restoring = false
                restoreJob = null
            }
            if (syncAfter && !released) sync()
        }
    }

    override fun onEvents(player: Player, events: Player.Events) = publish(player)

    override fun onPlayerError(error: PlaybackException) {
        Log.e("RovaPlayer", "Playback failed (${error.errorCodeName})", error)
        message("Can’t play this track · ${error.errorCodeName.removePrefix("ERROR_CODE_").replace('_', ' ').lowercase()}")
    }

    private fun publish(player: Player) {
        val tracks = library?.byId ?: return
        val current = tracks[player.currentMediaItem?.mediaId]
        val timeline = player.currentTimeline
        val upcoming = buildList {
            var index = player.currentMediaItemIndex
            // Follow the actual shuffled timeline, stopping before wraparound even on Repeat all.
            while (index in 0 until timeline.windowCount) {
                index = timeline.getNextWindowIndex(index, Player.REPEAT_MODE_OFF, player.shuffleModeEnabled)
                if (index < 0) break
                tracks[player.getMediaItemAt(index).mediaId]?.let { add(QueueEntry(index, it)) }
            }
        }
        playback.value = Playback(
            track = current, durationMs = player.duration.takeIf { it > 0 } ?: current?.durationMs ?: 0,
            playing = player.playWhenReady && player.playbackState != Player.STATE_ENDED && player.playerError == null,
            shuffle = player.shuffleModeEnabled, canSkip = player.hasNextMediaItem(), upcoming = upcoming,
            repeat = when (player.repeatMode) {
                Player.REPEAT_MODE_ALL -> Repeat.All
                Player.REPEAT_MODE_ONE -> Repeat.One
                else -> Repeat.Off
            },
        )
    }

    override fun dispatch(action: PlayerAction) {
        val player = controller?.takeIf { it.isConnected } ?: return message("Playback service is not connected")
        when (action) {
            is PlayerAction.Play -> {
                action.start?.stream?.problem?.let { return message("Can’t play · $it") }
                val tracks = action.tracks.filter { it.stream.problem == null }
                if (tracks.isEmpty()) return message("No playable songs in this selection")
                player.shuffleModeEnabled = action.shuffle
                val items = tracks.map { it.toMediaItem() }
                if (action.shuffle) player.setMediaItems(items)
                else player.setMediaItems(items, tracks.indexOfFirst { it.id == action.start?.id }.coerceAtLeast(0), 0)
                player.prepare()
                player.play()
            }
            PlayerAction.Toggle -> if (state.value.playing) player.pause() else {
                if (player.playbackState == Player.STATE_ENDED) player.seekToDefaultPosition()
                if (player.playbackState == Player.STATE_IDLE) player.prepare()
                player.play()
            }
            PlayerAction.Next -> if (player.hasNextMediaItem()) player.seekToNextMediaItem()
            PlayerAction.Previous -> player.seekToPrevious()
            PlayerAction.Shuffle -> player.shuffleModeEnabled = !player.shuffleModeEnabled
            PlayerAction.CycleRepeat -> player.repeatMode = when (player.repeatMode) {
                Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                else -> Player.REPEAT_MODE_OFF
            }
            is PlayerAction.Seek -> player.seekTo(action.ms.coerceAtLeast(0))
            is PlayerAction.Enqueue -> {
                action.track.stream.problem?.let { return message("Can’t play · $it") }
                if (player.mediaItemCount == 0) return dispatch(PlayerAction.Play(listOf(action.track)))
                if (action.next) {
                    player.shuffleModeEnabled = false
                    player.addMediaItem(player.currentMediaItemIndex + 1, action.track.toMediaItem())
                } else player.addMediaItem(action.track.toMediaItem())
                message(if (action.next) "Playing next" else "Added to queue")
            }
            is PlayerAction.Jump -> if (action.index in 0 until player.mediaItemCount) {
                player.seekToDefaultPosition(action.index)
                if (player.playbackState == Player.STATE_IDLE) player.prepare()
                player.play()
            }
            is PlayerAction.Move -> if (!player.shuffleModeEnabled && action.from > player.currentMediaItemIndex &&
                action.to > player.currentMediaItemIndex && maxOf(action.from, action.to) < player.mediaItemCount) {
                player.moveMediaItem(action.from, action.to)
            }
            is PlayerAction.Remove -> if (action.index in 0 until player.mediaItemCount && action.index != player.currentMediaItemIndex) {
                player.removeMediaItem(action.index)
            }
            PlayerAction.ClearUpcoming -> {
                player.repeatMode = Player.REPEAT_MODE_OFF
                if (player.shuffleModeEnabled) {
                    state.value.upcoming.map { it.index }.sortedDescending().forEach(player::removeMediaItem)
                } else player.removeMediaItems(player.currentMediaItemIndex + 1, player.mediaItemCount)
            }
        }
        publish(player)
    }

    fun release() {
        released = true
        restoreJob?.cancel()
        controller?.removeListener(this)
        MediaController.releaseFuture(connection)
    }
}

private fun Track.toMediaItem(): MediaItem {
    val metadata = MediaMetadata.Builder().setTitle(title).setArtist(artist).setAlbumTitle(album)
        .setAlbumArtist(albumArtist).setArtworkUri(artwork?.let { Uri.fromFile(File(it.path)) }).build()
    return MediaItem.Builder().setMediaId(id).setUri(id).setMediaMetadata(metadata).build()
}
