package com.sally.gallery

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/** Palet warna buatan sendiri (bukan Material). */
@Immutable
data class GalleryColors(
    val background: Color,
    val surface: Color,
    val text: Color,
    val textMuted: Color,
    val accent: Color,
    /** Latar tombol ikon (translusen) dan saat ditekan. */
    val chip: Color,
    val chipPressed: Color,
)

val DarkGalleryColors = GalleryColors(
    background = Color(0xFF0E0F12),
    surface = Color(0xFF1A1C22),
    text = Color(0xFFEDEFF3),
    textMuted = Color(0xFF8A90A0),
    accent = Color(0xFF7CC4FF),
    chip = Color(0x26FFFFFF),
    chipPressed = Color(0x4DFFFFFF),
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
