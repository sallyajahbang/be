package com.sally.gallery

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

private val CoverCorner = 16.dp

/** Sampul folder: satu gambar (media terbaru). */
@Composable
fun FolderCover(cover: MediaItem, modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .clip(RoundedCornerShape(CoverCorner)),
    ) {
        Thumb(cover, showBadge = false)
    }
}

private const val STAGGER = 0.022f
private const val MAX_STAGGERED = 18
private val SpreadEasing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
private val CollapseEasing = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)

/**
 * Animasi folder. Masuk ([closing] = false): foto keluar dari sampul ([origin], koordinat root) ke sel gridnya.
 * Keluar ([closing] = true): kebalikannya, foto menyusut kembali ke sampul.
 */
@Stable
class FolderSpread(
    val folderPath: String,
    val origin: Rect,
    val closing: Boolean = false,
    initial: Float = if (closing) 1f else 0f,
) {
    /** 0..1, linear; easing diterapkan per item supaya bisa berurutan. */
    val progress = Animatable(initial)

    private fun itemProgress(order: Int): Float {
        val delay = order.coerceAtMost(MAX_STAGGERED) * STAGGER
        val linear = ((progress.value - delay) / (1f - MAX_STAGGERED * STAGGER)).coerceIn(0f, 1f)
        return (if (closing) CollapseEasing else SpreadEasing).transform(linear)
    }

    /** Transformasi sel grid; dibaca di fase draw, tanpa recomposition per frame. */
    fun cellModifier(mediaIndex: Int, gridIndex: Int, state: LazyGridState, geometry: GridGeometry): Modifier =
        Modifier.graphicsLayer {
            val info = state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == gridIndex }
                ?: return@graphicsLayer
            val t = itemProgress(mediaIndex)
            if (t >= 1f) return@graphicsLayer
            val cell = geometry.origin + Offset(
                info.offset.x + info.size.width / 2f,
                info.offset.y + info.size.height / 2f,
            )
            val start = origin.center
            val startScale = origin.width / info.size.width.coerceAtLeast(1)
            translationX = (start.x - cell.x) * (1f - t)
            translationY = (start.y - cell.y) * (1f - t)
            val scale = startScale + (1f - startScale) * t
            scaleX = scale
            scaleY = scale
            // Sudut membulat seperti sampul di awal, jadi persegi di sel grid.
            clip = true
            shape = RoundedCornerShape(CoverCorner.toPx() * (1f - t) / scale)
            // Foto pertama = sampul, selalu terlihat. Sisanya muncul dari balik sampul.
            alpha = if (mediaIndex == 0) 1f else (t * 2.5f).coerceAtMost(1f)
        }

    /** Header tanggal memudar masuk / keluar. */
    fun fadeModifier(): Modifier = Modifier.graphicsLayer {
        alpha = ((progress.value - 0.4f) / 0.6f).coerceIn(0f, 1f)
    }
}
