package com.mengark.yaw.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.mengark.yaw.i18n.LocalYawStrings
import com.mengark.yaw.i18n.YawStrings
import com.mengark.yaw.i18n.yawStrings

data class YawPalette(
    val bg: Color,
    val panel: Color,
    val text: Color,
    val muted: Color,
    val faint: Color,
    val accent: Color,
    val onAccent: Color,
    val warn: Color,
    val intercept: Color,
    val rail: Color,
    val track: Color,
    val bar: Color,
    val barQuiet: Color,
    val slices: List<Color>,
    val badge: Color,
    val switchUncheckedThumb: Color,
    val switchUncheckedTrack: Color,
    val sliderInactive: Color,
    val statusOk: Color,
    val statusBad: Color,
)

val DarkPalette = YawPalette(
    bg = Color(0xFF070707),
    panel = Color(0xFF121212),
    text = Color(0xFFEDEDED),
    muted = Color(0xFF8A8A8A),
    faint = Color(0xFF3A3A3A),
    accent = Color(0xFFE8E8E8),
    onAccent = Color(0xFF0A0A0A),
    warn = Color(0xFFC08A3E),
    intercept = Color(0xFFB06030),
    rail = Color(0xFF262626),
    track = Color(0xFF1E1E1E),
    bar = Color(0xFF3C3C3C),
    barQuiet = Color(0xFF232323),
    slices = listOf(
        Color(0xFFE8E8E8),
        Color(0xFFA9A9A9),
        Color(0xFF6A6A6A),
        Color(0xFF3A3A3A),
    ),
    badge = Color(0xFF1B1B1B),
    switchUncheckedThumb = Color(0xFF8A8A8A),
    switchUncheckedTrack = Color(0xFF1E1E1E),
    sliderInactive = Color(0xFF2A2A2A),
    statusOk = Color(0xFF5FAE6A),
    statusBad = Color(0xFFB06030),
)

val LightPalette = YawPalette(
    bg = Color(0xFFFAFAFA),
    panel = Color(0xFFEFEFEF),
    text = Color(0xFF121212),
    muted = Color(0xFF737373),
    faint = Color(0xFFB0B0B0),
    accent = Color(0xFF141414),
    onAccent = Color(0xFFFAFAFA),
    warn = Color(0xFFA86F22),
    intercept = Color(0xFF9E4F26),
    rail = Color(0xFFDEDEDE),
    track = Color(0xFFE6E6E6),
    bar = Color(0xFFC2C2C2),
    barQuiet = Color(0xFFEBEBEB),
    slices = listOf(
        Color(0xFF141414),
        Color(0xFF4D4D4D),
        Color(0xFF808080),
        Color(0xFFB3B3B3),
    ),
    badge = Color(0xFFE8E8E8),
    switchUncheckedThumb = Color(0xFFA3A3A3),
    switchUncheckedTrack = Color(0xFFE4E4E4),
    sliderInactive = Color(0xFFD6D6D6),
    statusOk = Color(0xFF3E8E4E),
    statusBad = Color(0xFFA85A2C),
)

val LocalYawPalette = staticCompositionLocalOf { DarkPalette }

@Composable
fun yawPalette(): YawPalette = LocalYawPalette.current

@Composable
fun YawTheme(
    dark: Boolean,
    strings: YawStrings = yawStrings(com.mengark.yaw.data.systemAppLanguage()),
    content: @Composable () -> Unit,
) {
    val palette = if (dark) DarkPalette else LightPalette
    val colorScheme = remember(dark) {
        if (dark) {
            darkColorScheme(
                background = DarkPalette.bg,
                surface = DarkPalette.panel,
                primary = DarkPalette.accent,
                onPrimary = DarkPalette.onAccent,
                onBackground = DarkPalette.text,
                onSurface = DarkPalette.text,
            )
        } else {
            lightColorScheme(
                background = LightPalette.bg,
                surface = LightPalette.panel,
                primary = LightPalette.accent,
                onPrimary = LightPalette.onAccent,
                onBackground = LightPalette.text,
                onSurface = LightPalette.text,
            )
        }
    }
    CompositionLocalProvider(LocalYawPalette provides palette, LocalYawStrings provides strings) {
        MaterialTheme(colorScheme = colorScheme, content = content)
    }
}
