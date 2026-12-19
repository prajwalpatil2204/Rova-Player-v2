package com.ppdev.rovaplayerv2.player

import android.os.SystemClock
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ppdev.rovaplayerv2.designsystem.*
import com.ppdev.rovaplayerv2.domain.*
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.abs
import kotlin.math.roundToLong

@Composable
fun MiniPlayer(
    state: Playback, positionMs: StateFlow<Long>, dispatch: (PlayerAction) -> Unit,
    expand: () -> Unit, sharedArt: Modifier = Modifier,
) {
    val track = state.track ?: return
    val shape = RoundedCornerShape(16.dp)
    Box(Modifier.fillMaxWidth().padding(8.dp).playerSwipes(true, expand, dispatch)
        .shadow(8.dp, shape).clip(shape).background(colors.surfaceContainer)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 8.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).heightIn(min = 60.dp).rovaClick("Open Now Playing", onClick = expand).padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Artwork(track, Modifier.size(44.dp).then(sharedArt), shapes.small)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(track.title, style = type.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(track.artist, style = type.bodySmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            PlayPause(state.playing, { dispatch(PlayerAction.Toggle) })
            IconAction(RovaIcons.Next, "Next song", enabled = state.canSkip) { dispatch(PlayerAction.Next) }
        }
        val position by positionMs.collectAsStateWithLifecycle()
        ProgressLine(position, state.durationMs, Modifier.align(Alignment.BottomCenter).padding(horizontal = 14.dp).height(2.dp))
    }
}

@Composable
internal fun Modifier.playerSwipes(mini: Boolean, openOrClose: () -> Unit, dispatch: (PlayerAction) -> Unit): Modifier {
    var drag by remember { mutableStateOf(Offset.Zero) }
    val x by animateFloatAsState(drag.x, spring(1f, 600f), label = "Return x")
    val y by animateFloatAsState(drag.y, spring(1f, 600f), label = "Return y")
    val open by rememberUpdatedState(openOrClose)
    val command by rememberUpdatedState(dispatch)
    return graphicsLayer {
        translationX = if (drag == Offset.Zero) x else drag.x
        translationY = if (drag == Offset.Zero) y else drag.y
    }.pointerInput(mini) {
        var start = 0L
        detectDragGestures(onDragStart = { start = SystemClock.uptimeMillis() }, onDragCancel = { drag = Offset.Zero },
            onDragEnd = {
                val distance = maxOf(abs(drag.x), abs(drag.y))
                val elapsed = (SystemClock.uptimeMillis() - start).coerceAtLeast(1)
                if (distance > 48.dp.toPx() || (distance > 8.dp.toPx() && distance / elapsed > .11f)) {
                    when {
                        abs(drag.x) > abs(drag.y) -> command(if (drag.x < 0) PlayerAction.Next else PlayerAction.Previous)
                        (mini && drag.y < 0) || (!mini && drag.y > 0) -> open()
                    }
                }
                drag = Offset.Zero
            }, onDrag = { event, delta ->
                event.consume()
                drag += if (abs(drag.x + delta.x) > abs(drag.y + delta.y)) Offset(delta.x, 0f) else Offset(0f, delta.y)
            })
    }
}

@Composable
internal fun PlaybackScrubber(
    state: Playback, positionMs: StateFlow<Long>, dispatch: (PlayerAction) -> Unit,
    onInfo: (() -> Unit)? = null,
) {
    val duration = state.durationMs
    val position by positionMs.collectAsStateWithLifecycle()
    var drag by remember(state.track?.id) { mutableStateOf<Float?>(null) }
    val fraction = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
    val progress by animateFloatAsState(fraction, tween(if (state.playing) 220 else 0), label = "Time")
    val time = drag?.let { (it * duration).roundToLong() } ?: position
    val style = Measured.copy(fontSize = 12.sp)
    Column(Modifier.fillMaxWidth()) {
        if (duration > 0) {
            AudioSlider(drag ?: progress, "Seek", "${clock(time)} of ${clock(duration)}", Modifier.fillMaxWidth(),
                range = 0f..1f, step = 5000f / duration, bipolar = false, onChange = { drag = it },
                onCommit = { dispatch(PlayerAction.Seek((it * duration).roundToLong())); drag = null },
                onCancel = { drag = null })
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween) {
            Text(clock(time), style = style, color = colors.onSurfaceVariant)
            if (onInfo != null) Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                QualityBadge(state.track?.stream?.quality, onInfo)
            }
            val end = when {
                duration <= 0 -> "–:––"
                onInfo == null -> clock(duration)
                else -> "−${clock(duration - time)}"
            }
            Text(end, style = style, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun QualityBadge(tier: Quality?, onInfo: () -> Unit) {
    if (tier != Quality.HiRes && tier != Quality.Lossless) return
    val hiRes = tier == Quality.HiRes
    Box(Modifier.heightIn(min = 48.dp).rovaClick("Open track information", onClick = onInfo),
        contentAlignment = Alignment.Center) {
        Row(Modifier.background(colors.onSurface.copy(alpha = .08f), CircleShape).padding(horizontal = 10.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Glyph(if (hiRes) RovaIcons.HiRes else RovaIcons.Lossless, 14.dp)
            Text(if (hiRes) "Hi-Res Lossless" else "Lossless", style = type.labelSmall, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
internal fun TransportControls(
    state: Playback, dispatch: (PlayerAction) -> Unit, surface: Color,
    onCloseLyrics: (() -> Unit)? = null, onQueue: (() -> Unit)? = null,
) {
    val lyrics = onCloseLyrics != null
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        if (onCloseLyrics != null) {
            IconAction(RovaIcons.Lyrics, "Hide lyrics", Modifier.background(colors.onSurface, CircleShape),
                tint = surface, onClick = onCloseLyrics)
        } else ControlMode(RovaIcons.Shuffle, "Shuffle", state.shuffle) { dispatch(PlayerAction.Shuffle) }
        IconAction(RovaIcons.Previous, "Previous song", size = 34.dp) { dispatch(PlayerAction.Previous) }
        PlayPause(state.playing, { dispatch(PlayerAction.Toggle) }, Modifier.shadow(10.dp, CircleShape),
            if (lyrics) 64.dp else 80.dp, if (lyrics) 30.dp else 36.dp, colors.onSurface, surface)
        IconAction(RovaIcons.Next, "Next song", size = 34.dp, enabled = state.canSkip) { dispatch(PlayerAction.Next) }
        if (onQueue != null) IconAction(RovaIcons.Queue, "Open queue", onClick = onQueue)
        else ControlMode(if (state.repeat == Repeat.One) RovaIcons.RepeatOne else RovaIcons.Repeat,
            state.repeat.label, state.repeat != Repeat.Off) { dispatch(PlayerAction.CycleRepeat) }
    }
}

@Composable
private fun ControlMode(icon: Int, label: String, active: Boolean, onClick: () -> Unit) {
    Box(contentAlignment = Alignment.BottomCenter) {
        IconAction(icon, label, Modifier.semantics { stateDescription = if (active) "On" else "Off" },
            size = 22.dp, tint = if (active) colors.primary else colors.onSurfaceVariant, onClick = onClick)
        if (active) Box(Modifier.padding(bottom = 2.dp).size(4.dp).background(colors.primary, CircleShape))
    }
}
