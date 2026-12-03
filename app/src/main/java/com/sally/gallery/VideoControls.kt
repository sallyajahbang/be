package com.sally.gallery

import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sally.glass.glass
import kotlinx.coroutines.delay

private val TrackHeight = 10.dp

/** Tombol putar/jeda, waktu, dan progress bar; blur hanya di tombol dan latar track progress bar. */
@Composable
fun VideoControls(controller: VideoController, modifier: Modifier = Modifier, withBottomInset: Boolean = true) {
    val c = galleryColors
    var shownMs by remember(controller) { mutableIntStateOf(0) }
    var scrubbing by remember(controller) { mutableStateOf(false) }

    LaunchedEffect(controller) {
        while (true) {
            if (!scrubbing) shownMs = controller.positionMs()
            delay(100)
        }
    }

    val durationMs = controller.durationMs
    if (durationMs <= 0) return
    // Tanpa panel di belakangnya, jadi waktu diberi bayangan supaya terbaca di video terang.
    val timeStyle = TextStyle(
        color = c.text,
        fontSize = 12.sp,
        shadow = Shadow(color = Color.Black, offset = Offset(0f, 1f), blurRadius = 6f),
    )

    Row(
        modifier
            .fillMaxWidth()
            .windowInsetsPadding(
                WindowInsets.safeDrawing.only(
                    if (withBottomInset) WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom else WindowInsetsSides.Horizontal,
                ),
            )
            .padding(horizontal = 12.dp, vertical = if (withBottomInset) 10.dp else 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        GIconButton(
            icon = if (controller.playing) GIcon.Pause else GIcon.Play,
            onClick = controller::toggle,
        )
        Row(
            Modifier
                .weight(1f)
                .height(40.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicText(formatDuration(shownMs.toLong()), style = timeStyle)
            SeekBar(
                fraction = shownMs.toFloat() / durationMs,
                onSeek = {
                    scrubbing = true
                    shownMs = (it * durationMs).toInt()
                    controller.seekTo(shownMs)
                },
                onSeekEnd = { scrubbing = false },
                modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
            )
            BasicText(formatDuration(durationMs.toLong()), style = timeStyle)
        }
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
    Box(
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
        contentAlignment = Alignment.Center,
    ) {
        // Latar track: satu-satunya bagian progress bar yang diblur.
        Box(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp - TrackHeight / 2)
                .height(TrackHeight)
                .glass(RoundedCornerShape(50), c.chipPressed),
        )
        Canvas(Modifier.fillMaxSize()) {
            val pad = 8.dp.toPx()
            val y = size.height / 2f
            val x = pad + (size.width - pad * 2f) * fraction.coerceIn(0f, 1f)
            val line = TrackHeight.toPx()
            drawLine(c.accent, Offset(pad, y), Offset(x, y), line, StrokeCap.Round)
            drawCircle(c.accent, 9.dp.toPx(), Offset(x, y))
        }
    }
}
