package com.ppdev.rovaplayerv2.designsystem

import android.os.Build
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ppdev.rovaplayerv2.domain.Settings
import com.ppdev.rovaplayerv2.domain.ThemeMode

private val graphite = darkColorScheme(
    background = Color(0xFF0B0B0D), surface = Color(0xFF0B0B0D),
    surfaceContainerLow = Color(0xFF141417), surfaceContainer = Color(0xFF1C1C20),
    surfaceContainerHigh = Color(0xFF1C1C20), surfaceContainerHighest = Color(0xFF2A2A30),
    surfaceVariant = Color(0xFF2A2A30), outlineVariant = Color(0x17FFFFFF),
    onSurface = Color(0xFFF5F4F2), onBackground = Color(0xFFF5F4F2),
    onSurfaceVariant = Color(0xFFA9A7AE), outline = Color(0xFF868489),
    primary = Color(0xFFF2A541), onPrimary = Color(0xFF1A1206),
    secondary = Color(0xFFF2A541), tertiary = Color(0xFF5CC8A8), error = Color(0xFFFF9472),
    surfaceTint = Color.Transparent,
)
private val paper = lightColorScheme(
    background = Color(0xFFF6F5F2), surface = Color(0xFFF6F5F2),
    surfaceContainerLow = Color.White, surfaceContainer = Color(0xFFECEAE6),
    surfaceContainerHigh = Color(0xFFECEAE6), surfaceContainerHighest = Color(0xFFDFDCD6),
    surfaceVariant = Color(0xFFDFDCD6), outlineVariant = Color(0x1A141416),
    onSurface = Color(0xFF141416), onBackground = Color(0xFF141416),
    onSurfaceVariant = Color(0xFF55545A), outline = Color(0xFF615F66),
    primary = Color(0xFFA65E00), onPrimary = Color.White,
    secondary = Color(0xFFA65E00), tertiary = Color(0xFF13795B), error = Color(0xFFB23E1C),
    surfaceTint = Color.Transparent,
)

private val inter = FontFamily(
    Font(R.font.inter_400), Font(R.font.inter_500, FontWeight.Medium), Font(R.font.inter_600, FontWeight.SemiBold),
)
private val tight = FontFamily(Font(R.font.inter_tight_600, FontWeight.SemiBold), Font(R.font.inter_tight_700, FontWeight.Bold))
private val mono = FontFamily(Font(R.font.jetbrains_mono_500, FontWeight.Medium))

private fun text(size: Int, line: Int, weight: Int, family: FontFamily = inter, tracking: Float = 0f) =
    TextStyle(fontFamily = family, fontWeight = FontWeight(weight), fontSize = size.sp,
        lineHeight = line.sp, letterSpacing = tracking.sp)

private val rovaTypography = Typography(
    displaySmall = text(34, 40, 700, tight, -.85f),
    headlineSmall = text(26, 32, 600, tight, -.52f),
    titleLarge = text(22, 28, 600, tight, -.33f),
    titleMedium = text(17, 22, 600, inter, -.17f),
    bodyLarge = text(16, 22, 500), bodyMedium = text(14, 20, 400), bodySmall = text(13, 18, 400),
    labelLarge = text(15, 20, 600), labelMedium = text(14, 18, 600), labelSmall = text(12, 16, 500, inter, .12f),
)
val Measured = text(13, 18, 500, mono)
val Overline = text(11, 14, 500, mono, .88f)
val EaseOut = CubicBezierEasing(.23f, 1f, .32f, 1f)
val EaseDrawer = CubicBezierEasing(.32f, .72f, 0f, 1f)

private val rovaShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp), small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp), large = RoundedCornerShape(20.dp), extraLarge = RoundedCornerShape(28.dp),
)

@Immutable
data class Spacing(
    val gutter: Dp = 20.dp,
    val xs: Dp = 4.dp, val sm: Dp = 8.dp, val md: Dp = 12.dp, val lg: Dp = 16.dp, val section: Dp = 32.dp,
)
private val LocalSpacing = staticCompositionLocalOf { Spacing() }
val spacing @Composable @ReadOnlyComposable get() = LocalSpacing.current
val gutter @Composable @ReadOnlyComposable get() = spacing.gutter
val colors @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme
val type @Composable @ReadOnlyComposable get() = MaterialTheme.typography
val shapes @Composable @ReadOnlyComposable get() = MaterialTheme.shapes

@Composable
fun RovaTheme(settings: Settings, width: Dp, content: @Composable () -> Unit) {
    val dark = when (settings.theme) {
        ThemeMode.System -> isSystemInDarkTheme()
        ThemeMode.Dark -> true
        ThemeMode.Light -> false
    }
    val base = if (dark) graphite else paper
    val scheme = if (settings.wallpaperColors && Build.VERSION.SDK_INT >= 31) {
        val dynamic = if (dark) dynamicDarkColorScheme(LocalContext.current) else dynamicLightColorScheme(LocalContext.current)
        base.copy(primary = dynamic.primary, onPrimary = dynamic.onPrimary, secondary = dynamic.primary)
    } else base
    val margin = when {
        width >= 840.dp -> 32.dp
        width >= 600.dp -> 24.dp
        else -> 20.dp
    }
    CompositionLocalProvider(LocalSpacing provides Spacing(gutter = margin)) {
        MaterialTheme(colorScheme = scheme, typography = rovaTypography, shapes = rovaShapes, content = content)
    }
}

/** A flat, contrast-checked tint, never a gradient or a new accent colour. */
fun ColorScheme.artworkSurface(rgb: Int?): Color {
    if (rgb == null) return surface
    val tinted = lerp(surface, Color(rgb), .16f)
    val bg = tinted.luminance() + .05f
    val legible = listOf(onSurface, onSurfaceVariant, primary).all {
        val fg = it.luminance() + .05f
        maxOf(fg, bg) / minOf(fg, bg) >= 4.5f
    }
    return if (legible) tinted else surface
}
