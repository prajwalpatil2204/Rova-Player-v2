package com.ppdev.rovaplayerv2.playback

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.ffmpeg.FfmpegAudioRenderer
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.ppdev.rovaplayerv2.*
import com.ppdev.rovaplayerv2.domain.AudioDecoder
import com.ppdev.rovaplayerv2.domain.DspSettings
import com.ppdev.rovaplayerv2.domain.PcmOutputFormat
import com.ppdev.rovaplayerv2.domain.Settings
import java.util.ArrayList
import java.nio.ByteBuffer

private fun parametersForSettings(settings: Settings) = PlaybackParameters(
    settings.playbackSpeed,
    Math.pow(2.0, settings.pitchSemitones / 12.0).toFloat(),
)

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
    private var activeSettings: Settings? = null
    private val settingsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == SETTINGS_KEY) {
            val settings = prefs.settings()
            val previous = activeSettings
            activeSettings = settings
            processor.settings = settings.dsp
            if (previous != null && (
                    previous.audioDecoder != settings.audioDecoder
                        || previous.pcmOutputFormat != settings.pcmOutputFormat
                    )) {
                replacePlayer(settings)
            } else {
                player.setHandleAudioBecomingNoisy(settings.pauseOnDisconnect)
                player.setAudioAttributes(AudioAttributes.DEFAULT, settings.audioFocus)
                player.volume = settings.appVolume
                player.playbackParameters = parametersForSettings(settings)
            }
        }
    }
    private val playbackListener = object : Player.Listener {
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
    }

    override fun onCreate() {
        super.onCreate()
        val settings = prefs.settings()
        activeSettings = settings
        processor.settings = settings.dsp
        player = createPlayer(settings)
        val openPlayer = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        session = MediaSession.Builder(this, player).setSessionActivity(openPlayer).build()
        player.addListener(playbackListener)
        prefs.registerOnSharedPreferenceChangeListener(settingsListener)
        checkpoints.postDelayed(checkpoint, 5_000)
    }

    private fun createPlayer(settings: Settings): ExoPlayer {
        val renderers = object : DefaultRenderersFactory(this) {
            init {
                setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
            }

            override fun buildAudioRenderers(
                context: Context,
                extensionRendererMode: Int,
                mediaCodecSelector: MediaCodecSelector,
                enableDecoderFallback: Boolean,
                audioSink: AudioSink,
                eventHandler: Handler,
                eventListener: AudioRendererEventListener,
                out: ArrayList<Renderer>,
            ) {
                super.buildAudioRenderers(
                    context, extensionRendererMode, mediaCodecSelector, enableDecoderFallback,
                    audioSink, eventHandler, eventListener, out,
                )
                val selectedRenderer = when (settings.audioDecoder) {
                    AudioDecoder.Android -> MediaCodecAudioRenderer::class.java
                    AudioDecoder.FFmpeg -> FfmpegAudioRenderer::class.java
                }
                val available = out.any {
                    it.getTrackType() == C.TRACK_TYPE_AUDIO && selectedRenderer.isInstance(it)
                }
                out.removeAll { renderer ->
                    renderer.getTrackType() == C.TRACK_TYPE_AUDIO && !selectedRenderer.isInstance(renderer)
                }
                if (!available) Log.e("RovaPlayer", "Selected audio decoder renderer is unavailable: ${settings.audioDecoder}")
            }

            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink = DefaultAudioSink.Builder(context)
                // Float32 is opt-in; Default preserves Media3's normal PCM16 output behavior.
                .setEnableFloatOutput(settings.pcmOutputFormat == PcmOutputFormat.Float32)
                .setAudioProcessors(arrayOf(processor))
                .build()
        }
        return ExoPlayer.Builder(this, renderers)
            .setAudioAttributes(AudioAttributes.DEFAULT, settings.audioFocus)
            .setHandleAudioBecomingNoisy(settings.pauseOnDisconnect)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
            .apply {
                volume = settings.appVolume
                playbackParameters = parametersForSettings(settings)
            }
    }

    private fun replacePlayer(settings: Settings) {
        val old = player
        val mediaItems = List(old.mediaItemCount) { old.getMediaItemAt(it) }
        val index = old.currentMediaItemIndex
        val position = old.currentPosition.coerceAtLeast(0)
        val shouldPrepare = old.playbackState != Player.STATE_IDLE
        val shouldResume = old.playWhenReady && old.playbackState != Player.STATE_ENDED
        val shuffle = old.shuffleModeEnabled
        val repeat = old.repeatMode
        val parameters = parametersForSettings(settings)
        val volume = settings.appVolume
        saveQueue(changed = false)

        old.removeListener(playbackListener)
        old.pause()
        val replacement = createPlayer(settings)
        replacement.shuffleModeEnabled = shuffle
        replacement.repeatMode = repeat
        replacement.playbackParameters = parameters
        replacement.volume = volume
        if (mediaItems.isNotEmpty()) {
            replacement.setMediaItems(mediaItems, index.coerceIn(mediaItems.indices), position)
        }
        replacement.addListener(playbackListener)
        player = replacement
        session.setPlayer(replacement)
        old.release()

        if (mediaItems.isNotEmpty() && shouldPrepare) {
            replacement.prepare()
            if (shouldResume) replacement.play()
        }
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
    private var inputEncoding = 0
    private var appliedSettings: DspSettings? = null

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        releaseEngine()
        if ((inputAudioFormat.encoding != C.ENCODING_PCM_16BIT
                && inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT)
            || inputAudioFormat.sampleRate <= 0
            || inputAudioFormat.channelCount !in 1..8) {
            return AudioFormat.NOT_SET
        }
        inputEncoding = inputAudioFormat.encoding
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
        inputEncoding = 0
        appliedSettings = null
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val output = replaceOutputBuffer(inputBuffer.remaining())
        val config = settings
        val bytes = inputBuffer.remaining()
        if (engineHandle == 0L || (!config.eqEnabled && !config.preampEnabled
                && !config.centerReductionEnabled && !config.compressorEnabled)) {
            output.put(inputBuffer)
        } else {
            if (appliedSettings != config) {
                val configured = RustAudioEngine.configure(
                    engineHandle, config.eqEnabled, config.preampEnabled, config.preampDb,
                    config.bands.toFloatArray(),
                    if (config.centerReductionEnabled) config.centerReduction else 0f,
                    config.compressorEnabled,
                )
                if (configured) appliedSettings = config
            }
            val inputOffset = inputBuffer.position()
            val outputOffset = output.position()
            val written = if (appliedSettings == config) {
                when (inputEncoding) {
                    C.ENCODING_PCM_16BIT -> RustAudioEngine.process(
                        engineHandle, inputBuffer, inputOffset, output, outputOffset, bytes,
                    )
                    C.ENCODING_PCM_FLOAT -> RustAudioEngine.processFloat32(
                        engineHandle, inputBuffer, inputOffset, output, outputOffset, bytes,
                    )
                    else -> -1
                }
            } else {
                -1
            }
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
