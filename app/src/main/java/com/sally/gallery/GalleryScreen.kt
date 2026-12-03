package com.sally.gallery

import androidx.compose.ui.zIndex
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.LinearEasing
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.BoxScope
import com.sally.glass.rememberBackdropState
import com.sally.glass.backdropSource
import com.sally.glass.LocalBackdrop
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** Jeda sebelum thumbnail yang belum ada di cache mulai di-decode. Item yang keburu lewat dari layar dibatalkan. */
private const val DECODE_DELAY_MS = 100L

private const val SPREAD_MS = 650
private const val COLLAPSE_MS = 420

/**
 * Menghitung posisi sel grid di koordinat layar (root), untuk animasi transisi.
 * Dibaca dari layoutInfo saja, jadi tidak ada callback posisi per item saat scroll.
 * Semua index di sini adalah index grid (sudah termasuk header tanggal).
 */
class GridGeometry(private val state: LazyGridState) {
    /**
     * Pojok kiri atas grid di koordinat root. Dihitung saat dibaca (bukan disimpan), supaya ikut
     * transformasi layer seperti animasi pindah tab yang tidak memicu layout ulang.
     */
    var coordinates: LayoutCoordinates? = null
    val origin: Offset
        get() = coordinates?.takeIf { it.isAttached }?.positionInRoot() ?: Offset.Zero

    /** Tinggi area yang tertutup toolbar (atas) dan navigation bar (bawah), dalam px. */
    var topInset: Int = 0
    var bottomInset: Int = 0

    fun cellRect(index: Int, fullyVisible: Boolean = false): Rect? {
        val layout = state.layoutInfo
        val info = layout.visibleItemsInfo.firstOrNull { it.index == index } ?: return null
        val top = info.offset.y
        val bottom = top + info.size.height
        if (fullyVisible && (top < topInset || bottom > layout.viewportSize.height - bottomInset)) return null
        val o = origin
        val left = o.x + info.offset.x
        return Rect(left, o.y + top, left + info.size.width, o.y + bottom)
    }

    /** Rect sel untuk index; kalau belum terlihat penuh, grid di-scroll dulu ke sana. */
    suspend fun revealRect(index: Int): Rect? {
        cellRect(index, fullyVisible = true)?.let { return it }
        // Offset negatif: sel berhenti tepat di bawah toolbar, bukan tertutup toolbar.
        state.scrollToItem(index, -topInset)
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
    Box(Modifier.fillMaxSize().sideInsetsPadding().padding(24.dp), contentAlignment = Alignment.Center) {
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GalleryScreen(
    data: GalleryData,
    loading: Boolean,
    error: String?,
    partialAccess: Boolean,
    rawMissing: Boolean,
    onRawAccess: () -> Unit,
    gridState: LazyGridState,
    geometry: GridGeometry,
    onOpen: (Int) -> Unit,
    onRefresh: () -> Unit,
    onSelectMore: () -> Unit,
    selection: SelectionState? = null,
    onLongPress: (Int) -> Unit = {},
    onSelectAll: () -> Unit = {},
    onClearSelection: () -> Unit = {},
    title: String = "Gallery",
    onBack: (() -> Unit)? = null,
    bottomBar: @Composable BoxScope.() -> Unit = {},
    spread: FolderSpread? = null,
    onSpreadDone: () -> Unit = {},
) {
    val c = galleryColors
    val currentOnOpen by rememberUpdatedState(onOpen)
    val currentOnLongPress by rememberUpdatedState(onLongPress)
    val statusTop = WindowInsets.statusBarsIgnoringVisibility.asPaddingValues().calculateTopPadding()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val entries = data.entries
    val density = LocalDensity.current
    val metrics = uiMetrics()
    val topInsetDp = statusTop + metrics.toolbarHeight + 2.dp
    val bottomInsetDp = navBottom + TabBarSpace
    SideEffect {
        geometry.topInset = with(density) { topInsetDp.roundToPx() }
        geometry.bottomInset = with(density) { bottomInsetDp.roundToPx() }
    }

    val backdrop = rememberBackdropState()
    // Selama animasi folder, isi di belakang tombol toolbar berubah terus; blur software dibekukan.
    val spreading = spread != null
    DisposableEffect(spreading) {
        if (spreading) backdrop.pause()
        onDispose { if (spreading) backdrop.resume() }
    }
    val currentOnSpreadDone by rememberUpdatedState(onSpreadDone)

    LaunchedEffect(spread) {
        if (spread != null) {
            if (spread.closing) {
                spread.progress.animateTo(0f, tween(COLLAPSE_MS, easing = LinearEasing))
            } else {
                spread.progress.animateTo(1f, tween(SPREAD_MS, easing = LinearEasing))
            }
            currentOnSpreadDone()
        }
    }

    Box(Modifier.fillMaxSize()) {
        // Sumber blur untuk tombol di toolbar.
        Box(Modifier.fillMaxSize().backdropSource(backdrop).background(c.background)) {
            if (data.media.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(
                        Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        BasicText(
                            text = when {
                                loading -> "Memuat…"
                                error != null -> "Gagal memuat media\n$error"
                                else -> "Tidak ada media"
                            },
                            style = TextStyle(color = c.textMuted, fontSize = 15.sp, textAlign = TextAlign.Center),
                        )
                        if (!loading && error != null) {
                            Spacer(Modifier.height(16.dp))
                            GButton(text = "Coba lagi", onClick = onRefresh)
                        }
                    }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(metrics.columns),
                    state = gridState,
                    modifier = Modifier
                        .fillMaxSize()
                        .sideInsetsPadding()
                        .onGloballyPositioned { geometry.coordinates = it }
                        // Satu detektor tap untuk seluruh grid, bukan satu handler per item.
                        .pointerInput(gridState) {
                            fun hitIndex(pos: Offset): Int? =
                                gridState.layoutInfo.visibleItemsInfo.firstOrNull { info ->
                                    pos.x >= info.offset.x && pos.x < info.offset.x + info.size.width &&
                                        pos.y >= info.offset.y && pos.y < info.offset.y + info.size.height
                                }?.index
                            detectTapGestures(
                                onTap = { pos -> hitIndex(pos)?.let { currentOnOpen(it) } },
                                onLongPress = { pos -> hitIndex(pos)?.let { currentOnLongPress(it) } },
                            )
                        },
                    // Tanpa contentPadding: ruang toolbar/navigation bar dibuat lewat item Inset di awal/akhir daftar.
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    items(
                        count = entries.size,
                        key = { index -> entries[index].key },
                        span = { index ->
                            GridItemSpan(if (entries[index] is GalleryEntry.Media) 1 else maxLineSpan)
                        },
                        contentType = { index -> entries[index].type },
                    ) { index ->
                        when (val entry = entries[index]) {
                            is GalleryEntry.Header -> Box(
                                if (spread != null) spread.fadeModifier() else Modifier.animateItem(),
                            ) {
                                DateHeader(entry.label, metrics)
                            }
                            is GalleryEntry.Media -> Box(
                                if (spread == null) {
                                    // Hapus / pindah: item memudar keluar dan sisanya bergeser mengisi tempatnya.
                                    Modifier.animateItem()
                                } else {
                                    // Foto yang lebih depan di sampul tetap di atas selama menyebar.
                                    Modifier
                                        .zIndex(-entry.mediaIndex.toFloat())
                                        .then(spread.cellModifier(entry.mediaIndex, index, gridState, geometry))
                                },
                            ) {
                                if (selection != null) {
                                    val id = entry.item.id
                                    val selected by remember(id, selection) { derivedStateOf { id in selection.ids } }
                                    val selecting by remember(selection) { derivedStateOf { selection.ids.isNotEmpty() } }
                                    SelectableBox(selected = selected, selecting = selecting, corner = 12.dp) {
                                        Thumb(entry.item)
                                    }
                                } else {
                                    Thumb(entry.item)
                                }
                            }
                            is GalleryEntry.Inset -> Spacer(
                                Modifier.height(if (entry.bottom) bottomInsetDp else topInsetDp),
                            )
                        }
                    }
                }
            }
        }

        // Animasi keluar folder: sampul muncul di tujuan, jadi ada yang "mendarat" walau foto pertama
        // sudah di-scroll keluar layar.
        if (spread != null && spread.closing) {
            data.media.firstOrNull()?.let { ClosingCover(it, spread) }
        }

        CompositionLocalProvider(LocalBackdrop provides backdrop) {
            SelectionAwareToolbar(
                title = title,
                subtitle = when {
                    loading -> "Memuat…"
                    error != null -> "Gagal memuat ulang"
                    partialAccess -> "${data.media.size} item · akses sebagian"
                    else -> "${data.media.size} item"
                },
                total = data.media.size,
                selectedCount = { selection?.ids?.size ?: 0 },
                onBack = onBack,
                onSelectAll = onSelectAll,
                onClearSelection = onClearSelection,
                modifier = Modifier.align(Alignment.TopStart),
            ) {
                if (partialAccess) {
                    GButton(text = "Pilih foto", onClick = onSelectMore)
                    Spacer(Modifier.width(8.dp))
                }
                if (rawMissing) {
                    GButton(text = "Akses RAW", onClick = onRawAccess)
                }
            }
            bottomBar()
        }
    }
}

/** Sampul yang memudar masuk di posisi sampul pada daftar folder selama animasi keluar. */
@Composable
private fun ClosingCover(item: MediaItem, spread: FolderSpread) {
    val density = LocalDensity.current
    val o = spread.origin
    Box(
        Modifier
            .offset { IntOffset(o.left.roundToInt(), o.top.roundToInt()) }
            .size(with(density) { o.width.toDp() }, with(density) { o.height.toDp() })
            .graphicsLayer { alpha = ((0.45f - spread.progress.value) / 0.35f).coerceIn(0f, 1f) }
            .clip(RoundedCornerShape(16.dp)),
    ) {
        Thumb(item, showBadge = false)
    }
}

/** Toolbar: gelap di area status bar, memudar jadi transparan ke bawah. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Toolbar(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    backIcon: GIcon = GIcon.Back,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val c = galleryColors
    val metrics = uiMetrics()
    // Callback terakhir disimpan supaya tombol tetap berfungsi selama animasi keluarnya.
    val lastBack = remember { arrayOfNulls<() -> Unit>(1) }
    if (onBack != null) lastBack[0] = onBack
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
                .windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility)
                .sideInsetsPadding()
                .height(metrics.toolbarHeight)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AnimatedVisibility(
                visible = onBack != null,
                enter = fadeIn() + expandHorizontally(expandFrom = Alignment.Start),
                exit = fadeOut() + shrinkHorizontally(shrinkTowards = Alignment.Start),
            ) {
                Row {
                    Crossfade(targetState = backIcon, label = "backIcon") { icon ->
                        GIconButton(icon = icon, onClick = { lastBack[0]?.invoke() })
                    }
                    Spacer(Modifier.width(12.dp))
                }
            }
            AnimatedContent(
                targetState = title to subtitle,
                modifier = Modifier.weight(1f),
                transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(100)) },
                label = "toolbarTitle",
            ) { (titleText, subtitleText) ->
                Column {
                    BasicText(
                        text = titleText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = TextStyle(color = c.text, fontSize = 20.sp, fontWeight = FontWeight.Bold),
                    )
                    BasicText(
                        text = subtitleText,
                        style = TextStyle(color = c.textMuted, fontSize = 12.sp),
                    )
                }
            }
            actions()
        }
        Spacer(Modifier.height(metrics.toolbarFade))
    }
}

/**
 * Toolbar yang ikut berubah saat multi-select: "N dipilih", tombol tutup, dan tombol "Semua".
 * Jumlah dibaca di sini saja, jadi mengetuk item tidak menyusun ulang seluruh layar.
 */
@Composable
private fun SelectionAwareToolbar(
    title: String,
    subtitle: String,
    total: Int,
    selectedCount: () -> Int,
    onBack: (() -> Unit)?,
    onSelectAll: () -> Unit,
    onClearSelection: () -> Unit,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit,
) {
    val count = selectedCount()
    val selecting = count > 0
    Toolbar(
        title = if (selecting) "$count dipilih" else title,
        subtitle = if (selecting) "dari $total item" else subtitle,
        onBack = if (selecting) onClearSelection else onBack,
        backIcon = if (selecting) GIcon.Close else GIcon.Back,
        modifier = modifier,
    ) {
        if (selecting) {
            if (count < total) GButton(text = "Semua", onClick = onSelectAll)
        } else {
            actions()
        }
    }
}

@Composable
private fun DateHeader(label: String, metrics: UiMetrics) {
    val c = galleryColors
    BasicText(
        text = label,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, top = metrics.headerTop, bottom = metrics.headerBottom),
        style = TextStyle(color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
    )
}

@Composable
fun Thumb(item: MediaItem, showBadge: Boolean = true) {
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

        if (showBadge && state !is ThumbState.Loading) {
            val duration = (state as? ThumbState.Ready)?.durationMs ?: 0L
            MediaBadge(kind = item.kind, durationMs = duration)
        }
    }
}
