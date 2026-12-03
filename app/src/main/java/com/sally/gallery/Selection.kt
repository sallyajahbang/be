package com.sally.gallery

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.matchParentSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Pilihan multi-select. Dua mode yang tidak bercampur: media (id) di tab Foto / isi folder,
 * atau folder (path) di daftar folder. Dipegang ViewModel supaya bertahan saat rotasi.
 */
@Stable
class SelectionState {
    var ids by mutableStateOf<Set<Long>>(emptySet())
        private set
    var folders by mutableStateOf<Set<String>>(emptySet())
        private set

    fun toggle(id: Long) {
        ids = if (id in ids) ids - id else ids + id
    }

    fun toggleFolder(path: String) {
        folders = if (path in folders) folders - path else folders + path
    }

    fun setAll(all: Collection<Long>) {
        ids = all.toSet()
    }

    fun setAllFolders(all: Collection<String>) {
        folders = all.toSet()
    }

    fun clear() {
        if (ids.isNotEmpty()) ids = emptySet()
        if (folders.isNotEmpty()) folders = emptySet()
    }

    /** Buang pilihan yang itemnya sudah tidak ada (terhapus / dipindah). */
    fun prune(existingIds: Set<Long>, existingFolders: Set<String>) {
        if (ids.isNotEmpty() && !existingIds.containsAll(ids)) ids = ids.filterTo(HashSet()) { it in existingIds }
        if (folders.isNotEmpty() && !existingFolders.containsAll(folders)) {
            folders = folders.filterTo(HashSet()) { it in existingFolders }
        }
    }
}

/**
 * Pembungkus sel yang bisa dipilih: saat dipilih sel mengecil dengan sudut membulat dan diberi
 * lapisan gelap, sedangkan lingkaran centang di pojok kiri atas muncul selama mode pilih aktif.
 * Semua gerakan hanya di fase draw.
 */
@Composable
fun SelectableBox(
    selected: Boolean,
    selecting: Boolean,
    corner: Dp,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val c = galleryColors
    val t by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "select",
    )
    val ring by animateFloatAsState(
        targetValue = if (selecting) 1f else 0f,
        animationSpec = tween(180),
        label = "selectRing",
    )

    Box(
        modifier.graphicsLayer {
            val s = 1f - 0.1f * t
            scaleX = s
            scaleY = s
            if (t > 0f) {
                clip = true
                shape = RoundedCornerShape(corner * t)
            }
        },
    ) {
        content()
        if (t > 0f) {
            Box(
                Modifier
                    .matchParentSize()
                    .graphicsLayer { alpha = t }
                    .background(Color(0x40000000)),
            )
        }
        if (ring > 0f) {
            Canvas(
                Modifier
                    .align(Alignment.TopStart)
                    .padding(7.dp)
                    .size(22.dp)
                    .graphicsLayer { alpha = ring },
            ) {
                val r = size.minDimension / 2f
                val center = Offset(r, r)
                drawCircle(Color(0x40000000), r, center)
                if (t > 0f) drawCircle(c.accent, r * t, center)
                val ringWidth = 2.dp.toPx()
                drawCircle(
                    color = Color.White.copy(alpha = 1f - t),
                    radius = r - ringWidth / 2f,
                    center = center,
                    style = Stroke(ringWidth),
                )
                if (t > 0.3f) {
                    val a = ((t - 0.3f) / 0.7f).coerceIn(0f, 1f)
                    val w = size.width
                    val check = Path().apply {
                        moveTo(w * 0.27f, w * 0.52f)
                        lineTo(w * 0.43f, w * 0.68f)
                        lineTo(w * 0.74f, w * 0.34f)
                    }
                    drawPath(
                        check,
                        Color(0xFF08131C).copy(alpha = a),
                        style = Stroke(2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                }
            }
        }
    }
}
