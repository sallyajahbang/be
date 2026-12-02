package com.sally.gallery

import android.graphics.Bitmap
import android.os.Build
import android.util.LruCache
import android.util.Size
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
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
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
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Thumbnail size in px. Small = less memory and smoother scrolling. */
private const val THUMB_PX = 240

/** Memory cache for system thumbnails, so scrolling back up doesn't reload them. */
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
    loader: ImageLoader,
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
                    Thumb(item = item, loader = loader, onClick = { onOpen(index) })
                }
            }
        }
    }
}

@Composable
private fun Thumb(item: MediaItem, loader: ImageLoader, onClick: () -> Unit) {
    val c = galleryColors

    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .background(c.surface)
            .clickable(onClick = onClick),
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            SystemThumb(item)
        } else {
            CoilThumb(item, loader)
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

/**
 * Android 10+: the system generates and caches small thumbnails for images, GIFs,
 * videos and many RAW files. This is much faster than decoding in-app, and GIFs
 * show as a still frame, so the grid doesn't animate dozens of GIFs at once.
 */
@Composable
private fun SystemThumb(item: MediaItem) {
    val context = LocalContext.current
    val bitmap: ImageBitmap? by produceState<ImageBitmap?>(initialValue = null, key1 = item.uri) {
        val key = item.uri.toString()
        value = withContext(Dispatchers.IO) {
            ThumbCache.get(key) ?: runCatching {
                context.contentResolver.loadThumbnail(item.uri, Size(THUMB_PX, THUMB_PX), null)
            }.getOrNull()?.also { ThumbCache.put(key, it) }
        }?.asImageBitmap()
    }

    bitmap?.let { bm ->
        Image(
            bitmap = bm,
            contentDescription = item.name,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

/** Android 9 and below: fall back to Coil. */
@Composable
private fun CoilThumb(item: MediaItem, loader: ImageLoader) {
    val context = LocalContext.current
    val request = remember(item.uri) {
        ImageRequest.Builder(context)
            .data(item.uri)
            .size(THUMB_PX)
            .bitmapConfig(Bitmap.Config.RGB_565)
            .build()
    }
    AsyncImage(
        model = request,
        imageLoader = loader,
        contentDescription = item.name,
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize(),
    )
}
