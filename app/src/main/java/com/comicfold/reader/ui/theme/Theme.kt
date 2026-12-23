package com.comicfold.reader.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val InkBackground = Color(0xFF0E1015)
val InkSurface = Color(0xFF171A22)
val InkSurfaceVariant = Color(0xFF222633)
val AmberAccent = Color(0xFFFFB74D)
val PaperCream = Color(0xFFFFF3E0)
val MutedSlate = Color(0xFF9AA3B2)

private val DarkComicColors = darkColorScheme(
    primary = AmberAccent,
    onPrimary = Color(0xFF1C1408),
    secondary = PaperCream,
    onSecondary = Color(0xFF1C1408),
    background = InkBackground,
    onBackground = PaperCream,
    surface = InkSurface,
    onSurface = PaperCream,
    surfaceVariant = InkSurfaceVariant,
    onSurfaceVariant = MutedSlate
)

@Composable
fun ComicFoldTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkComicColors,
        content = content
    )
}
