package com.sally.gallery

import com.sally.glass.BackdropSurface
import com.sally.glass.BackdropState
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import android.graphics.Bitmap
import com.sally.glass.rememberBackdropState
import com.sally.glass.backdropSource
import com.sally.glass.LocalBackdrop
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowCompat
import androidx.compose.ui.platform.LocalView
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import android.view.TextureView
import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import coil.request.ImageRequest
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

private const val OPEN_MS = 340
private const val CLOSE_MS = 300
private const val MAX_ZOOM = 5f
private const val DOUBLE_TAP_ZOOM = 2.5f

// Mulai cepat, mendarat pelan.
private val OpenEasing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
private val CloseEasing = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)

private fun mix(a: Float, b: Float, t: Float): Float = a + (b - a) * t

/** Rect gambar yang di-"fit" ke area w x h, di tengah. */
private fun fitRect(w: Float, h: Float, aspect: Float): Rect {
    val fw: Float
    val fh: Float
    if (w / h > aspect) {
        fh = h
        fw = h * aspect
    } else {
        fw = w
        fh = w / aspect
    }
    return Rect((w - fw) / 2f, (h - fh) / 2f, (w + fw) / 2f, (h + fh) / 2f)
}

/** Batas geser (px) di tiap sumbu pada zoom tertentu, supaya tepi gambar tidak lepas dari layar. */
private fun panBounds(zoom: Float, w: Float, h: Float, aspect: Float?): Pair<Float, Float> {
    val fit = fitRect(w, h, aspect ?: (w / h))
    return max(0f, (fit.width * zoom - w) / 2f) to max(0f, (fit.height * zoom - h) / 2f)
}

private fun thumbAspect(item: MediaItem): Float? =
    Thumbs.peek(item)?.takeIf { it.height > 0 }?.let { it.width.toFloat() / it.height }

/**
 * Transformasi halaman yang sedang dilihat. Dibaca di fase draw (graphicsLayer),
 * jadi menggeser/zoom tidak memicu recomposition.
 */
@Stable
private class PageTransform {
    // Zoom dan geser (pinch / double tap).
    var zoom by mutableFloatStateOf(1f)
    var panX by mutableFloatStateOf(0f)
    var panY by mutableFloatStateOf(0f)

    // Geser ke bawah untuk menutup.
    var dragX by mutableFloatStateOf(0f)
    var dragY by mutableFloatStateOf(0f)
    var dragScale by mutableFloatStateOf(1f)

    /** 1 = latar hitam penuh; mengecil saat ditarik ke bawah. */
    var backdrop by mutableFloatStateOf(1f)
    var dragging by mutableStateOf(false)

    val scale: Float get() = zoom * dragScale
    val translationX: Float get() = panX + dragX
    val translationY: Float get() = panY + dragY

    fun reset() {
        zoom = 1f
        panX = 0f
        panY = 0f
        dragX = 0f
        dragY = 0f
        dragScale = 1f
        backdrop = 1f
        dragging = false
    }
}

/**
 * Viewer dengan:
 *  - transisi buka/tutup dari/ke sel grid;
 *  - ketuk sekali = sembunyikan/tampilkan toolbar;
 *  - ketuk dua kali = zoom / kembali; cubit 2 jari = zoom;
 *  - geser ke bawah = tutup, mengecil dari posisi jari terakhir ke sel grid.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun ViewerScreen(
    items: List<MediaItem>,
    startIndex: Int,
    startRect: Rect,
    loader: ImageLoader,
    resolveCellRect: suspend (Int) -> Rect?,
    onPageChanged: (index: Int, mediaId: Long) -> Unit,
    onClosed: () -> Unit,
    /** Minta persetujuan hapus (dialog sistem); true kalau file sudah terhapus. */
    onDelete: suspend (MediaItem) -> Boolean,
    /** Dipanggil setelah animasi hapus selesai, untuk mengeluarkan item dari daftar. */
    onDeleted: (MediaItem) -> Unit,
    onShare: (MediaItem) -> Unit,
    onWallpaper: (MediaItem) -> Unit,
) {
    val c = galleryColors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pagerState = rememberPagerState(initialPage = startIndex, pageCount = { items.size })
    val transform = remember { PageTransform() }

    // Saveable: setelah rotasi viewer langsung tampil, animasi buka tidak diulang.
    var opened by rememberSaveable { mutableStateOf(false) }
    // 0 = posisi sel grid, 1 = ukuran layar penuh.
    val progress = remember { Animatable(if (opened) 1f else 0f) }
    var cellRect by remember { mutableStateOf(startRect) }
    // Rect akhir animasi buka / rect awal animasi tutup. null = gambar "fit" di layar.
    var fullRect by remember { mutableStateOf<Rect?>(null) }
    var pagerVisible by remember { mutableStateOf(opened) }
    var closing by remember { mutableStateOf(false) }
    var barsVisible by rememberSaveable { mutableStateOf(true) }
    var rootSize by remember { mutableStateOf(IntSize.Zero) }
    var showInfo by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    // 0 = normal, 1 = halaman yang baru dihapus sudah menghilang.
    val vanish = remember { Animatable(0f) }
    val currentOnDelete by rememberUpdatedState(onDelete)
    val currentOnDeleted by rememberUpdatedState(onDeleted)
    val currentOnShare by rememberUpdatedState(onShare)
    val currentOnWallpaper by rememberUpdatedState(onWallpaper)
    // Player halaman aktif; kontrolnya digambar di luar backdrop supaya bisa memblur video.
    var video by remember { mutableStateOf<Pair<Long, VideoController>?>(null) }
    val backdrop = rememberBackdropState()

    StatusBarVisibility(visible = barsVisible || closing)

    LaunchedEffect(Unit) {
        if (!opened) {
            progress.animateTo(1f, tween(OPEN_MS, easing = OpenEasing))
            pagerVisible = true
            opened = true
        }
    }

    val currentItems by rememberUpdatedState(items)
    val currentOnPageChanged by rememberUpdatedState(onPageChanged)
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage }.collect { page ->
            currentItems.getOrNull(page)?.let { currentOnPageChanged(page, it.id) }
        }
    }

    // Pindah ke media lain: zoom/geser kembali normal.
    val currentId = items[pagerState.currentPage.coerceIn(0, items.lastIndex)].id
    LaunchedEffect(currentId) {
        transform.reset()
        // Setelah hapus: media berikutnya memudar masuk menggantikan yang menghilang.
        if (vanish.value > 0f) vanish.animateTo(0f, tween(240, easing = OpenEasing))
    }

    val startClose: () -> Unit = {
        if (!closing) {
            closing = true
            val w = rootSize.width.toFloat().coerceAtLeast(1f)
            val h = rootSize.height.toFloat().coerceAtLeast(1f)
            val page = pagerState.currentPage

            // Posisi & ukuran gambar saat ini di layar (sudah termasuk zoom / geser jari),
            // jadi animasi tutup mulai persis dari situ.
            val fit = fitRect(w, h, thumbAspect(items[page]) ?: (w / h))
            val s = transform.scale
            val cx = w / 2f
            val cy = h / 2f
            fullRect = Rect(
                left = cx + (fit.left - cx) * s + transform.translationX,
                top = cy + (fit.top - cy) * s + transform.translationY,
                right = cx + (fit.right - cx) * s + transform.translationX,
                bottom = cy + (fit.bottom - cy) * s + transform.translationY,
            )
            pagerVisible = false

            scope.launch {
                cellRect = resolveCellRect(page) ?: cellRect
                progress.animateTo(0f, tween(CLOSE_MS, easing = CloseEasing))
                onClosed()
            }
        }
    }
    BackHandler(enabled = !closing, onBack = startClose)

    val onDragDelta: (Float, Float) -> Unit = { dx, dy ->
        val h = rootSize.height.toFloat().coerceAtLeast(1f)
        transform.dragging = true
        transform.dragX += dx
        transform.dragY = (transform.dragY + dy).coerceAtLeast(0f)
        val p = (transform.dragY / (h * 0.45f)).coerceIn(0f, 1f)
        transform.dragScale = 1f - 0.45f * p
        transform.backdrop = 1f - 0.9f * p
    }
    val onDragEnd: (Float) -> Unit = { velocityY ->
        val h = rootSize.height.toFloat().coerceAtLeast(1f)
        if (transform.dragY > h * 0.12f || velocityY > 1400f) {
            startClose()
        } else {
            // Tidak cukup jauh: kembali ke posisi semula.
            scope.launch {
                val x0 = transform.dragX
                val y0 = transform.dragY
                val s0 = transform.dragScale
                val b0 = transform.backdrop
                animate(0f, 1f, animationSpec = tween(220, easing = FastOutSlowInEasing)) { t, _ ->
                    transform.dragX = mix(x0, 0f, t)
                    transform.dragY = mix(y0, 0f, t)
                    transform.dragScale = mix(s0, 1f, t)
                    transform.backdrop = mix(b0, 1f, t)
                }
                transform.dragging = false
            }
        }
    }

    // Geser antar halaman dimatikan saat zoom atau saat sedang ditarik ke bawah.
    val swipeEnabled by remember { derivedStateOf { transform.zoom <= 1.01f && !transform.dragging } }

    val barAlpha by animateFloatAsState(
        targetValue = if (pagerVisible && barsVisible && !transform.dragging) 1f else 0f,
        animationSpec = tween(180),
        label = "bar",
    )
    val current = items[pagerState.currentPage.coerceIn(0, items.lastIndex)]

    Box(
        Modifier
            .fillMaxSize()
            .onSizeChanged { rootSize = it }
            // Cegah tap tembus ke grid di bawah selama animasi.
            .pointerInput(Unit) { detectTapGestures(onTap = { }) },
    ) {
        Box(Modifier.fillMaxSize().backdropSource(backdrop)) {
            // Latar hitam: memudar mengikuti animasi buka/tutup dan tarikan ke bawah.
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = progress.value * transform.backdrop }
                    .background(Color.Black),
            )

            // Pager sudah dikomposisi sejak awal (gambar mulai dimuat), tapi baru terlihat setelah animasi buka selesai.
            HorizontalPager(
                state = pagerState,
                // Key per media: halaman yang dilihat tidak bergeser saat ada media baru/terhapus.
                key = { page -> items.getOrNull(page)?.id ?: -page.toLong() - 1 },
                userScrollEnabled = pagerVisible && swipeEnabled,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = if (pagerVisible) 1f else 0f },
            ) { page ->
                val item = items[page]
                val isCurrent = page == pagerState.currentPage
                val isVideo = item.kind == MediaKind.VIDEO

                PageFrame(
                    item = item,
                    isCurrent = isCurrent,
                    enabled = pagerVisible && !closing,
                    zoomEnabled = !isVideo,
                    transform = transform,
                    onTap = { barsVisible = !barsVisible },
                    onDragDelta = onDragDelta,
                    onDragEnd = onDragEnd,
                ) {
                  Box(
                    Modifier.fillMaxSize().graphicsLayer {
                        if (isCurrent) {
                            val v = vanish.value
                            alpha = 1f - v
                            val s = 1f - 0.12f * v
                            scaleX = s
                            scaleY = s
                        }
                    },
                  ) {
                    if (isVideo) {
                        // Video hanya diputar saat halaman aktif dan terlihat.
                        VideoPage(
                            item = item,
                            active = pagerVisible && isCurrent,
                            backdrop = backdrop,
                            // Halaman lama hanya boleh menghapus controller miliknya sendiri.
                            onController = { new ->
                                if (new != null) video = item.id to new
                                else if (video?.first == item.id) video = null
                            },
                        )
                    } else {
                        ImagePage(item = item, loader = loader)
                    }
                  }
                }
            }

            // Gambar transisi (thumbnail yang membesar / menyusut), digambar langsung tanpa layout ulang.
            if (!pagerVisible) {
                TransitionImage(
                    item = current,
                    progress = { progress.value },
                    cellRect = { cellRect },
                    fullRect = { fullRect },
                )
            }
        }

        CompositionLocalProvider(LocalBackdrop provides backdrop) {
            // Toolbar: gelap di area status bar, memudar jadi transparan ke bawah.
            if (barAlpha > 0f) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .graphicsLayer { alpha = barAlpha }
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
                            .height(uiMetrics().toolbarHeight)
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        GIconButton(icon = GIcon.Back, onClick = startClose)
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            BasicText(
                                text = current.name,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = TextStyle(color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
                            )
                            BasicText(
                                text = "${pagerState.currentPage + 1} / ${items.size}" +
                                    (current.kind.label()?.let { " · $it" } ?: ""),
                                style = TextStyle(color = c.textMuted, fontSize = 12.sp),
                            )
                        }
                        GIconButton(
                            icon = GIcon.Info,
                            onClick = { showInfo = true },
                        )
                    }
                    Spacer(Modifier.height(uiMetrics().toolbarFade))
                }
            }

            // Bawah: kontrol video (kalau video) lalu toolbar aksi. Naik turun bersama toolbar atas.
            if (barAlpha > 0f) {
                Column(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .graphicsLayer {
                            alpha = barAlpha
                            translationY = (1f - barAlpha) * 24.dp.toPx()
                        },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    val active = video
                    if (active != null && active.first == current.id) {
                        VideoControls(controller = active.second, withBottomInset = false)
                    }
                    ActionBar(
                        listOf(
                            BarAction(GIcon.Trash, "Hapus", enabled = !busy && !closing, danger = true) {
                                busy = true
                                scope.launch {
                                    try {
                                        val target = current
                                        if (currentOnDelete(target)) {
                                            vanish.animateTo(1f, tween(240, easing = CloseEasing))
                                            currentOnDeleted(target)
                                        }
                                    } finally {
                                        busy = false
                                    }
                                }
                            },
                            BarAction(GIcon.Share, "Bagikan", enabled = !busy) { currentOnShare(current) },
                            BarAction(
                                GIcon.Wallpaper,
                                "Wallpaper",
                                enabled = !busy && current.kind != MediaKind.VIDEO,
                            ) { currentOnWallpaper(current) },
                        ),
                    )
                }
            }
        }

        InfoSheet(item = current, visible = showInfo, onDismiss = { showInfo = false })
    }
}

private class AnimHolder {
    var job: Job? = null
}

private enum class GestureMode { Undecided, Pinch, Pan, Drag, Ignore }

/**
 * Satu halaman: menangani ketuk, ketuk dua kali, cubit, geser, dan tarik ke bawah,
 * lalu menerapkan hasilnya ke isi halaman lewat graphicsLayer.
 */
@Composable
private fun PageFrame(
    item: MediaItem,
    isCurrent: Boolean,
    enabled: Boolean,
    zoomEnabled: Boolean,
    transform: PageTransform,
    onTap: () -> Unit,
    onDragDelta: (Float, Float) -> Unit,
    onDragEnd: (Float) -> Unit,
    content: @Composable BoxScope.() -> Unit,
) {
    val scope = rememberCoroutineScope()
    val currentOnTap by rememberUpdatedState(onTap)
    val currentOnDragDelta by rememberUpdatedState(onDragDelta)
    val currentOnDragEnd by rememberUpdatedState(onDragEnd)
    val anim = remember { AnimHolder() }

    fun animateZoom(zoom1: Float, panX1: Float, panY1: Float) {
        anim.job?.cancel()
        anim.job = scope.launch {
            val z0 = transform.zoom
            val x0 = transform.panX
            val y0 = transform.panY
            animate(0f, 1f, animationSpec = tween(260, easing = FastOutSlowInEasing)) { t, _ ->
                transform.zoom = mix(z0, zoom1, t)
                transform.panX = mix(x0, panX1, t)
                transform.panY = mix(y0, panY1, t)
            }
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            // Ketuk 1x dan 2x. Dipasang lebih dulu (lebih luar) dari detektor gerakan di bawahnya.
            .pointerInput(isCurrent, enabled, zoomEnabled) {
                if (!isCurrent || !enabled) return@pointerInput
                val w = size.width.toFloat()
                val h = size.height.toFloat()
                val doubleTap: (Offset) -> Unit = { pos ->
                    if (transform.zoom > 1.05f) {
                        animateZoom(1f, 0f, 0f)
                    } else {
                        // Zoom ke titik yang diketuk: titik itu tetap di bawah jari.
                        val z = DOUBLE_TAP_ZOOM
                        val (bx, by) = panBounds(z, w, h, thumbAspect(item))
                        val ox = ((pos.x - w / 2f) * (1f - z)).coerceIn(-bx, bx)
                        val oy = ((pos.y - h / 2f) * (1f - z)).coerceIn(-by, by)
                        animateZoom(z, ox, oy)
                    }
                }
                detectTapGestures(
                    onTap = { currentOnTap() },
                    onDoubleTap = if (zoomEnabled) doubleTap else null,
                )
            }
            // Cubit, geser saat zoom, dan tarik ke bawah.
            .pointerInput(isCurrent, enabled, zoomEnabled) {
                if (!isCurrent || !enabled) return@pointerInput
                val w = size.width.toFloat()
                val h = size.height.toFloat()
                viewerGestures(
                    zoomEnabled = zoomEnabled,
                    isZoomed = { transform.zoom > 1.02f },
                    onPinchPan = { centroid, pan, zoomChange ->
                        anim.job?.cancel()
                        val old = transform.zoom
                        val new = (old * zoomChange).coerceIn(1f, MAX_ZOOM)
                        // Titik di bawah jari tetap di tempatnya saat zoom berubah.
                        val qx = centroid.x - w / 2f
                        val qy = centroid.y - h / 2f
                        val ratio = new / old
                        val (bx, by) = panBounds(new, w, h, thumbAspect(item))
                        transform.zoom = new
                        transform.panX = (qx - (qx - transform.panX) * ratio + pan.x).coerceIn(-bx, bx)
                        transform.panY = (qy - (qy - transform.panY) * ratio + pan.y).coerceIn(-by, by)
                    },
                    onTransformEnd = {
                        if (transform.zoom < 1.05f) animateZoom(1f, 0f, 0f)
                    },
                    onDragDelta = { dx, dy -> currentOnDragDelta(dx, dy) },
                    onDragEnd = { vy -> currentOnDragEnd(vy) },
                )
            }
            .graphicsLayer {
                if (isCurrent) {
                    val s = transform.scale
                    scaleX = s
                    scaleY = s
                    translationX = transform.translationX
                    translationY = transform.translationY
                }
            },
        content = content,
    )
}

/**
 * Deteksi gerakan khusus viewer.
 *  - 2 jari: cubit (zoom + geser). Selalu dikonsumsi.
 *  - 1 jari saat sudah zoom: geser gambar.
 *  - 1 jari saat tidak zoom: gerakan vertikal ke bawah = tarik untuk menutup (dikonsumsi);
 *    gerakan lain tidak dikonsumsi, jadi pager yang menanganinya (geser antar halaman).
 */
private suspend fun PointerInputScope.viewerGestures(
    zoomEnabled: Boolean,
    isZoomed: () -> Boolean,
    onPinchPan: (centroid: Offset, pan: Offset, zoomChange: Float) -> Unit,
    onTransformEnd: () -> Unit,
    onDragDelta: (dx: Float, dy: Float) -> Unit,
    onDragEnd: (velocityY: Float) -> Unit,
) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        val zoomedAtStart = isZoomed()
        var mode = GestureMode.Undecided
        var total = Offset.Zero
        val tracker = VelocityTracker()

        do {
            val event = awaitPointerEvent()
            val pressed = event.changes.count { it.pressed }
            val first = event.changes.firstOrNull { it.pressed } ?: event.changes.first()
            tracker.addPointerInputChange(first)

            if (zoomEnabled && pressed >= 2 && (mode == GestureMode.Undecided || mode == GestureMode.Pinch)) {
                mode = GestureMode.Pinch
                val zoom = event.calculateZoom()
                val pan = event.calculatePan()
                if (zoom != 1f || pan != Offset.Zero) {
                    onPinchPan(event.calculateCentroid(useCurrent = true), pan, zoom)
                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                }
            } else if (pressed >= 1) {
                val pan = first.positionChange()
                when (mode) {
                    GestureMode.Undecided -> {
                        total += pan
                        if (total.getDistance() > viewConfiguration.touchSlop) {
                            if (zoomedAtStart) {
                                mode = GestureMode.Pan
                                onPinchPan(first.position, total, 1f)
                                first.consume()
                            } else if (total.y > 0f && abs(total.y) > abs(total.x)) {
                                mode = GestureMode.Drag
                                onDragDelta(total.x, total.y)
                                first.consume()
                            } else {
                                // Horizontal / ke atas: biarkan pager.
                                mode = GestureMode.Ignore
                            }
                        }
                    }

                    GestureMode.Pan, GestureMode.Pinch -> {
                        onPinchPan(first.position, pan, 1f)
                        first.consume()
                    }

                    GestureMode.Drag -> {
                        onDragDelta(pan.x, pan.y)
                        first.consume()
                    }

                    GestureMode.Ignore -> Unit
                }
            }
        } while (event.changes.any { it.pressed })

        when (mode) {
            GestureMode.Pinch, GestureMode.Pan -> onTransformEnd()
            GestureMode.Drag -> onDragEnd(tracker.calculateVelocity().y)
            else -> Unit
        }
    }
}

/**
 * Thumbnail yang bergerak antara sel grid (crop persegi) dan rect layar penuh.
 * Digambar langsung di fase draw (crop tengah dihitung per frame), tanpa measure/layout
 * ulang tiap frame, jadi lebih halus dibanding mengubah ukuran composable.
 */
@Composable
private fun TransitionImage(
    item: MediaItem,
    progress: () -> Float,
    cellRect: () -> Rect,
    fullRect: () -> Rect?,
) {
    val c = galleryColors
    val bitmap = remember(item.uri) { Thumbs.peek(item)?.asImageBitmap() }
    val aspect = if (bitmap != null && bitmap.height > 0) bitmap.width.toFloat() / bitmap.height else 1f

    Canvas(Modifier.fillMaxSize()) {
        val to = fullRect() ?: fitRect(size.width, size.height, aspect)
        val from = cellRect()
        val p = progress()

        val left = mix(from.left, to.left, p)
        val top = mix(from.top, to.top, p)
        val w = mix(from.width, to.width, p)
        val h = mix(from.height, to.height, p)
        if (w < 1f || h < 1f) return@Canvas

        if (bitmap != null) {
            // Crop tengah: ambil bagian bitmap yang rasionya sama dengan kotak tujuan.
            val bw = bitmap.width
            val bh = bitmap.height
            val boxAspect = w / h
            val srcW: Int
            val srcH: Int
            if (bw.toFloat() / bh > boxAspect) {
                srcH = bh
                srcW = (bh * boxAspect).roundToInt().coerceIn(1, bw)
            } else {
                srcW = bw
                srcH = (bw / boxAspect).roundToInt().coerceIn(1, bh)
            }
            drawImage(
                image = bitmap,
                srcOffset = IntOffset((bw - srcW) / 2, (bh - srcH) / 2),
                srcSize = IntSize(srcW, srcH),
                dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
                dstSize = IntSize(w.roundToInt().coerceAtLeast(1), h.roundToInt().coerceAtLeast(1)),
                filterQuality = FilterQuality.Medium,
            )
        } else {
            drawRect(color = c.surface, topLeft = Offset(left, top), size = Size(w, h))
        }
    }
}

/**
 * Lapisan thumbnail (Fit) di bawah gambar asli. Posisinya sama persis dengan akhir animasi,
 * jadi saat file asli selesai dimuat, yang berganti hanya ketajamannya.
 */
@Composable
private fun ThumbLayer(item: MediaItem) {
    val context = LocalContext.current
    val bitmap by produceState<ImageBitmap?>(Thumbs.peek(item)?.asImageBitmap(), item.uri) {
        if (value == null) value = Thumbs.load(context, item)?.asImageBitmap()
    }
    bitmap?.let {
        Image(
            bitmap = it,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun ImagePage(item: MediaItem, loader: ImageLoader) {
    val context = LocalContext.current
    // Decode sebesar layar, bukan resolusi asli (foto 12MP ~48MB di memori).
    val metrics = context.resources.displayMetrics
    val request = remember(item.uri) {
        ImageRequest.Builder(context)
            .data(item.uri)
            .size(metrics.widthPixels, metrics.heightPixels)
            .build()
    }
    var failed by remember(item.uri) { mutableStateOf(false) }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        ThumbLayer(item)
        AsyncImage(
            model = request,
            imageLoader = loader,
            contentDescription = item.name,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize(),
            onState = { state -> failed = state is AsyncImagePainter.State.Error },
        )
        if (failed) {
            Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                BasicText(
                    text = "Format ${item.mime ?: item.name.substringAfterLast('.')} belum bisa ditampilkan di sini.",
                    style = TextStyle(color = Color.White, fontSize = 14.sp),
                )
                Spacer(Modifier.height(16.dp))
                GButton(text = "Buka dengan aplikasi lain", onClick = { openWithOtherApp(context, item) })
            }
        }
    }
}

@Composable
private fun VideoPage(
    item: MediaItem,
    active: Boolean,
    backdrop: BackdropState,
    onController: (VideoController?) -> Unit,
) {
    val context = LocalContext.current
    // Disimpan di level halaman: player dilepas saat halaman tidak aktif.
    val positionMs = rememberSaveable(item.id) { mutableIntStateOf(0) }
    val playWhenReady = rememberSaveable(item.id) { mutableStateOf(true) }
    val controller = remember(item.id, active) {
        if (active) VideoController(context.applicationContext, item.uri, positionMs, playWhenReady) else null
    }
    val currentOnController by rememberUpdatedState(onController)

    // Frame video diberikan langsung ke blur software (Android 11 ke bawah).
    val videoSurface = remember(controller) { VideoBackdropSurface(controller) }
    DisposableEffect(videoSurface, backdrop) {
        backdrop.addSurface(videoSurface)
        onDispose { backdrop.removeSurface(videoSurface) }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(controller, lifecycleOwner) {
        if (controller == null) return@DisposableEffect onDispose { }
        currentOnController(controller)
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) controller.onHostPause()
            if (event == Lifecycle.Event.ON_RESUME) controller.onHostResume()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            controller.release()
            currentOnController(null)
        }
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (controller != null) {
            val aspect = controller.aspect.takeIf { it > 0f } ?: thumbAspect(item) ?: (16f / 9f)
            AndroidView(
                modifier = Modifier
                    .aspectRatio(aspect)
                    .onGloballyPositioned {
                        videoSurface.bounds = Rect(it.positionInRoot(), it.size.toSize())
                    },
                factory = { ctx ->
                    TextureView(ctx).apply {
                        surfaceTextureListener = controller
                        videoSurface.view = this
                    }
                },
                update = { it.keepScreenOn = controller.playing },
            )
        }
        // Thumbnail menutupi video sampai frame pertama benar-benar tampil.
        if (controller?.rendered != true) {
            ThumbLayer(item)
        }
        if (controller?.failed == true) {
            Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                BasicText(
                    text = "Video ini tidak bisa diputar di sini.",
                    style = TextStyle(color = Color.White, fontSize = 14.sp),
                )
                Spacer(Modifier.height(16.dp))
                GButton(text = "Buka dengan aplikasi lain", onClick = { openWithOtherApp(context, item) })
            }
        }
    }
}

private class VideoBackdropSurface(private val controller: VideoController?) : BackdropSurface {
    var view: TextureView? = null
    var bounds: Rect? = null

    override fun boundsInRoot(): Rect? = bounds.takeIf { controller?.rendered == true }

    override fun capture(width: Int, height: Int): Bitmap? =
        view?.takeIf { it.isAvailable }?.getBitmap(width, height)
}

/** Menyembunyikan status bar mengikuti toolbar viewer; selalu dikembalikan saat viewer ditutup. */
@Composable
private fun StatusBarVisibility(visible: Boolean) {
    val view = LocalView.current
    val activity = view.context as? Activity ?: return
    val controller = remember(view) { WindowCompat.getInsetsController(activity.window, view) }
    LaunchedEffect(visible) {
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (visible) {
            controller.show(WindowInsetsCompat.Type.statusBars())
        } else {
            controller.hide(WindowInsetsCompat.Type.statusBars())
        }
    }
    DisposableEffect(controller) {
        onDispose { controller.show(WindowInsetsCompat.Type.statusBars()) }
    }
}

private fun openWithOtherApp(context: Context, item: MediaItem) {
    val mime = item.mime ?: context.contentResolver.getType(item.uri) ?: "*/*"
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(item.uri, mime)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching {
        context.startActivity(Intent.createChooser(intent, "Buka dengan"))
    }
}
