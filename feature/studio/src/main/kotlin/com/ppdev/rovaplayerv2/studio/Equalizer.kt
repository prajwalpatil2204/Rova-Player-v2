package com.ppdev.rovaplayerv2.studio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ppdev.rovaplayerv2.designsystem.*
import com.ppdev.rovaplayerv2.domain.*

@Composable
fun EqualizerScreen(dsp: DspSettings, change: (DspSettings) -> Unit, back: () -> Unit) {
    val names = presets.keys.toList()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        BackBar(back) {
                TextAction("Reset") {
                    change(dsp.copy(eqEnabled = false, bands = presets.getValue("Flat"), preampEnabled = false, preampDb = 0f))
                }
        }
        Column(Modifier.padding(horizontal = gutter, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            ScreenTitle("Equalizer") {
                Box(Modifier.semantics(mergeDescendants = true) { contentDescription = "Enable equalizer" }) {
                    RovaSwitch(dsp.eqEnabled) { change(dsp.copy(eqEnabled = it)) }
                }
            }
            ChoiceChips(names.toList(), names.indexOf(dsp.preset)) { index ->
                val preset = names.elementAt(index)
                change(dsp.copy(eqEnabled = true, bands = presets.getValue(preset)))
            }
            Curve(dsp)
            Column {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Preamp", Modifier.weight(1f), style = type.labelLarge)
                    Text("${gainLabel(dsp.preampDb)} dB", style = Measured, color = colors.primary)
                    Box(Modifier.semantics(mergeDescendants = true) { contentDescription = "Enable preamp" }) {
                        RovaSwitch(dsp.preampEnabled) { change(dsp.copy(preampEnabled = it)) }
                    }
                }
                AudioSlider(dsp.preampDb, "Preamp", "${gainLabel(dsp.preampDb)} decibels",
                    Modifier.fillMaxWidth().padding(horizontal = 10.dp),
                    onChange = { change(dsp.copy(preampEnabled = true, preampDb = it)) })
                val peak = (if (dsp.eqEnabled) dsp.bands.max() else 0f) + dsp.preamp
                Text(if (peak > 0f) "Peak band ${gainLabel(peak)} dB · Lower the preamp to reduce clipping."
                    else "Peak band ${gainLabel(peak)} dB · including preamp", style = type.bodySmall,
                    color = if (peak > 0f) colors.error else colors.onSurfaceVariant)
            }
            // Preserve 48 dp targets even on compact screens, rather than shrinking all ten faders.
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val width = maxOf(48.dp, maxWidth / bandFrequencies.size, 39.dp * LocalDensity.current.fontScale)
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    bandFrequencies.forEachIndexed { i, hz ->
                        EqBand(hz, dsp.bands[i], Modifier.width(width), dsp.eqEnabled) { db ->
                            val bands = dsp.bands.toMutableList().apply { set(i, db) }
                            change(dsp.copy(eqEnabled = true, bands = bands))
                        }
                    }
                }
            }
            Hint("Swipe across the bands to see all ten. Adjusting a slider turns its processor on.")
        }
    }
}

@Composable
private fun EqBand(hz: Int, db: Float, modifier: Modifier, enabled: Boolean, onChange: (Float) -> Unit) {
    val small = Measured.copy(fontSize = 11.sp)
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(gainLabel(db), style = small, color = if (enabled) colors.onSurface else colors.onSurfaceVariant)
        AudioSlider(db, "$hz hertz", "${gainLabel(db)} decibels", Modifier.fillMaxWidth().height(160.dp),
            vertical = true, onChange = onChange)
        Text(if (hz < 1000) "$hz" else "${hz / 1000}k", style = small, color = colors.onSurfaceVariant)
    }
}

@Composable
private fun Curve(dsp: DspSettings) {
    val accent = if (dsp.eqEnabled) colors.primary else colors.outline
    val line = colors.outlineVariant
    val label = Measured.copy(fontSize = 10.sp)
    Box(Modifier.fillMaxWidth().height(110.dp).clip(shapes.medium).background(colors.surfaceContainerLow)) {
        Canvas(Modifier.matchParentSize().semantics { contentDescription = "${dsp.preset} equalizer curve" }) {
            for (i in 1..3) {
                val y = i * size.height / 4
                drawLine(line, Offset(0f, y), Offset(size.width, y), if (i == 2) 1.5.dp.toPx() else 1.dp.toPx())
            }
            val points = dsp.bands.mapIndexed { i, db ->
                Offset(size.width * (i + .5f) / dsp.bands.size, center.y - db * (center.y - 4.dp.toPx()) / 12f)
            }
            val path = Path().apply {
                moveTo(0f, points.first().y)
                lineTo(points.first().x, points.first().y)
                points.zipWithNext { one, two ->
                    val mid = (one.x + two.x) / 2
                    cubicTo(mid, one.y, mid, two.y, two.x, two.y)
                }
                lineTo(size.width, points.last().y)
            }
            drawPath(path, accent, style = Stroke(width = 2.25.dp.toPx()))
            path.lineTo(size.width, center.y)
            path.lineTo(0f, center.y)
            path.close()
            drawPath(path, accent.copy(alpha = .14f))
        }
        Text("+12", Modifier.align(Alignment.TopStart).padding(horizontal = 10.dp, vertical = 4.dp), style = label, color = colors.outline)
        Text("−12 dB", Modifier.align(Alignment.BottomStart).padding(horizontal = 10.dp, vertical = 4.dp), style = label, color = colors.outline)
    }
}
