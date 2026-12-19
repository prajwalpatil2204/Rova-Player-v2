package com.ppdev.rovaplayerv2.designsystem

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** Drag values stay local to the caller. Only a tap, commit, keyboard or accessibility action calls onCommit. */
@Composable
fun AudioSlider(
    value: Float,
    label: String,
    description: String,
    modifier: Modifier,
    range: ClosedFloatingPointRange<Float> = -12f..12f,
    step: Float = .5f,
    vertical: Boolean = false,
    bipolar: Boolean = true,
    onChange: (Float) -> Unit,
    onCommit: (Float) -> Unit = {},
    onCancel: () -> Unit = {},
) {
    val latestValue by rememberUpdatedState(value)
    val change by rememberUpdatedState(onChange)
    val commit by rememberUpdatedState(onCommit)
    val cancel by rememberUpdatedState(onCancel)
    val haptics = LocalHapticFeedback.current
    val span = range.endInclusive - range.start
    var dragging by remember { mutableStateOf(false) }
    val thumb by animateDpAsState(if (bipolar || dragging) 10.dp else 6.dp, tween(160, easing = EaseOut), label = "Thumb")
    val fill = colors.primary
    val track = if (bipolar) colors.surfaceContainerHighest else colors.onSurface.copy(alpha = .18f)
    val knob = if (bipolar) colors.onSurface else fill
    fun update(raw: Float, done: Boolean) {
        val bounded = raw.coerceIn(range)
        val newValue = if (bipolar) (bounded / step).roundToInt() * step else bounded
        if (bipolar && newValue == 0f && latestValue != 0f) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        change(newValue)
        if (done) commit(newValue)
    }
    fun read(point: Offset, size: IntSize): Float {
        val fraction = if (vertical) 1f - point.y / size.height else point.x / size.width
        return range.start + span * fraction
    }
    var last by remember { mutableFloatStateOf(value) }
    Canvas(modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).semantics {
        contentDescription = label
        stateDescription = description
        progressBarRangeInfo = ProgressBarRangeInfo(value.coerceIn(range), range,
            if (bipolar) (span / step).roundToInt() - 1 else 0)
        setProgress { update(it, true); true }
    }.onKeyEvent {
        val direction = when (it.key) {
            Key.DirectionRight, Key.DirectionUp, Key.VolumeUp -> 1
            Key.DirectionLeft, Key.DirectionDown, Key.VolumeDown -> -1
            else -> return@onKeyEvent false
        }
        if (it.type == KeyEventType.KeyDown) update(value + step * direction, true)
        true
    }.focusable().pointerInput(range, vertical) {
        detectTapGestures { update(read(it, size), true) }
    }.pointerInput(range, vertical) {
        detectDragGestures(
            onDragStart = { dragging = true; last = read(it, size); update(last, false) },
            onDrag = { event, _ -> event.consume(); last = read(event.position, size); update(last, false) },
            onDragEnd = { dragging = false; update(last, true) },
            onDragCancel = { dragging = false; cancel() },
        )
    }) {
        fun point(t: Float) = if (vertical) Offset(center.x, size.height * (1f - t)) else Offset(size.width * t, center.y)
        val end = point(((value - range.start) / span).coerceIn(0f, 1f))
        val width = 4.dp.toPx()
        drawLine(track, point(0f), point(1f), width, StrokeCap.Round)
        drawLine(fill, point(if (bipolar) .5f else 0f), end, width, StrokeCap.Round)
        drawCircle(knob, thumb.toPx(), end)
    }
}
