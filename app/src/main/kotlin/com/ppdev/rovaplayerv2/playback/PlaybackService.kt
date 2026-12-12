package com.ppdev.rovaplayerv2.playback

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.ppdev.rovaplayerv2.*
import com.ppdev.rovaplayerv2.domain.DspSettings
import java.nio.ByteBuffer

@UnstableApi
class PlaybackService : MediaSessionService() {
    private lateinit var session: MediaSession
    private lateinit var player: ExoPlayer
    private val prefs by lazy { preferences() }
    private val processor = RovaProcessor()
    private val checkpoints = Handler(Looper.getMainLooper())
    private val checkpoint = object : Runnable {
        override fun run() {
            if (::player.isInitialized) saveQueue(changed = false)
            checkpoints.postDelayed(this, 5_000)
        }
    }
    private val settingsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == SETTINGS_KEY) {
            val settings = prefs.settings()
            processor.settings = settings.dsp
            player.setHandleAudioBecomingNoisy(settings.pauseOnDisconnect)
            player.setAudioAttributes(AudioAttributes.DEFAULT, settings.audioFocus)
        }
    }

    override fun onCreate() {
        super.onCreate()
        val renderers = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean): AudioSink = DefaultAudioSink.Builder(context)
                .setAudioProcessors(arrayOf(processor))
                .build()
        }
        val settings = prefs.settings()
        processor.settings = settings.dsp
        player = ExoPlayer.Builder(this, renderers)
            .setAudioAttributes(AudioAttributes.DEFAULT, settings.audioFocus)
            .setHandleAudioBecomingNoisy(settings.pauseOnDisconnect)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        val openPlayer = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        session = MediaSession.Builder(this, player).setSessionActivity(openPlayer).build()
        prefs.registerOnSharedPreferenceChangeListener(settingsListener)
        checkpoints.postDelayed(checkpoint, 5_000)
        player.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                val changed = events.contains(Player.EVENT_TIMELINE_CHANGED)
                if (changed || events.containsAny(Player.EVENT_POSITION_DISCONTINUITY,
                        Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION)) {
                    saveQueue(changed)
                }
                if (player.isPlaying && events.containsAny(Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION)) {
                    val id = player.currentMediaItem?.mediaId ?: return
                    prefs.saveHistory((listOf(id) + prefs.history()).distinct())
                }
            }
        })
    }

    private fun saveQueue(changed: Boolean) {
        val count = player.mediaItemCount
        if (count == 0) {
            prefs.clearSavedQueue()
            return
        }
        val index = player.currentMediaItemIndex
        if (index !in 0 until count) return
        val position = player.currentPosition.coerceAtLeast(0)
        if (changed) {
            val ids = List(count) { player.getMediaItemAt(it).mediaId }
            prefs.saveQueue(ids, index, position)
        } else {
            prefs.checkpointQueue(index, position)
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession = session

    override fun onDestroy() {
        checkpoints.removeCallbacks(checkpoint)
        prefs.unregisterOnSharedPreferenceChangeListener(settingsListener)
        saveQueue(changed = false)
        session.release()
        player.release()
        super.onDestroy()
    }
}

@UnstableApi
private class RovaProcessor : BaseAudioProcessor() {
    @Volatile var settings = DspSettings()
    private var engineHandle = 0L
    private var appliedSettings: DspSettings? = null

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        releaseEngine()
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT
            || inputAudioFormat.sampleRate <= 0
            || inputAudioFormat.channelCount !in 1..8) {
            return AudioFormat.NOT_SET
        }
        engineHandle = RustAudioEngine.create(inputAudioFormat.sampleRate, inputAudioFormat.channelCount)
        return inputAudioFormat
    }

    override fun onFlush() {
        RustAudioEngine.reset(engineHandle)
        appliedSettings = null
    }

    override fun onReset() {
        releaseEngine()
    }

    private fun releaseEngine() {
        RustAudioEngine.release(engineHandle)
        engineHandle = 0L
        appliedSettings = null
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val output = replaceOutputBuffer(inputBuffer.remaining())
        val config = settings
        val bytes = inputBuffer.remaining()
        if (engineHandle == 0L || (!config.eqEnabled && !config.preampEnabled)) {
            output.put(inputBuffer)
        } else {
            if (appliedSettings != config) {
                val configured = RustAudioEngine.configure(
                    engineHandle, config.eqEnabled, config.preampEnabled, config.preampDb,
                    config.bands.toFloatArray(),
                )
                if (configured) appliedSettings = config
            }
            val inputOffset = inputBuffer.position()
            val outputOffset = output.position()
            val written = if (appliedSettings == config) RustAudioEngine.process(
                engineHandle, inputBuffer, inputOffset, output, outputOffset, bytes,
            ) else -1
            if (written == bytes) {
                // JNI reads direct buffers without mutating their Java-side positions.
                inputBuffer.position(inputBuffer.limit())
                output.position(outputOffset + written)
            } else {
                // A missing native library or invalid buffer configuration should not interrupt playback.
                output.clear()
                output.put(inputBuffer)
            }
        }
        output.flip()
    }
}
