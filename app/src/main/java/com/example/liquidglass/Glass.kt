package com.example.liquidglass

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import kotlinx.coroutines.delay

/** Apa yang ada di belakang kaca, digambar dalam koordinat window. */
class Backdrop(val live: Boolean, val draw: (Canvas) -> Unit)

object GlassStyle {
    val BEZEL = 24.dp          // lebar zona distorsi
    val STRENGTH = 9.dp        // kekuatan distorsi
    const val EDGE_LINE = false // true = garis tipis di tepi
}

private class Buffers(width: Int, height: Int) {
    val src: Bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val dst: Bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(src)
}

private class Holder {
    var buffers: Buffers? = null
}

fun Modifier.glass(backdrop: Backdrop, radius: Dp): Modifier = composed {
    val density = LocalDensity.current
    var position by remember { mutableStateOf(IntOffset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    var frame by remember { mutableIntStateOf(0) }
    val holder = remember { Holder() }

    LaunchedEffect(backdrop, radius) {
        var lastPosition: IntOffset? = null
        var lastSize: IntSize? = null
        while (true) {
            withFrameNanos { }
            val s = size
            val p = position
            val changed = p != lastPosition || s != lastSize
            if (s.width > 0 && s.height > 0 && (backdrop.live || changed)) {
                val b = holder.buffers?.takeIf { it.src.width == s.width && it.src.height == s.height }
                    ?: Buffers(s.width, s.height).also { holder.buffers = it }
                b.canvas.save()
                b.canvas.drawColor(android.graphics.Color.WHITE)
                b.canvas.translate(-p.x.toFloat(), -p.y.toFloat())
                backdrop.draw(b.canvas)
                b.canvas.restore()
                with(density) {
                    NativeGlass.apply(
                        b.src, b.dst, radius.toPx(), GlassStyle.BEZEL.toPx(),
                        GlassStyle.STRENGTH.toPx(), if (GlassStyle.EDGE_LINE) 1.dp.toPx() else 0f
                    )
                }
                lastPosition = p
                lastSize = s
                frame++
            }
            if (backdrop.live) delay(24)   // batasi beban saat halaman web disalin
        }
    }

    onGloballyPositioned {
        position = it.positionInWindow().round()
        size = it.size
    }.drawBehind {
        if (frame > 0) {
            holder.buffers?.let { b ->
                drawIntoCanvas { it.nativeCanvas.drawBitmap(b.dst, 0f, 0f, null) }
            }
        }
    }
}
