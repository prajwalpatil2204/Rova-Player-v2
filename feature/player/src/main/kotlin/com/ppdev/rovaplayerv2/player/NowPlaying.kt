package com.ppdev.rovaplayerv2.player

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ppdev.rovaplayerv2.designsystem.*
import com.ppdev.rovaplayerv2.domain.*
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class PlayerLinks(
    val close: () -> Unit,
    val album: () -> Unit,
    val artist: () -> Unit,
    val more: () -> Unit,
    val like: () -> Unit,
    val info: () -> Unit,
    val output: () -> Unit,
    val lyrics: () -> Unit,
    val studio: () -> Unit,
    val queue: () -> Unit,
)

@Composable
fun NowPlayingScreen(
    state: Playback, positionMs: StateFlow<Long>, liked: Boolean, tint: Boolean, output: String?,
    dispatch: (PlayerAction) -> Unit, links: PlayerLinks, expanded: Boolean, sharedArt: Modifier = Modifier,
) {
    val track = state.track ?: return
    val surface = colors.artworkSurface(if (tint) track.artwork?.dominantColor else null)
    Row(Modifier.fillMaxSize().background(surface)) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
            val compact = maxHeight < 760.dp
            val coverSize = minOf(420.dp, maxWidth - 64.dp,
                (maxHeight - if (compact) 368.dp else 446.dp).coerceAtLeast(172.dp))
            val scale by animateFloatAsState(if (state.playing) 1f else .92f,
                tween(400, easing = EaseDrawer), label = "Record at rest")
            Column(Modifier.widthIn(max = 560.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                .heightIn(min = maxHeight).padding(top = 8.dp, bottom = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconAction(RovaIcons.Collapse, "Collapse player", size = 26.dp, onClick = links.close)
                    Column(Modifier.weight(1f).heightIn(min = 48.dp).rovaClick(onClick = links.album),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        SectionLabel("Album", tint = colors.onSurfaceVariant)
                        Text(track.album, style = type.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconAction(RovaIcons.More, "Track options", onClick = links.more)
                }
                Spacer(Modifier.height(if (compact) 12.dp else 28.dp))
                Artwork(track, Modifier.size(coverSize).playerSwipes(false, links.close, dispatch)
                    .graphicsLayer { scaleX = scale; scaleY = scale }.then(sharedArt).shadow(26.dp, shapes.large),
                    shapes.large, large = true, description = "Cover of ${track.album}")
                Row(Modifier.fillMaxWidth().padding(start = 32.dp, end = 20.dp, top = if (compact) 16.dp else 32.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).rovaClick("Open artist", onClick = links.artist), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(track.title, style = type.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(track.artist, style = type.bodyLarge.copy(fontSize = 18.sp, lineHeight = 24.sp),
                            color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    LikeButton(liked, links.like)
                }
                Box(Modifier.padding(horizontal = 32.dp).padding(top = if (compact) 4.dp else 12.dp)) {
                    PlaybackScrubber(state, positionMs, dispatch, links.info)
                }
                Box(Modifier.padding(horizontal = 20.dp, vertical = if (compact) 6.dp else 14.dp)) {
                    TransportControls(state, dispatch, surface)
                }
                track.stream.tag?.let { tag ->
                    Box(Modifier.padding(horizontal = 20.dp).heightIn(min = 48.dp).rovaClick(onClick = links.info),
                        contentAlignment = Alignment.Center) {
                        Row(Modifier.background(colors.onSurface.copy(alpha = .08f), CircleShape)
                            .padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(tag, Modifier.weight(1f, fill = false), style = Measured.copy(fontSize = 11.sp))
                            Text("·  System mixer", style = type.labelSmall, color = colors.onSurfaceVariant)
                            Glyph(RovaIcons.Chevron, 14.dp, colors.onSurfaceVariant)
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        Row(Modifier.background(colors.onSurface.copy(alpha = .08f), CircleShape).heightIn(min = 48.dp)
                            .rovaClick("Output and devices", onClick = links.output).padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Glyph(RovaIcons.Output, 20.dp, colors.primary)
                            Text(output ?: "Audio output", style = type.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    IconAction(RovaIcons.Lyrics, "Lyrics", onClick = links.lyrics)
                    IconAction(RovaIcons.Equalizer, "Audio Studio", onClick = links.studio)
                    if (!expanded) IconAction(RovaIcons.Queue, "Up next", onClick = links.queue)
                }
            }
        }
        if (expanded) {
            Box(Modifier.weight(.93f).fillMaxHeight().padding(top = 32.dp, end = 32.dp, bottom = 32.dp)
                .background(colors.surfaceContainerLow, shapes.extraLarge).padding(vertical = 16.dp)) {
                QueuePane(state, dispatch)
            }
        }
    }
}

@Composable
private fun LikeButton(liked: Boolean, toggle: () -> Unit) {
    val scale = remember { Animatable(1f) }
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    IconAction(if (liked) RovaIcons.Liked else RovaIcons.Heart, if (liked) "Remove from liked songs" else "Like song",
        Modifier.graphicsLayer { scaleX = scale.value; scaleY = scale.value }, 26.dp,
        tint = if (liked) colors.primary else colors.onSurface) {
        if (!liked) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            scope.launch {
                scale.animateTo(1.18f, tween(128, easing = EaseOut))
                scale.animateTo(1f, tween(192, easing = EaseOut))
            }
        }
        toggle()
    }
}
