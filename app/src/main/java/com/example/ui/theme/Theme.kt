package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Immutable
data class MonoGlassPalette(
    val isOledDark: Boolean,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val coverFrameBg: Color,
    val coverFrameBorder: Color,
    val glassBorderBase: Color,
    val glassBorderElevated: Color,
    val glassInnerTopHighlight: Color,
    val glassInnerSideHighlight: Color,
    val glassTintBase: Color,
    val glassTintElevated: Color,
    val glassTintMenu: Color,
    val glassPillTint: Color,
    val divider: Color,
    val scrubberTrack: Color,
    val scrubberFill: Color,
    val scrubberRing: Color,
    val scrim: Color,
)

private val LightGlassPalette = MonoGlassPalette(
    isOledDark = false,
    textPrimary = ObsidianBlack,
    textSecondary = Neutral600,
    textMuted = Neutral500,
    coverFrameBg = StudioCoverFrameLight,
    coverFrameBorder = Color.Black.copy(alpha = 0.10f),
    glassBorderBase = Color.White.copy(alpha = 0.86f),
    glassBorderElevated = Color.White.copy(alpha = 0.94f),
    glassInnerTopHighlight = Color.White.copy(alpha = 0.98f),
    glassInnerSideHighlight = Color.White.copy(alpha = 0.56f),
    glassTintBase = Color.White.copy(alpha = 0.52f),
    glassTintElevated = Color.White.copy(alpha = 0.66f),
    glassTintMenu = Color.White.copy(alpha = 0.78f),
    glassPillTint = Color.White.copy(alpha = 0.54f),
    divider = Color.Black.copy(alpha = 0.08f),
    scrubberTrack = Color.Black.copy(alpha = 0.14f),
    scrubberFill = ObsidianBlack,
    scrubberRing = Color.White,
    scrim = Color.Black.copy(alpha = 0.28f),
)

private val OledGlassPalette = MonoGlassPalette(
    isOledDark = true,
    textPrimary = OledTextPrimary,
    textSecondary = Color.White.copy(alpha = 0.72f),
    textMuted = OledTextMuted,
    coverFrameBg = OledCoverFrameDark,
    coverFrameBorder = Color.White.copy(alpha = 0.16f),
    glassBorderBase = Color.White.copy(alpha = 0.22f),
    glassBorderElevated = Color.White.copy(alpha = 0.30f),
    glassInnerTopHighlight = Color.White.copy(alpha = 0.44f),
    glassInnerSideHighlight = Color.White.copy(alpha = 0.18f),
    glassTintBase = Color(0xFF14161D).copy(alpha = 0.58f),
    glassTintElevated = Color(0xFF181A22).copy(alpha = 0.68f),
    glassTintMenu = Color(0xFF1A1C24).copy(alpha = 0.84f),
    glassPillTint = Color.White.copy(alpha = 0.11f),
    divider = Color.White.copy(alpha = 0.14f),
    scrubberTrack = Color.White.copy(alpha = 0.22f),
    scrubberFill = OledTextPrimary,
    scrubberRing = OledBlack,
    scrim = Color.Black.copy(alpha = 0.62f),
)

val LocalMonoGlass = staticCompositionLocalOf { LightGlassPalette }

private val MonoLightColorScheme = lightColorScheme(
    primary = ObsidianBlack,
    onPrimary = StudioPureWhite,
    primaryContainer = StudioSilverMist,
    onPrimaryContainer = ObsidianBlack,
    secondary = InkSecondary,
    onSecondary = StudioPureWhite,
    background = StudioSoftWhite,
    onBackground = ObsidianBlack,
    surface = StudioPureWhite,
    onSurface = ObsidianBlack,
    surfaceVariant = StudioSilverMist,
    onSurfaceVariant = Neutral600,
    outline = Color.Black.copy(alpha = 0.14f),
)

private val MonoOledColorScheme = darkColorScheme(
    primary = OledTextPrimary,
    onPrimary = OledBlack,
    primaryContainer = OledSurfaceHigh,
    onPrimaryContainer = OledTextPrimary,
    secondary = OledTextSoft,
    onSecondary = OledBlack,
    background = OledBlack,
    onBackground = OledTextPrimary,
    surface = OledSurface,
    onSurface = OledTextPrimary,
    surfaceVariant = OledSurfaceHigh,
    onSurfaceVariant = OledTextMuted,
    outline = Color.White.copy(alpha = 0.20f),
)

private val MonoShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(16.dp),
    medium = RoundedCornerShape(24.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

@Composable
fun MonoTheme(
    isOledDark: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colorScheme = if (isOledDark) MonoOledColorScheme else MonoLightColorScheme
    val glassPalette = if (isOledDark) OledGlassPalette else LightGlassPalette

    CompositionLocalProvider(LocalMonoGlass provides glassPalette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = MonoTypography,
            shapes = MonoShapes,
            content = content,
        )
    }
}
