package com.sally.gallery

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Ukuran sisi terpanjang thumbnail dalam px. Makin kecil makin ringan dan halus saat scroll. */
private const val THUMB_PX = 200

/** Cache thumbnail di memori supaya scroll balik ke atas tidak memuat ulang. */
private object ThumbCache {
    private val cache = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 8 / 1024).toInt(),
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }

    fun get(key: String): Bitmap? = cache.get(key)
    fun put(key: String, bitmap: Bitmap) {
        cache.put(key, bitmap)
    }
}

private sealed class ThumbState {
    data object Loading : ThumbState()
    class Ready(val bitmap: ImageBitmap) : ThumbState()
    data object Failed : ThumbState()
}

@Composable
fun PermissionScreen(onRequest: () -> Unit) {
    val c = galleryColors
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            BasicText(
                text = "Gallery butuh izin akses media",
                style = TextStyle(color = c.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold),
            )
            Spacer(Modifier.height(16.dp))
            BasicText(
                text = "Izinkan",
                modifier = Modifier
                    .clickable(onClick = onRequest)
                    .background(c.accent)
                    .padding(horizontal = 24.dp, vertical = 12.dp),
                style = TextStyle(color = Color.Black, fontSize = 16.sp, fontWeight = FontWeight.Bold),
            )
        }
    }
}

@Composable
fun GalleryScreen(
    items: List<MediaItem>,
    loading: Boolean,
    gridState: LazyGridState,
    onOpen: (Int) -> Unit,
    onRefresh: () -> Unit,
) {
    val c = galleryColors
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(c.surface)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicText(
                text = "Gallery · ${items.size} item",
                modifier = Modifier.weight(1f),
                style = TextStyle(color = c.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold),
            )
            BasicText(
                text = if (loading) "Memuat…" else "Muat ulang",
                modifier = Modifier
                    .clickable(enabled = !loading, onClick = onRefresh)
                    .padding(8.dp),
                style = TextStyle(color = c.accent, fontSize = 14.sp),
            )
        }

        if (items.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                BasicText(
                    text = if (loading) "Memuat…" else "Tidak ada media",
                    style = TextStyle(color = c.textMuted, fontSize = 15.sp),
                )
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                state = gridState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(2.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                itemsIndexed(
                    items,
                    key = { _, item -> item.id },
                    contentType = { _, item -> item.kind },
                ) { index, item ->
                    Thumb(item = item, onClick = { onOpen(index) })
                }
            }
        }
    }
}

@Composable
private fun Thumb(item: MediaItem, onClick: () -> Unit) {
    val c = galleryColors
    val context = LocalContext.current
    val state by produceState<ThumbState>(ThumbState.Loading, item.uri) {
        value = withContext(Dispatchers.IO) {
            loadThumb(context, item)?.let { ThumbState.Ready(it.asImageBitmap()) } ?: ThumbState.Failed
        }
    }

    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .background(c.surface)
            .clickable(onClick = onClick),
    ) {
        when (val s = state) {
            is ThumbState.Ready -> Image(
                bitmap = s.bitmap,
                contentDescription = item.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            is ThumbState.Failed -> BasicText(
                text = item.kind.label() ?: "IMG",
                modifier = Modifier.align(Alignment.Center),
                style = TextStyle(color = c.textMuted, fontSize = 14.sp, fontWeight = FontWeight.Bold),
            )
            ThumbState.Loading -> Unit
        }

        item.kind.label()?.let { label ->
            Box(
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(4.dp)
                    .background(Color(0xCC000000))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                BasicText(
                    text = label,
                    style = TextStyle(color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold),
                )
            }
        }
    }
}

/** Mengembalikan thumbnail statis (frame pertama untuk GIF), atau null kalau gagal. */
private fun loadThumb(context: Context, item: MediaItem): Bitmap? {
    val key = item.uri.toString()
    ThumbCache.get(key)?.let { return it }

    val bitmap = if (item.kind == MediaKind.VIDEO) {
        videoThumb(context, item.uri)
    } else {
        imageThumb(context, item.uri)
    }
    if (bitmap != null) ThumbCache.put(key, bitmap)
    return bitmap
}

/** Gambar, GIF (frame pertama), dan RAW yang bisa dibaca BitmapFactory. Di-decode dengan sample size supaya kecil. */
private fun imageThumb(context: Context, uri: Uri): Bitmap? {
    return try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (bounds.outWidth / (sample * 2) >= THUMB_PX && bounds.outHeight / (sample * 2) >= THUMB_PX) {
            sample *= 2
        }

        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
    } catch (e: Exception) {
        null
    }
}

/** Frame pertama video, sudah di-scale ke ukuran thumbnail. */
private fun videoThumb(context: Context, uri: Uri): Bitmap? {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(context, uri)
        val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
        val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0

        if (w > 0 && h > 0 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            val scale = THUMB_PX.toFloat() / maxOf(w, h)
            retriever.getScaledFrameAtTime(
                0L,
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                (w * scale).toInt().coerceAtLeast(1),
                (h * scale).toInt().coerceAtLeast(1),
            )
        } else {
            retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        }
    } catch (e: Exception) {
        null
    } finally {
        retriever.release()
    }
}
