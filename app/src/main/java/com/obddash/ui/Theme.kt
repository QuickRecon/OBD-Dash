package com.obddash.ui

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.obddash.R

/** One full set of app colours. The car screen has its own (see CarDashRenderer). */
class DashPalette(
    val dark: Boolean,
    val bg: Color,
    val surface: Color,
    val surfaceHigh: Color,
    val border: Color,
    val track: Color,
    val accent: Color,
    val accent2: Color,
    val red: Color,
    val amber: Color,
    val green: Color,
    val text: Color,
    val muted: Color,
)

val DarkPalette = DashPalette(
    dark = true,
    bg = Color(0xFF07090D),
    surface = Color(0xFF10141B),
    surfaceHigh = Color(0xFF171C26),
    border = Color(0x12FFFFFF),
    track = Color(0xFF1E2530),
    accent = Color(0xFF22D3EE),
    accent2 = Color(0xFF8B5CF6),
    red = Color(0xFFFB4D6D),
    amber = Color(0xFFFBBF24),
    green = Color(0xFF34D399),
    text = Color(0xFFF1F5F9),
    muted = Color(0xFF8A94A6),
)

/** Same hues as dark, deepened so text and thin lines stay readable on white. */
val LightPalette = DashPalette(
    dark = false,
    bg = Color(0xFFF2F5F9),
    surface = Color(0xFFF8FAFC),
    surfaceHigh = Color(0xFFFFFFFF),
    border = Color(0x1A0F172A),
    track = Color(0xFFE2E8F0),
    accent = Color(0xFF0891B2),
    accent2 = Color(0xFF7C3AED),
    red = Color(0xFFE11D48),
    amber = Color(0xFFD97706),
    green = Color(0xFF059669),
    text = Color(0xFF0F172A),
    muted = Color(0xFF64748B),
)

/**
 * App colours for the current theme. Backed by snapshot state, so anything that reads a colour
 * (composition or drawing) updates by itself when the theme changes.
 */
object DashColors {
    var palette by mutableStateOf(DarkPalette)

    val isDark: Boolean get() = palette.dark
    val Bg: Color get() = palette.bg
    val Surface: Color get() = palette.surface
    val SurfaceHigh: Color get() = palette.surfaceHigh
    val Border: Color get() = palette.border
    val Track: Color get() = palette.track
    val Accent: Color get() = palette.accent
    val Accent2: Color get() = palette.accent2
    val Red: Color get() = palette.red
    val Amber: Color get() = palette.amber
    val Green: Color get() = palette.green
    val Text: Color get() = palette.text
    val Muted: Color get() = palette.muted
}

object DashBrushes {
    /** Signature cyan → violet gradient used for gauge arcs, buttons and highlights. */
    val Accent: Brush get() = Brush.linearGradient(listOf(DashColors.Accent, DashColors.Accent2))

    /** Cards: a slightly lifted top edge fading into the base surface. */
    val Card: Brush get() = Brush.verticalGradient(listOf(DashColors.SurfaceHigh, DashColors.Surface))
}

@OptIn(ExperimentalTextApi::class)
private fun inter(weight: Int) = Font(
    R.font.inter, FontWeight(weight),
    variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
)

@OptIn(ExperimentalTextApi::class)
private fun grotesk(weight: Int) = Font(
    R.font.space_grotesk, FontWeight(weight),
    variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
)

object DashFonts {
    /** Body / UI text. */
    val Inter = FontFamily(inter(400), inter(500), inter(600), inter(700))

    /** Numbers and headings — the "instrument" face. */
    val Display = FontFamily(grotesk(400), grotesk(500), grotesk(600), grotesk(700))
}

private val typography = Typography().let { t ->
    fun TextStyle.inter() = copy(fontFamily = DashFonts.Inter)
    Typography(
        displayLarge = t.displayLarge.copy(fontFamily = DashFonts.Display),
        displayMedium = t.displayMedium.copy(fontFamily = DashFonts.Display),
        displaySmall = t.displaySmall.copy(fontFamily = DashFonts.Display),
        headlineLarge = t.headlineLarge.copy(fontFamily = DashFonts.Display),
        headlineMedium = t.headlineMedium.copy(fontFamily = DashFonts.Display),
        headlineSmall = t.headlineSmall.copy(fontFamily = DashFonts.Display),
        titleLarge = t.titleLarge.copy(fontFamily = DashFonts.Display, fontWeight = FontWeight.Bold, fontSize = 24.sp),
        titleMedium = t.titleMedium.copy(fontFamily = DashFonts.Display, fontWeight = FontWeight.SemiBold, fontSize = 18.sp),
        titleSmall = t.titleSmall.inter(),
        bodyLarge = t.bodyLarge.inter(),
        bodyMedium = t.bodyMedium.inter(),
        bodySmall = t.bodySmall.inter(),
        labelLarge = t.labelLarge.copy(fontFamily = DashFonts.Inter, fontWeight = FontWeight.SemiBold),
        labelMedium = t.labelMedium.copy(fontFamily = DashFonts.Inter, fontWeight = FontWeight.Medium),
        labelSmall = t.labelSmall.copy(fontFamily = DashFonts.Inter, fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp),
    )
}

/** Wraps the phone UI. [dark] picks the palette; the caller resolves "follow system". */
@Composable
fun ObdTheme(dark: Boolean, content: @Composable () -> Unit) {
    val palette = if (dark) DarkPalette else LightPalette
    // Set during composition so the first frame already uses the right colours.
    if (DashColors.palette !== palette) DashColors.palette = palette
    val base = if (dark) darkColorScheme() else lightColorScheme()
    MaterialTheme(
        colorScheme = base.copy(
            primary = DashColors.Accent,
            onPrimary = if (dark) DashColors.Bg else Color.White,
            secondary = DashColors.Accent2,
            background = DashColors.Bg,
            onBackground = DashColors.Text,
            surface = DashColors.Surface,
            onSurface = DashColors.Text,
            surfaceVariant = DashColors.SurfaceHigh,
            onSurfaceVariant = DashColors.Muted,
            outline = DashColors.Border,
            error = DashColors.Red,
            // Dialogs (e.g. "Delete this trip?") use these.
            surfaceContainerHigh = DashColors.SurfaceHigh,
            surfaceContainerHighest = DashColors.SurfaceHigh,
        ),
        typography = typography,
    ) {
        // Default text/icon colour for anything not inside a Surface (our glass cards and the
        // transparent Scaffold don't set one, which would otherwise fall back to black).
        CompositionLocalProvider(LocalContentColor provides DashColors.Text, content = content)
    }
}
