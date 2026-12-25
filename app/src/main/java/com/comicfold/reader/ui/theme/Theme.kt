package com.comicfold.reader.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

// OLED AMOLED palette matching FOLDCOMIC v2.1 design tokens
val OledBg = Color(0xFF000000)
val SurfaceDark = Color(0xFF111216)
val SurfaceElevated = Color(0xFF181A20)
val SurfaceHover = Color(0xFF1E2028)
val SurfacePress = Color(0xFF262934)
val GlassSurface = Color(0xC7121318)      // rgba(18, 19, 24, 0.78)
val GlassStrong = Color(0xEB101116)       // rgba(16, 17, 22, 0.92)
val SurfaceBorder = Color(0x14FFFFFF)     // rgba(255, 255, 255, 0.08)
val SurfaceBorderStrong = Color(0x29FFFFFF) // rgba(255, 255, 255, 0.16)
val TextPrimary = Color(0xFFF5F5F7)
val TextMuted = Color(0xFF9395A1)
val TextDim = Color(0xFF5C5E6A)
val DefaultAccent = Color(0xFFE86A48)
val AccentInk = Color(0xFF0A0A0C)
val StatusDone = Color(0xFF2EB26C)
val DangerRed = Color(0xFFEB5E55)

// Shared corner radii matching v2.1 CSS variables
val RadiusSm = 10.dp
val RadiusMd = 16.dp
val RadiusLg = 22.dp
val RadiusPill = 999.dp

// Shared motion curves matching v2.1 CSS variables
val EaseSpring = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
val EasePill = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)

@Composable
fun FoldComicTheme(
    accent: Color = DefaultAccent,
    content: @Composable () -> Unit
) {
    val colors = darkColorScheme(
        primary = accent,
        onPrimary = AccentInk,
        secondary = accent,
        onSecondary = AccentInk,
        background = OledBg,
        onBackground = TextPrimary,
        surface = SurfaceDark,
        onSurface = TextPrimary,
        surfaceVariant = SurfaceElevated,
        onSurfaceVariant = TextMuted,
        outline = SurfaceBorder,
        error = DangerRed
    )
    MaterialTheme(
        colorScheme = colors,
        content = content
    )
}

