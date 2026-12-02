package com.sally.gallery

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/** Custom, hand-made palette (not Material). */
@Immutable
data class GalleryColors(
    val background: Color,
    val surface: Color,
    val text: Color,
    val textMuted: Color,
    val accent: Color,
)

val DarkGalleryColors = GalleryColors(
    background = Color(0xFF0E0F12),
    surface = Color(0xFF1A1C22),
    text = Color(0xFFEDEFF3),
    textMuted = Color(0xFF8A90A0),
    accent = Color(0xFF7CC4FF),
)

private val LocalGalleryColors = staticCompositionLocalOf { DarkGalleryColors }

val galleryColors: GalleryColors
    @Composable get() = LocalGalleryColors.current

@Composable
fun GalleryTheme(content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalGalleryColors provides DarkGalleryColors,
        content = content,
    )
}
