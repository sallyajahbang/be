package com.sally.gallery

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

private val ToolbarHeight = 56.dp

/** Jeda sebelum thumbnail yang belum ada di cache mulai di-decode. Item yang keburu lewat dari layar dibatalkan. */
private const val DECODE_DELAY_MS = 100L

/**
 * Menghitung posisi sel grid di koordinat layar (root), untuk animasi transisi.
 * Dibaca dari layoutInfo saja, jadi tidak ada callback posisi per item saat scroll.
 * Semua index di sini adalah index grid (sudah termasuk header tanggal).
 */
class GridGeometry(private val state: LazyGridState) {
    /** Pojok kiri atas grid di koordinat root. */
    var origin: Offset = Offset.Zero

    fun cellRect(index: Int, fullyVisible: Boolean = false): Rect? {
        val layout = state.layoutInfo
        val info = layout.visibleItemsInfo.firstOrNull { it.index == index } ?: return null
        val top = info.offset.y
        val bottom = top + info.size.height
        if (fullyVisible && (top < 0 || bottom > layout.viewportSize.height)) return null
        val left = origin.x + info.offset.x
        return Rect(left, origin.y + top, left + info.size.width, origin.y + bottom)
    }

    /** Rect sel untuk index; kalau belum terlihat penuh, grid di-scroll dulu ke sana. */
    suspend fun revealRect(index: Int): Rect? {
        cellRect(index, fullyVisible = true)?.let { return it }
        state.scrollToItem(index)
        return cellRect(index)
    }
}

private sealed class ThumbState {
    data object Loading : ThumbState()
    class Ready(val bitmap: ImageBitmap, val durationMs: Long) : ThumbState()
    data object Failed : ThumbState()
}

private fun initialThumbState(item: MediaItem): ThumbState {
    val cached = Thumbs.peek(item)
    return when {
        cached != null -> ThumbState.Ready(cached.asImageBitmap(), Thumbs.durationOf(item))
        Thumbs.hasFailed(item) -> ThumbState.Failed
        else -> ThumbState.Loading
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
            Spacer(Modifier.height(20.dp))
            GButton(text = "Izinkan", onClick = onRequest)
        }
    }
}

@Composable
fun GalleryScreen(
    data: GalleryData,
    loading: Boolean,
    gridState: LazyGridState,
    geometry: GridGeometry,
    onOpen: (Int) -> Unit,
    onRefresh: () -> Unit,
) {
    val c = galleryColors
    val currentOnOpen by rememberUpdatedState(onOpen)
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val entries = data.entries

    Box(Modifier.fillMaxSize()) {
        if (entries.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                BasicText(
                    text = if (loading) "Memuat…" else "Tidak ada media",
                    style = TextStyle(color = c.textMuted, fontSize = 15.sp),
                )
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                state = gridState,
                modifier = Modifier
                    .fillMaxSize()
                    .onGloballyPositioned { geometry.origin = it.positionInRoot() }
                    // Satu detektor tap untuk seluruh grid, bukan satu handler per item.
                    .pointerInput(gridState) {
                        detectTapGestures(
                            onTap = { pos ->
                                val hit = gridState.layoutInfo.visibleItemsInfo.firstOrNull { info ->
                                    pos.x >= info.offset.x && pos.x < info.offset.x + info.size.width &&
                                        pos.y >= info.offset.y && pos.y < info.offset.y + info.size.height
                                }
                                if (hit != null) currentOnOpen(hit.index)
                            },
                        )
                    },
                // Konten bisa scroll sampai ke bawah toolbar (yang transparan di bawahnya).
                contentPadding = PaddingValues(
                    start = 2.dp,
                    end = 2.dp,
                    top = statusTop + ToolbarHeight + 2.dp,
                    bottom = navBottom + 2.dp,
                ),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(
                    count = entries.size,
                    key = { index -> entries[index].key },
                    span = { index ->
                        GridItemSpan(if (entries[index] is GalleryEntry.Header) maxLineSpan else 1)
                    },
                    contentType = { index -> entries[index].type },
                ) { index ->
                    when (val entry = entries[index]) {
                        is GalleryEntry.Header -> DateHeader(entry.label)
                        is GalleryEntry.Media -> Thumb(entry.item)
                    }
                }
            }
        }

        Toolbar(
            count = data.media.size,
            loading = loading,
            onRefresh = onRefresh,
            modifier = Modifier.align(Alignment.TopStart),
        )
    }
}

/** Toolbar: gelap di area status bar, memudar jadi transparan ke bawah. */
@Composable
private fun Toolbar(
    count: Int,
    loading: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = galleryColors
    Column(
        modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xF2000000), Color(0x99000000), Color.Transparent),
                ),
            ),
    ) {
        Row(
            Modifier
                .statusBarsPadding()
                .height(ToolbarHeight)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                BasicText(
                    text = "Gallery",
                    style = TextStyle(color = c.text, fontSize = 20.sp, fontWeight = FontWeight.Bold),
                )
                BasicText(
                    text = if (loading) "Memuat…" else "$count item",
                    style = TextStyle(color = c.textMuted, fontSize = 12.sp),
                )
            }
            GIconButton(icon = GIcon.Refresh, onClick = onRefresh, enabled = !loading)
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun DateHeader(label: String) {
    val c = galleryColors
    BasicText(
        text = label,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, top = 18.dp, bottom = 8.dp),
        style = TextStyle(color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
    )
}

@Composable
private fun Thumb(item: MediaItem) {
    val c = galleryColors
    val context = LocalContext.current

    // Nilai awal diambil sinkron dari cache, jadi scroll balik tidak berkedip dan tidak memulai decode.
    val state by produceState(initialThumbState(item), item.uri) {
        if (value is ThumbState.Loading) {
            // Selama item ini masih lewat cepat (fling), coroutine dibatalkan di sini dan tidak ada decode.
            delay(DECODE_DELAY_MS)
            val bitmap = Thumbs.load(context, item)
            value = if (bitmap != null) {
                ThumbState.Ready(bitmap.asImageBitmap(), Thumbs.durationOf(item))
            } else {
                ThumbState.Failed
            }
        }
    }

    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .background(c.surface),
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

        if (state !is ThumbState.Loading) {
            val duration = (state as? ThumbState.Ready)?.durationMs ?: 0L
            MediaBadge(kind = item.kind, durationMs = duration)
        }
    }
}
