package com.contoh.tgclient.ui.screens

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import com.contoh.tgclient.R
import com.contoh.tgclient.TdViewModel
import com.contoh.tgclient.MediaUi
import com.contoh.tgclient.ui.common.formatTime
import com.contoh.tgclient.ui.common.rememberSampledImage
import com.contoh.tgclient.ui.icons.SallyIcons

// Satu pesan: bubble keluar di kanan, masuk di kiri, atau baris layanan di tengah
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
    val base = if (outgoing) scheme.primaryContainer else scheme.surfaceContainerHigh
    val fg = if (outgoing) scheme.onPrimaryContainer else scheme.onSurface
    val accent = if (outgoing) scheme.onPrimaryContainer else scheme.primary

    // Bubble menyala sebentar saat dilompati dari kutipan
    val bubble by animateColorAsState(
        targetValue = if (highlighted) scheme.tertiaryContainer else base,
        animationSpec = tween(450),
        label = "bubble",
    )

    // Ekor kecil di sisi pengirim, seperti bubble chat pada umumnya
    val shape = if (outgoing) {
        RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomEnd = 4.dp, bottomStart = 18.dp)
    } else {
        RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomEnd = 18.dp, bottomStart = 4.dp)
    }

    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 2.dp),
        horizontalArrangement = if (outgoing) Arrangement.End else Arrangement.Start,
    ) {
        Column(
            Modifier
                .widthIn(max = 300.dp)
                .clip(shape)
                .background(bubble)
                .padding(horizontal = 11.dp, vertical = 8.dp),
        ) {
            val name = message.senderName.orEmpty()
            if (name.isNotEmpty()) {
                Text(
                    text = name,
                    style = MaterialTheme.typography.labelLarge,
                    color = accent,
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

            message.media?.let { media ->
                if (media.visual) {
                    VisualMedia(media, onMedia)
                } else {
                    DocumentCard(media, onMedia)
                }
            }

            val text = message.text.orEmpty()
            if (text.isNotEmpty()) {
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodyLarge,
                    color = fg,
                    modifier = Modifier.padding(top = if (message.media != null) 6.dp else 0.dp),
                )
            }

            MetaLine(message, fg)
        }
    }
}

@Composable
private fun ServiceChip(text: String, modifier: Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.7f))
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
            .widthIn(max = 280.dp)
            .height(IntrinsicSize.Min)
            .clip(RoundedCornerShape(10.dp))
            .background(Color.Black.copy(alpha = 0.14f))
            .let { if (onClick != null) it.clickable(onClick = onClick) else it },
    ) {
        Box(Modifier
            .width(3.dp)
            .fillMaxHeight()
            .background(accent))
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

// Gambar, video, GIF, dan stiker: thumbnail dengan ukuran tetap sejak awal
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun VisualMedia(media: TdViewModel.MediaView, onMedia: (TdViewModel.MediaView, Boolean) -> Unit) {
    val boxW: Dp = if (media.kind == "STICKER") 140.dp else 240.dp
    val ratio = if (media.width > 0) media.height.toFloat() / media.width else 0.75f
    val boxH: Dp = (boxW * ratio).coerceIn(100.dp, 360.dp)

    val shownPath = media.thumbPath.orEmpty().ifEmpty {
        if (media.completed && media.mime.orEmpty().startsWith("image/")) media.path.orEmpty() else ""
    }
    val image by rememberSampledImage(shownPath.ifEmpty { null }, 480)

    Box(
        Modifier
            .size(boxW, boxH)
            .clip(RoundedCornerShape(12.dp))
            .background(Color.Black.copy(alpha = 0.25f))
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
                    contentScale = ContentScale.Crop,
                )
            }
        }
        if (media.playable) {
            Box(
                Modifier
                    .size(46.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.45f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(SallyIcons.Play, contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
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
                    .padding(8.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.Black.copy(alpha = 0.45f))
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
    }
}

// Kartu dokumen, audio, dan voice note: ikon berwarna sesuai jenis berkas
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DocumentCard(media: TdViewModel.MediaView, onMedia: (TdViewModel.MediaView, Boolean) -> Unit) {
    val name = media.name.orEmpty()
    val kind = media.kind.orEmpty()
    val accent = Color(MediaUi.colorFor(name, kind))
    val label = MediaUi.labelFor(name, kind)

    Row(
        Modifier
            .widthIn(min = 210.dp)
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
                .size(46.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(accent.copy(alpha = 0.22f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = SallyIcons.Document,
                contentDescription = null,
                tint = accent,
                modifier = Modifier
                    .size(26.dp)
                    .align(Alignment.TopCenter)
                    .padding(top = 3.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = accent,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 2.dp),
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = name,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurface,
            )
            val status = media.status.orEmpty()
            if (status.isNotEmpty()) {
                Text(
                    text = status,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

// Jam dan status kirim di pojok bawah bubble
@Composable
private fun MetaLine(message: TdViewModel.MessageItem, fg: Color) {
    val scheme = MaterialTheme.colorScheme
    val muted = fg.copy(alpha = 0.7f)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 2.dp),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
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
