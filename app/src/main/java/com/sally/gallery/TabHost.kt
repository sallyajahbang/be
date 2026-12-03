package com.sally.gallery

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import com.sally.glass.BackdropState

private const val TAB_MS = 320
private const val SLIDE_FRACTION = 0.12f
private val TabEasing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

/**
 * Pindah tab: layar lama bergeser keluar sambil memudar, layar baru bergeser masuk.
 * Semua gerakan hanya di fase draw (graphicsLayer), tanpa layout ulang per frame.
 * Tab bar sengaja diletakkan di luar host ini, jadi tidak ikut bergerak.
 */
@Composable
fun TabHost(
    target: GalleryTab,
    modifier: Modifier = Modifier,
    backdrop: BackdropState? = null,
    content: @Composable (GalleryTab) -> Unit,
) {
    var current by remember { mutableStateOf(target) }
    var outgoing by remember { mutableStateOf<GalleryTab?>(null) }
    val progress = remember { Animatable(1f) }

    LaunchedEffect(target) {
        if (target != current) {
            // Isi di belakang tab bar berubah total selama animasi; blur software dibekukan dulu.
            backdrop?.pause()
            try {
                outgoing = current
                current = target
                progress.snapTo(0f)
                // Komposisi pertama layar baru berat. Tunggu dua frame (layar baru masih transparan)
                // supaya awal animasi tidak terpotong dan loncat.
                withFrameNanos { }
                withFrameNanos { }
                progress.animateTo(1f, tween(TAB_MS, easing = LinearEasing))
                outgoing = null
            } finally {
                backdrop?.resume()
            }
        }
    }

    Box(modifier.fillMaxSize()) {
        val leaving = outgoing
        val dir = if (leaving != null && current.ordinal < leaving.ordinal) -1f else 1f
        for (tab in GalleryTab.entries) {
            if (tab != current && tab != leaving) continue
            // key: layar yang tetap tampil (sebagai layar lama) tidak dikomposisi ulang dari nol.
            key(tab) {
                val entering = tab == current
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            compositingStrategy = CompositingStrategy.ModulateAlpha
                            val p = progress.value
                            val e = TabEasing.transform(p)
                            if (entering) {
                                translationX = size.width * SLIDE_FRACTION * dir * (1f - e)
                                alpha = ((p - 0.1f) / 0.6f).coerceIn(0f, 1f)
                            } else {
                                translationX = -size.width * SLIDE_FRACTION * dir * e
                                alpha = (1f - p / 0.45f).coerceIn(0f, 1f)
                            }
                        },
                ) {
                    content(tab)
                }
            }
        }
    }
}
