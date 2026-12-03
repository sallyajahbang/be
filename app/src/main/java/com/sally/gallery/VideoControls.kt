package com.sally.gallery

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Bar kontrol video satu baris di bawah layar: putar/jeda, waktu, seek bar, durasi. */
@Composable
fun VideoControls(
    playing: Boolean,
    positionMs: Int,
    durationMs: Int,
    onToggle: () -> Unit,
    onScrub: (Int) -> Unit,
    onScrubEnd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = galleryColors
    val timeStyle = TextStyle(color = c.text, fontSize = 12.sp)
    Row(
        modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000))))
            .windowInsetsPadding(
                WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
            )
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GIconButton(icon = if (playing) GIcon.Pause else GIcon.Play, onClick = onToggle)
        BasicText(formatDuration(positionMs.toLong()), Modifier.padding(horizontal = 10.dp), timeStyle)
        SeekBar(
            fraction = if (durationMs > 0) positionMs.toFloat() / durationMs else 0f,
            onSeek = { onScrub((it * durationMs).toInt()) },
            onSeekEnd = onScrubEnd,
            modifier = Modifier.weight(1f),
        )
        BasicText(formatDuration(durationMs.toLong()), Modifier.padding(start = 10.dp), timeStyle)
    }
}

@Composable
private fun SeekBar(
    fraction: Float,
    onSeek: (Float) -> Unit,
    onSeekEnd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = galleryColors
    val seek by rememberUpdatedState(onSeek)
    val end by rememberUpdatedState(onSeekEnd)
    Canvas(
        modifier
            .height(40.dp)
            .pointerInput(Unit) {
                // Semua sentuhan dikonsumsi supaya pager dan tarik-untuk-tutup tidak ikut bergerak.
                val pad = 8.dp.toPx()
                fun toFraction(x: Float) = ((x - pad) / (size.width - pad * 2f)).coerceIn(0f, 1f)
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    seek(toFraction(down.position.x))
                    try {
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            change.consume()
                            if (!change.pressed) break
                            seek(toFraction(change.position.x))
                        }
                    } finally {
                        end()
                    }
                }
            },
    ) {
        val pad = 8.dp.toPx()
        val y = size.height / 2f
        val x = pad + (size.width - pad * 2f) * fraction.coerceIn(0f, 1f)
        val line = 4.dp.toPx()
        drawLine(c.chipPressed, Offset(pad, y), Offset(size.width - pad, y), line, StrokeCap.Round)
        drawLine(c.accent, Offset(pad, y), Offset(x, y), line, StrokeCap.Round)
        drawCircle(c.accent, 7.dp.toPx(), Offset(x, y))
    }
}
