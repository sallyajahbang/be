package com.sally.gallery

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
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

/**
 * Menghitung posisi sel grid di koordinat layar (root), untuk animasi transisi.
 * Dibaca dari layoutInfo saja, jadi tidak ada callback posisi per item saat scroll.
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
    class Ready(val bitmap: ImageBitmap) : ThumbState()
    data object Failed : ThumbState()
}

private fun initialThumbState(item: MediaItem): ThumbState {
    val cached = Thumbs.peek(item)
    return when {
        cached != null -> ThumbState.Ready(cached.asImageBitmap())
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
    geometry: GridGeometry,
    onOpen: (Int) -> Unit,
    onRefresh: () -> Unit,
) {
    val c = galleryColors
    val currentOnOpen by rememberUpdatedState(onOpen)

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
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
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
                contentPadding = PaddingValues(2.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                gridItems(
                    items,
                    key = { item -> item.id },
                    contentType = { item -> item.kind },
                ) { item ->
                    Thumb(item)
                }
            }
        }
    }
}

@Composable
private fun Thumb(item: MediaItem) {
    val c = galleryColors
    val context = LocalContext.current

    // Nilai awal diambil sinkron dari cache, jadi scroll balik tidak berkedip dan tidak memulai decode.
    val state by produceState(initialThumbState(item), item.uri) {
        if (value is ThumbState.Loading) {
            value = Thumbs.load(context, item)?.let { ThumbState.Ready(it.asImageBitmap()) }
                ?: ThumbState.Failed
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
