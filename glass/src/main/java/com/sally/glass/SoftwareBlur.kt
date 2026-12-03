package com.sally.glass

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.ViewTreeObserver
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** Latar diperkecil sekian kali sebelum diblur. */
private const val DOWNSCALE = 8

/** Jeda minimum antar pembaruan (sekitar 30 fps). */
private const val FRAME_INTERVAL_MS = 33L

/**
 * Konten yang tidak ikut terekam GraphicsLayer (misalnya TextureView video).
 * Digambar di atas rekaman backdrop sebelum diblur.
 */
interface BackdropSurface {
    /** Posisi di koordinat root; null kalau belum siap. */
    fun boundsInRoot(): Rect?

    /** Isi saat ini dalam ukuran kecil; dipanggil di main thread. */
    fun capture(width: Int, height: Int): Bitmap?
}

/** Blur realtime untuk Android 11 ke bawah. Hanya bekerja selama ada elemen [glass] yang tampil. */
@Composable
internal fun SoftwareBlurEffect(state: BackdropState, blurRadius: Dp) {
    val view = LocalView.current
    val capture = rememberGraphicsLayer()
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val dirty = remember { Channel<Unit>(Channel.CONFLATED) }

    // Setiap window digambar ulang (scroll, animasi, frame video), backdrop mungkin berubah.
    DisposableEffect(view) {
        val listener = ViewTreeObserver.OnDrawListener { dirty.trySend(Unit) }
        view.viewTreeObserver.addOnDrawListener(listener)
        onDispose { view.viewTreeObserver.removeOnDrawListener(listener) }
    }

    LaunchedEffect(state, capture, density, direction) {
        val radius = with(density) { (blurRadius.toPx() / DOWNSCALE / 2f).roundToInt() }.coerceAtLeast(2)
        var previous: Bitmap? = null
        for (signal in dirty) {
            if (state.consumers == 0) continue
            try {
                val bitmap = snapshot(state, capture, density, direction) ?: continue
                // Isi tidak berubah: jangan terbitkan, supaya tidak memicu draw terus-menerus.
                if (previous?.sameAs(bitmap) != true) {
                    previous = bitmap.copy(Bitmap.Config.ARGB_8888, false)
                    withContext(Dispatchers.Default) { NativeBlur.blur(bitmap, radius) }
                    state.frame = bitmap.asImageBitmap()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Gagal mengambil frame: pakai frame terakhir, coba lagi pada draw berikutnya.
            }
            delay(FRAME_INTERVAL_MS)
        }
    }
}

/** Bitmap software kecil berisi backdrop saat ini. */
private suspend fun snapshot(
    state: BackdropState,
    capture: GraphicsLayer,
    density: Density,
    direction: LayoutDirection,
): Bitmap? {
    val full = state.size
    if (full.width <= 0 || full.height <= 0) return null
    val small = IntSize(
        (full.width / DOWNSCALE).coerceAtLeast(1),
        (full.height / DOWNSCALE).coerceAtLeast(1),
    )
    val sx = small.width.toFloat() / full.width
    val sy = small.height.toFloat() / full.height

    capture.record(density, direction, small) {
        scale(sx, sy, pivot = Offset.Zero) { drawLayer(state.layer) }
    }
    val result = capture.toImageBitmap().asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, true)
        ?: return null

    if (state.surfaces.isNotEmpty()) {
        val canvas = Canvas(result)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        for (surface in state.surfaces) {
            val bounds = surface.boundsInRoot() ?: continue
            val local = bounds.translate(-state.position.x, -state.position.y)
            val target = RectF(local.left * sx, local.top * sy, local.right * sx, local.bottom * sy)
            val content = surface.capture(
                target.width().roundToInt().coerceAtLeast(1),
                target.height().roundToInt().coerceAtLeast(1),
            ) ?: continue
            canvas.drawBitmap(content, null, target, paint)
            content.recycle()
        }
    }
    return result
}
