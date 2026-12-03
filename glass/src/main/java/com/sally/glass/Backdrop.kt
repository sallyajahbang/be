package com.sally.glass

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.runtime.DisposableEffect
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.channels.Channel
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Rekaman konten yang akan diblur oleh elemen di atasnya. */
@Stable
class BackdropState internal constructor(internal val layer: GraphicsLayer) {
    internal var position by mutableStateOf(Offset.Zero)
    internal var size = IntSize.Zero

    /** Hasil blur software (Android 11 ke bawah). */
    internal var frame by mutableStateOf<ImageBitmap?>(null)

    /** Jumlah elemen [glass] yang sedang tampil. */
    internal var consumers = 0

    /** Sinyal "isi backdrop mungkin berubah" untuk blur software. */
    internal val dirty = Channel<Unit>(Channel.CONFLATED)
    private var pauses = 0
    internal val paused: Boolean get() = pauses > 0

    /**
     * Hentikan pembaruan blur software sementara (animasi besar, viewer terbuka): blur memakai
     * frame terakhir. Setiap pause() harus diikuti satu resume(). Tidak berpengaruh di Android 12+.
     */
    fun pause() {
        pauses++
    }

    fun resume() {
        if (pauses > 0) pauses--
        if (pauses == 0) dirty.trySend(Unit)
    }
    internal val surfaces = mutableListOf<BackdropSurface>()

    fun addSurface(surface: BackdropSurface) {
        surfaces += surface
    }

    fun removeSurface(surface: BackdropSurface) {
        surfaces -= surface
    }
}

/** Kekuatan blur bawaan. Makin kecil makin tipis; ubah di sini untuk semua elemen kaca. */
val GlassBlur: Dp = 5.dp

private val hasRenderEffect: Boolean
    get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

/** [softwareBlurRadius] dipakai di Android 11 ke bawah (satu radius untuk semua elemen). */
@Composable
fun rememberBackdropState(softwareBlurRadius: Dp = GlassBlur): BackdropState {
    val layer = rememberGraphicsLayer()
    val state = remember(layer) { BackdropState(layer) }
    if (!hasRenderEffect) SoftwareBlurEffect(state, softwareBlurRadius)
    return state
}

/** Backdrop yang dipakai [glass]. null = hanya warna tint, tanpa blur. */
val LocalBackdrop = staticCompositionLocalOf<BackdropState?> { null }

/**
 * Tandai konten ini sebagai latar yang bisa diblur.
 * Elemen yang memakai [glass] tidak boleh berada di dalam konten ini (akan menggambar dirinya sendiri).
 */
fun Modifier.backdropSource(state: BackdropState): Modifier = this
    .onGloballyPositioned {
        state.position = it.positionInRoot()
        state.size = it.size
    }
    .drawWithContent {
        state.layer.record { this@drawWithContent.drawContent() }
        drawLayer(state.layer)
    }

/**
 * Kaca buram realtime: memblur bagian backdrop tepat di belakang elemen, dipotong sesuai [shape],
 * lalu ditimpa [tint]. Android 12+ memakai blur GPU; di bawahnya memakai blur software.
 */
@Composable
fun Modifier.glass(
    shape: Shape,
    tint: Color,
    blurRadius: Dp = GlassBlur,
    backdrop: BackdropState? = LocalBackdrop.current,
): Modifier {
    val blurred = rememberGraphicsLayer()
    val holder = remember { PositionHolder() }
    val path = remember { Path() }

    DisposableEffect(backdrop) {
        if (backdrop != null) backdrop.consumers++
        onDispose { if (backdrop != null) backdrop.consumers-- }
    }

    return this
        .onGloballyPositioned { holder.position = it.positionInRoot() }
        .drawWithContent {
            path.reset()
            path.addOutline(shape.createOutline(size, layoutDirection, this))
            clipPath(path) {
                if (backdrop != null && hasRenderEffect) {
                    val radius = blurRadius.toPx()
                    // Area rekaman dilebihkan sebesar radius supaya tepi elemen ikut tercampur.
                    val pad = ceil(radius).toInt()
                    val offset = backdrop.position - holder.position
                    blurred.renderEffect = BlurEffect(radius, radius, TileMode.Clamp)
                    blurred.topLeft = IntOffset(-pad, -pad)
                    blurred.record(
                        size = IntSize(size.width.roundToInt() + pad * 2, size.height.roundToInt() + pad * 2),
                    ) {
                        translate(offset.x + pad, offset.y + pad) { drawLayer(backdrop.layer) }
                    }
                    drawLayer(blurred)
                } else if (backdrop != null) {
                    backdrop.frame?.let { frame ->
                        val offset = backdrop.position - holder.position
                        drawImage(
                            image = frame,
                            dstOffset = IntOffset(offset.x.roundToInt(), offset.y.roundToInt()),
                            dstSize = backdrop.size,
                            filterQuality = FilterQuality.Low,
                        )
                    }
                }
                drawRect(tint)
            }
            drawContent()
        }
}

private class PositionHolder {
    var position by mutableStateOf(Offset.Zero)
}
