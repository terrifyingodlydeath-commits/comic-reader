package com.comicfold.reader.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// OLED AMOLED palette matching FOLDCOMIC desktop & web edition
val OledBg = Color(0xFF000000)
val SurfaceDark = Color(0xFF111216)
val SurfaceElevated = Color(0xFF181A20)
val SurfaceHover = Color(0xFF1E2028)
val SurfaceBorder = Color(0x18FFFFFF)
val TextPrimary = Color(0xFFF5F5F7)
val TextMuted = Color(0xFF9395A1)
val TextDim = Color(0xFF5C5E6A)
val DefaultAccent = Color(0xFFE86A48)
val StatusDone = Color(0xFF2EB26C)
val DangerRed = Color(0xFFEB5E55)

@Composable
fun FoldComicTheme(
    accent: Color = DefaultAccent,
    content: @Composable () -> Unit
) {
    val colors = darkColorScheme(
        primary = accent,
        onPrimary = Color(0xFF0A0A0C),
        secondary = accent,
        onSecondary = Color(0xFF0A0A0C),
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
