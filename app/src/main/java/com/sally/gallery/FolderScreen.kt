package com.sally.gallery

import androidx.compose.ui.unit.toSize
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.geometry.Rect
import androidx.compose.runtime.remember
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sally.glass.LocalBackdrop
import com.sally.glass.backdropSource
import com.sally.glass.rememberBackdropState

/** Grid semua folder: sampul, nama folder, dan jumlah item. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FolderScreen(
    folders: List<MediaFolder>,
    loading: Boolean,
    error: String?,
    gridState: LazyGridState,
    onOpen: (MediaFolder, Rect) -> Unit,
    onRetry: () -> Unit,
    bottomBar: @Composable BoxScope.() -> Unit,
) {
    val c = galleryColors
    val metrics = uiMetrics()
    val top = WindowInsets.statusBarsIgnoringVisibility.asPaddingValues().calculateTopPadding() +
        metrics.toolbarHeight + 4.dp
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + TabBarSpace
    val backdrop = rememberBackdropState()

    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().backdropSource(backdrop).background(c.background)) {
            if (folders.isEmpty()) {
                Column(
                    Modifier.align(Alignment.Center).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    BasicText(
                        text = when {
                            loading -> "Memuat…"
                            error != null -> "Gagal memuat media\n$error"
                            else -> "Tidak ada folder"
                        },
                        style = TextStyle(color = c.textMuted, fontSize = 15.sp),
                    )
                    if (!loading && error != null) GButton(text = "Coba lagi", onClick = onRetry)
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(metrics.columns),
                    state = gridState,
                    modifier = Modifier.fillMaxSize().sideInsetsPadding(),
                    contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = top, bottom = bottom),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    items(folders, key = { it.path }) { folder ->
                        FolderCell(folder, onClick = { cover -> onOpen(folder, cover) })
                    }
                }
            }
        }

        CompositionLocalProvider(LocalBackdrop provides backdrop) {
            Toolbar(
                title = "Folder",
                subtitle = if (loading) "Memuat…" else "${folders.size} folder",
                modifier = Modifier.align(Alignment.TopStart),
            )
            bottomBar()
        }
    }
}

@Composable
private fun FolderCell(folder: MediaFolder, onClick: (cover: Rect) -> Unit) {
    val c = galleryColors
    val cover = remember { CoverBounds() }
    Column(Modifier.clickable(onClick = { onClick(cover.rect) }, indication = null, interactionSource = null)) {
        FolderCover(
            folder.media.first(),
            Modifier.onGloballyPositioned { cover.coordinates = it },
        )
        BasicText(
            text = folder.name,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp, start = 2.dp, end = 2.dp),
            style = TextStyle(color = c.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
        )
        BasicText(
            text = "${folder.media.size} item",
            modifier = Modifier.padding(start = 2.dp),
            style = TextStyle(color = c.textMuted, fontSize = 11.sp),
        )
    }
}

/** Posisi sampul di layar; dihitung saat diketuk, supaya ikut transformasi layer (animasi pindah tab). */
private class CoverBounds {
    var coordinates: LayoutCoordinates? = null
    val rect: Rect
        get() = coordinates?.takeIf { it.isAttached }
            ?.let { Rect(it.positionInRoot(), it.size.toSize()) } ?: Rect.Zero
}
