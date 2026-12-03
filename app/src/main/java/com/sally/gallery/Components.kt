package com.sally.gallery

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Ikon buatan sendiri, digambar dengan Canvas (tanpa library ikon). */
enum class GIcon { Back, Refresh, Open, Play, Pause }

@Composable
fun GalleryIcon(
    icon: GIcon,
    tint: Color,
    modifier: Modifier = Modifier,
    iconSize: Dp = 22.dp,
) {
    Canvas(modifier.size(iconSize)) {
        val w = size.width
        val stroke = Stroke(width = w * 0.09f, cap = StrokeCap.Round, join = StrokeJoin.Round)

        when (icon) {
            GIcon.Back -> {
                val p = Path().apply {
                    moveTo(w * 0.62f, w * 0.2f)
                    lineTo(w * 0.34f, w * 0.5f)
                    lineTo(w * 0.62f, w * 0.8f)
                }
                drawPath(p, color = tint, style = stroke)
            }

            GIcon.Refresh -> {
                val r = w * 0.32f
                val c = w / 2f
                drawArc(
                    color = tint,
                    startAngle = -50f,
                    sweepAngle = 290f,
                    useCenter = false,
                    topLeft = Offset(c - r, c - r),
                    size = Size(r * 2f, r * 2f),
                    style = stroke,
                )
                // Kepala panah di ujung busur, searah putaran jarum jam.
                val a = (240f * PI.toFloat()) / 180f
                val px = c + r * cos(a)
                val py = c + r * sin(a)
                val tx = -sin(a)
                val ty = cos(a)
                val nx = -ty
                val ny = tx
                val head = Path().apply {
                    moveTo(px + tx * w * 0.16f, py + ty * w * 0.16f)
                    lineTo(px + nx * w * 0.12f, py + ny * w * 0.12f)
                    lineTo(px - nx * w * 0.12f, py - ny * w * 0.12f)
                    close()
                }
                drawPath(head, color = tint)
            }

            GIcon.Open -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.16f, w * 0.3f),
                    size = Size(w * 0.54f, w * 0.54f),
                    cornerRadius = CornerRadius(w * 0.1f),
                    style = stroke,
                )
                val arrow = Path().apply {
                    moveTo(w * 0.5f, w * 0.5f)
                    lineTo(w * 0.84f, w * 0.16f)
                    moveTo(w * 0.6f, w * 0.16f)
                    lineTo(w * 0.84f, w * 0.16f)
                    lineTo(w * 0.84f, w * 0.4f)
                }
                drawPath(arrow, color = tint, style = stroke)
            }

            GIcon.Pause -> {
                val bar = Size(w * 0.2f, w * 0.68f)
                val radius = CornerRadius(w * 0.05f)
                drawRoundRect(tint, Offset(w * 0.22f, w * 0.16f), bar, radius)
                drawRoundRect(tint, Offset(w * 0.58f, w * 0.16f), bar, radius)
            }

            GIcon.Play -> {
                val tri = Path().apply {
                    moveTo(w * 0.28f, w * 0.14f)
                    lineTo(w * 0.28f, w * 0.86f)
                    lineTo(w * 0.86f, w * 0.5f)
                    close()
                }
                drawPath(tri, color = tint)
            }
        }
    }
}

/** Tombol ikon bulat dengan latar translusen. Berubah warna saat ditekan. */
@Composable
fun GIconButton(
    icon: GIcon,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val c = galleryColors
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()

    Box(
        modifier
            .size(40.dp)
            .alpha(if (enabled) 1f else 0.4f)
            .clip(CircleShape)
            .background(if (pressed) c.chipPressed else c.chip)
            .clickable(
                interactionSource = source,
                indication = null,
                enabled = enabled,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        GalleryIcon(icon = icon, tint = c.text, iconSize = 20.dp)
    }
}

/** Tombol teks berbentuk pil. */
@Composable
fun GButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = galleryColors
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()

    BasicText(
        text = text,
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(if (pressed) c.accent.copy(alpha = 0.75f) else c.accent)
            .clickable(interactionSource = source, indication = null, onClick = onClick)
            .padding(horizontal = 28.dp, vertical = 12.dp),
        style = TextStyle(color = Color(0xFF08131C), fontSize = 15.sp, fontWeight = FontWeight.Bold),
    )
}

/** Badge kecil di pojok kiri bawah thumbnail: video (ikon + durasi), GIF, atau RAW. */
@Composable
fun BoxScope.MediaBadge(kind: MediaKind, durationMs: Long) {
    when (kind) {
        MediaKind.IMAGE -> Unit

        MediaKind.VIDEO -> Row(
            Modifier
                .align(Alignment.BottomStart)
                .padding(4.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color(0xB3000000))
                .padding(horizontal = 5.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GalleryIcon(icon = GIcon.Play, tint = Color.White, iconSize = 10.dp)
            if (durationMs > 0L) {
                Spacer(Modifier.width(3.dp))
                BasicText(
                    text = formatDuration(durationMs),
                    style = TextStyle(color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
                )
            }
        }

        else -> Box(
            Modifier
                .align(Alignment.BottomStart)
                .padding(4.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color(0xB3000000))
                .padding(horizontal = 6.dp, vertical = 2.dp),
        ) {
            BasicText(
                text = kind.label().orEmpty(),
                style = TextStyle(color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold),
            )
        }
    }
}

fun formatDuration(ms: Long): String {
    val total = (ms + 500L) / 1000L
    val h = total / 3600L
    val m = (total % 3600L) / 60L
    val s = total % 60L
    return if (h > 0L) {
        String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.ROOT, "%d:%02d", m, s)
    }
}
