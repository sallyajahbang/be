package com.sally.gallery

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

/** Posisi satu kartu di tumpukan sampul; dx/dy relatif terhadap sisi sampul. */
private class StackSlot(val rotation: Float, val dx: Float, val dy: Float, val scale: Float)

/** Urut dari kartu paling depan. */
private val StackSlots = listOf(
    StackSlot(rotation = 0f, dx = 0f, dy = 0.05f, scale = 0.78f),
    StackSlot(rotation = -10f, dx = -0.08f, dy = -0.01f, scale = 0.74f),
    StackSlot(rotation = 9f, dx = 0.08f, dy = -0.03f, scale = 0.74f),
    StackSlot(rotation = -2f, dx = 0f, dy = -0.08f, scale = 0.70f),
)

/** Sampul folder: sampai 4 media terbaru ditumpuk agak berantakan. */
@Composable
fun FolderStack(media: List<MediaItem>, modifier: Modifier = Modifier) {
    val c = galleryColors
    val card = RoundedCornerShape(10.dp)
    Box(
        modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .clip(RoundedCornerShape(16.dp))
            .background(c.surface),
    ) {
        // Digambar dari belakang ke depan.
        for (i in minOf(media.size, StackSlots.size) - 1 downTo 0) {
            val slot = StackSlots[i]
            key(media[i].id) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            rotationZ = slot.rotation
                            translationX = slot.dx * size.width
                            translationY = slot.dy * size.height
                            scaleX = slot.scale
                            scaleY = slot.scale
                        }
                        .clip(card)
                        .border(1.5.dp, Color(0xCCFFFFFF), card),
                ) {
                    Thumb(media[i], showBadge = false)
                }
            }
        }
    }
}

private const val STAGGER = 0.022f
private const val MAX_STAGGERED = 18
private val SpreadEasing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

/** Animasi masuk folder: foto keluar dari tumpukan sampul ([origin], koordinat root) ke sel gridnya. */
@Stable
class FolderSpread(val folderPath: String, val origin: Rect) {
    /** 0..1, linear; easing diterapkan per item supaya bisa berurutan. */
    val progress = Animatable(0f)

    private fun itemProgress(order: Int): Float {
        val delay = order.coerceAtMost(MAX_STAGGERED) * STAGGER
        return SpreadEasing.transform(((progress.value - delay) / (1f - MAX_STAGGERED * STAGGER)).coerceIn(0f, 1f))
    }

    /** Transformasi sel grid; dibaca di fase draw, tanpa recomposition per frame. */
    fun cellModifier(mediaIndex: Int, gridIndex: Int, state: LazyGridState, geometry: GridGeometry): Modifier =
        Modifier.graphicsLayer {
            val info = state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == gridIndex }
                ?: return@graphicsLayer
            val t = itemProgress(mediaIndex)
            if (t >= 1f) return@graphicsLayer
            // Item di luar 4 kartu sampul muncul dari balik kartu paling belakang.
            val inCover = mediaIndex < StackSlots.size
            val slot = StackSlots[mediaIndex.coerceAtMost(StackSlots.lastIndex)]
            val cell = geometry.origin + Offset(
                info.offset.x + info.size.width / 2f,
                info.offset.y + info.size.height / 2f,
            )
            val start = origin.center + Offset(slot.dx * origin.width, slot.dy * origin.height)
            val startScale = slot.scale * origin.width / info.size.width.coerceAtLeast(1)
            translationX = (start.x - cell.x) * (1f - t)
            translationY = (start.y - cell.y) * (1f - t)
            val scale = startScale + (1f - startScale) * t
            scaleX = scale
            scaleY = scale
            rotationZ = slot.rotation * (1f - t)
            alpha = if (inCover) 1f else (t * 2.5f).coerceAtMost(1f)
        }

    /** Header tanggal memudar masuk. */
    fun fadeModifier(): Modifier = Modifier.graphicsLayer {
        alpha = ((progress.value - 0.4f) / 0.6f).coerceIn(0f, 1f)
    }
}
