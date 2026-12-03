package com.sally.gallery

import android.content.Context
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.provider.MediaStore
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

data class InfoRow(val label: String, val value: String)

private val IdLocale = Locale("id", "ID")
private val DateFormat = DateTimeFormatter.ofPattern("d MMMM yyyy, HH:mm", IdLocale)

private fun formatDate(millis: Long): String =
    DateFormat.format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()))

private fun formatSize(bytes: Long): String = when {
    bytes >= 1L shl 30 -> String.format(IdLocale, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
    bytes >= 1L shl 20 -> String.format(IdLocale, "%.2f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1L shl 10 -> String.format(IdLocale, "%.1f KB", bytes / 1024.0)
    else -> "$bytes B"
}

private fun formatResolution(w: Int, h: Int): String {
    val mp = w.toLong() * h / 1_000_000.0
    return if (mp >= 0.1) String.format(IdLocale, "%d × %d  (%.1f MP)", w, h, mp) else "$w × $h"
}

/** Metadata satu file: info dasar dari MediaStore, resolusi, serta EXIF (foto) atau info video. */
suspend fun loadInfo(context: Context, item: MediaItem): List<InfoRow> = withContext(Dispatchers.IO) {
    val rows = ArrayList<InfoRow>()
    val resolver = context.contentResolver
    rows += InfoRow("Nama", item.name)
    rows += InfoRow("Tipe", item.mime ?: item.name.substringAfterLast('.', "").uppercase(IdLocale))

    var size = 0L
    var added = 0L
    var modified = 0L
    runCatching {
        resolver.query(
            item.uri,
            arrayOf(
                MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.DATE_ADDED,
                MediaStore.MediaColumns.DATE_MODIFIED,
            ),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                size = cursor.getLong(0)
                added = cursor.getLong(1)
                modified = cursor.getLong(2)
            }
        }
    }
    if (size > 0L) rows += InfoRow("Ukuran", formatSize(size))
    rows += InfoRow("Tanggal", formatDate(item.dateMillis))
    if (modified > 0L) rows += InfoRow("Diubah", formatDate(modified * 1000L))
    if (added > 0L) rows += InfoRow("Ditambahkan", formatDate(added * 1000L))
    rows += InfoRow("Lokasi", item.folderPath.ifEmpty { "-" })

    if (item.kind == MediaKind.VIDEO) {
        videoInfo(context, item, rows)
    } else {
        imageInfo(context, item, rows)
    }
    rows
}

@Suppress("DEPRECATION")
private fun imageInfo(context: Context, item: MediaItem, rows: MutableList<InfoRow>) {
    val resolver = context.contentResolver
    val exif = runCatching { resolver.openInputStream(item.uri)?.use { ExifInterface(it) } }.getOrNull()

    var w = 0
    var h = 0
    runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(item.uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        w = bounds.outWidth.coerceAtLeast(0)
        h = bounds.outHeight.coerceAtLeast(0)
    }
    if ((w <= 0 || h <= 0) && exif != null) {
        w = exif.getAttributeInt(ExifInterface.TAG_IMAGE_WIDTH, 0)
        h = exif.getAttributeInt(ExifInterface.TAG_IMAGE_LENGTH, 0)
    }
    if (w > 0 && h > 0) {
        val rotated = when (exif?.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90, ExifInterface.ORIENTATION_ROTATE_270 -> true
            else -> false
        }
        rows += InfoRow("Resolusi", if (rotated) formatResolution(h, w) else formatResolution(w, h))
    }
    if (exif == null) return

    val camera = listOfNotNull(
        exif.getAttribute(ExifInterface.TAG_MAKE)?.trim()?.takeIf { it.isNotEmpty() },
        exif.getAttribute(ExifInterface.TAG_MODEL)?.trim()?.takeIf { it.isNotEmpty() },
    ).joinToString(" ")
    if (camera.isNotEmpty()) rows += InfoRow("Kamera", camera)

    val fNumber = exif.getAttributeDouble(ExifInterface.TAG_F_NUMBER, 0.0)
    if (fNumber > 0.0) rows += InfoRow("Bukaan", String.format(IdLocale, "f/%.1f", fNumber))

    val exposure = exif.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0)
    if (exposure > 0.0) {
        rows += InfoRow(
            "Kecepatan rana",
            if (exposure < 1.0) "1/${(1.0 / exposure).roundToInt()} dtk" else String.format(IdLocale, "%.1f dtk", exposure),
        )
    }
    exif.getAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY)?.takeIf { it.isNotBlank() }
        ?.let { rows += InfoRow("ISO", it) }

    val focal = exif.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, 0.0)
    if (focal > 0.0) rows += InfoRow("Panjang fokus", String.format(IdLocale, "%.1f mm", focal))

    val latLong = FloatArray(2)
    if (exif.getLatLong(latLong)) {
        rows += InfoRow("Koordinat", String.format(Locale.ROOT, "%.5f, %.5f", latLong[0], latLong[1]))
    }
}

private fun videoInfo(context: Context, item: MediaItem, rows: MutableList<InfoRow>) {
    val retriever = MediaMetadataRetriever()
    try {
        retriever.setDataSource(context, item.uri)
        fun meta(key: Int) = retriever.extractMetadata(key)

        var w = meta(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
        var h = meta(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
        val rotation = meta(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        if (rotation == 90 || rotation == 270) {
            val t = w
            w = h
            h = t
        }
        if (w > 0 && h > 0) rows += InfoRow("Resolusi", formatResolution(w, h))
        meta(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.takeIf { it > 0L }
            ?.let { rows += InfoRow("Durasi", formatDuration(it)) }
        meta(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull()?.takeIf { it > 0L }
            ?.let { rows += InfoRow("Bitrate", String.format(IdLocale, "%.1f Mbps", it / 1_000_000.0)) }
        meta(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)?.toFloatOrNull()?.takeIf { it > 0f }
            ?.let { rows += InfoRow("Frame rate", String.format(IdLocale, "%.0f fps", it)) }
    } catch (e: Exception) {
        // Info dasar tetap ditampilkan.
    } finally {
        runCatching { retriever.release() }
    }
}

/** Panel info metadata yang naik dari bawah. */
@Composable
fun InfoSheet(item: MediaItem, visible: Boolean, onDismiss: () -> Unit) {
    val c = galleryColors
    val context = LocalContext.current
    DialogScaffold(visible = visible, onDismiss = onDismiss, sheet = true) {
        val rows by produceState<List<InfoRow>?>(null, item.id) { value = loadInfo(context, item) }
        Column(
            Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                .background(c.surface)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(top = 10.dp, bottom = 12.dp)
                .animateContentSize(),
        ) {
            Box(
                Modifier
                    .align(Alignment.CenterHorizontally)
                    .size(width = 36.dp, height = 4.dp)
                    .clip(RoundedCornerShape(50))
                    .background(c.chipPressed),
            )
            Box(Modifier.padding(start = 22.dp, top = 16.dp, bottom = 10.dp)) {
                BasicText(
                    text = "Info",
                    style = TextStyle(color = c.text, fontSize = 18.sp, fontWeight = FontWeight.Bold),
                )
            }
            val list = rows
            if (list == null) {
                BasicText(
                    text = "Memuat…",
                    modifier = Modifier.padding(start = 22.dp, top = 4.dp, bottom = 16.dp),
                    style = TextStyle(color = c.textMuted, fontSize = 14.sp),
                )
            } else {
                Column(
                    Modifier
                        .heightIn(max = 460.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 22.dp),
                ) {
                    list.forEach { row ->
                        BasicText(row.label, style = TextStyle(color = c.textMuted, fontSize = 12.sp))
                        BasicText(
                            row.value,
                            style = TextStyle(color = c.text, fontSize = 15.sp, lineHeight = 20.sp),
                        )
                        Spacer(Modifier.height(12.dp))
                    }
                }
            }
        }
    }
}
