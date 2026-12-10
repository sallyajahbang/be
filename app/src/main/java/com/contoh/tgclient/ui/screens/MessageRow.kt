package com.contoh.tgclient.ui.screens

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import com.contoh.tgclient.MediaUi
import com.contoh.tgclient.R
import com.contoh.tgclient.TdViewModel
import com.contoh.tgclient.ui.common.formatTime
import com.contoh.tgclient.ui.common.rememberSampledImage
import com.contoh.tgclient.ui.icons.SallyIcons

private const val STICKER_SIZE = 128 // dp, stiker selalu kotak dengan ukuran tetap

// Satu pesan: bubble keluar di kanan, masuk di kiri, stiker tanpa bubble, atau baris layanan di tengah
@Composable
fun MessageRow(
    message: TdViewModel.MessageItem,
    highlighted: Boolean,
    onMedia: (TdViewModel.MediaView, Boolean) -> Unit,
    onReply: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (message.service) {
        ServiceChip(message.text.orEmpty(), modifier)
        return
    }

    val scheme = MaterialTheme.colorScheme
    val outgoing = message.outgoing
    val media = message.media
    val stickerOnly = media != null && media.kind == "STICKER" &&
        message.text.isNullOrEmpty() && message.reply == null

    val base = if (outgoing) scheme.primaryContainer else scheme.surfaceContainerHigh
    val fg = if (outgoing) scheme.onPrimaryContainer else scheme.onSurface
    val accent = if (outgoing) scheme.onPrimaryContainer else scheme.primary

    // Bubble menyala sebentar saat dilompati dari kutipan
    val bubble by animateColorAsState(
        targetValue = if (highlighted) scheme.tertiaryContainer else base,
        animationSpec = tween(450),
        label = "bubble",
    )

    // Ekor kecil di sisi pengirim
    val shape = if (outgoing) {
        RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomEnd = 4.dp, bottomStart = 18.dp)
    } else {
        RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomEnd = 18.dp, bottomStart = 4.dp)
    }

    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 2.dp),
    ) {
        // Bubble tidak pernah lebih dari 82% lebar layar
        val maxBubble = min(maxWidth * 0.82f, 340.dp)
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = if (outgoing) Arrangement.End else Arrangement.Start,
        ) {
            if (stickerOnly && media != null) {
                Column(horizontalAlignment = if (outgoing) Alignment.End else Alignment.Start) {
                    val name = message.senderName.orEmpty()
                    if (name.isNotEmpty()) {
                        Text(
                            text = name,
                            style = MaterialTheme.typography.labelMedium,
                            color = scheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .widthIn(max = maxBubble)
                                .padding(start = 4.dp, bottom = 2.dp),
                        )
                    }
                    VisualMedia(media, onMedia)
                    MetaLine(message, scheme.onSurfaceVariant, Modifier.padding(top = 2.dp, end = 4.dp))
                }
            } else {
                Column(
                    Modifier
                        .widthIn(max = maxBubble)
                        .clip(shape)
                        .background(bubble)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    val name = message.senderName.orEmpty()
                    if (name.isNotEmpty()) {
                        Text(
                            text = name,
                            style = MaterialTheme.typography.labelLarge,
                            color = accent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(bottom = 2.dp),
                        )
                    }

                    message.reply?.let { reply ->
                        ReplyQuote(
                            name = reply.name.orEmpty(),
                            text = reply.text.orEmpty(),
                            accent = accent,
                            fg = fg,
                            onClick = if (reply.targetId != 0L) ({ onReply(reply.targetId) }) else null,
                        )
                    }

                    if (media != null) {
                        if (media.visual) VisualMedia(media, onMedia) else DocumentCard(media, onMedia)
                    }

                    val text = message.text.orEmpty()
                    if (text.isNotEmpty()) {
                        Text(
                            text = text,
                            style = MaterialTheme.typography.bodyLarge,
                            color = fg,
                            modifier = Modifier.padding(top = if (media != null) 6.dp else 0.dp),
                        )
                    }

                    // align(End) dipakai, bukan fillMaxWidth, supaya bubble tidak ikut melebar
                    MetaLine(message, fg, Modifier.align(Alignment.End).padding(top = 2.dp))
                }
            }
        }
    }
}

@Composable
private fun ServiceChip(text: String, modifier: Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .padding(horizontal = 12.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun ReplyQuote(
    name: String,
    text: String,
    accent: Color,
    fg: Color,
    onClick: (() -> Unit)?,
) {
    Row(
        Modifier
            .padding(bottom = 6.dp)
            .height(IntrinsicSize.Min)
            .clip(RoundedCornerShape(10.dp))
            .background(Color.Black.copy(alpha = 0.12f))
            .let { if (onClick != null) it.clickable(onClick = onClick) else it },
    ) {
        Box(
            Modifier
                .width(3.dp)
                .fillMaxHeight()
                .background(accent),
        )
        Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
            Text(
                text = name.ifEmpty { "Pesan" },
                style = MaterialTheme.typography.labelLarge,
                color = accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = fg.copy(alpha = 0.85f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

// Gambar, video, dan GIF memakai rasio asli. Stiker selalu kotak 128dp tanpa latar.
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun VisualMedia(media: TdViewModel.MediaView, onMedia: (TdViewModel.MediaView, Boolean) -> Unit) {
    val sticker = media.kind == "STICKER"
    val boxW: Dp = if (sticker) STICKER_SIZE.dp else 240.dp
    val ratio = if (media.width > 0) media.height.toFloat() / media.width else 0.75f
    val boxH: Dp = if (sticker) STICKER_SIZE.dp else (boxW * ratio).coerceIn(100.dp, 340.dp)

    val shownPath = media.thumbPath.orEmpty().ifEmpty {
        if (media.completed && media.mime.orEmpty().startsWith("image/")) media.path.orEmpty() else ""
    }
    val image by rememberSampledImage(shownPath.ifEmpty { null }, if (sticker) 256 else 480)

    Box(
        Modifier
            .size(boxW, boxH)
            .then(
                if (sticker) {
                    Modifier
                } else {
                    Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.Black.copy(alpha = 0.2f))
                },
            )
            .combinedClickable(
                onClick = { onMedia(media, false) },
                onLongClick = { onMedia(media, true) },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Crossfade(targetState = image, label = "media") { bitmap ->
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = if (sticker) ContentScale.Fit else ContentScale.Crop,
                )
            }
        }
        if (media.playable) {
            Box(
                Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.5f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(SallyIcons.Play, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
            }
        }
        val status = media.status.orEmpty()
        if (status.isNotEmpty()) {
            Text(
                text = status,
                style = MaterialTheme.typography.labelMedium,
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.Black.copy(alpha = 0.5f))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
    }
}

// Kartu dokumen, audio, dan voice note. Jenis berkas ditulis di teks, bukan di dalam ikon,
// supaya tidak terpotong.
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DocumentCard(media: TdViewModel.MediaView, onMedia: (TdViewModel.MediaView, Boolean) -> Unit) {
    val name = media.name.orEmpty()
    val kind = media.kind.orEmpty()
    val accent = Color(MediaUi.colorFor(name, kind))
    val detail = listOf(MediaUi.labelFor(name, kind).orEmpty(), media.status.orEmpty())
        .filter { it.isNotEmpty() }
        .joinToString(" · ")

    Row(
        Modifier
            .widthIn(min = 200.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(accent.copy(alpha = 0.12f))
            .combinedClickable(
                onClick = { onMedia(media, false) },
                onLongClick = { onMedia(media, true) },
            )
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(accent.copy(alpha = 0.2f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(SallyIcons.Document, contentDescription = null, tint = accent, modifier = Modifier.size(24.dp))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = name,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (detail.isNotEmpty()) {
                Text(
                    text = detail,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

// Jam dan status kirim
@Composable
private fun MetaLine(message: TdViewModel.MessageItem, fg: Color, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val muted = fg.copy(alpha = 0.7f)
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        when {
            message.outgoing && message.sendState == TdViewModel.SEND_FAILED -> {
                Icon(SallyIcons.Error, null, tint = scheme.error, modifier = Modifier.size(12.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.send_failed), style = MaterialTheme.typography.labelSmall, color = scheme.error)
            }
            message.outgoing && message.sendState == TdViewModel.SEND_PENDING -> {
                Icon(SallyIcons.Clock, null, tint = muted, modifier = Modifier.size(12.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.sending), style = MaterialTheme.typography.labelSmall, color = muted)
            }
            else -> {
                Text(
                    text = if (message.date > 0) formatTime(message.date) else "",
                    style = MaterialTheme.typography.labelSmall,
                    color = muted,
                )
                if (message.outgoing) {
                    Spacer(Modifier.width(4.dp))
                    Icon(SallyIcons.DoubleCheck, null, tint = muted, modifier = Modifier.size(14.dp))
                }
            }
        }
    }
}
