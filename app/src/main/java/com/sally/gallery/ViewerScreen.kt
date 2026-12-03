package com.sally.gallery

import android.content.Context
import android.content.Intent
import android.media.MediaPlayer
import android.net.Uri
import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import coil.request.ImageRequest
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private const val OPEN_MS = 280
private const val CLOSE_MS = 240

private fun mix(a: Float, b: Float, t: Float): Float = a + (b - a) * t

/**
 * Viewer dengan transisi:
 *  - buka: thumbnail dari sel grid membesar ke ukuran layar, lalu pager + file asli muncul.
 *  - tutup: kebalikannya, menyusut ke sel grid foto yang sedang dilihat.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ViewerScreen(
    items: List<MediaItem>,
    startIndex: Int,
    startRect: Rect,
    loader: ImageLoader,
    resolveCellRect: suspend (Int) -> Rect?,
    onClosed: () -> Unit,
) {
    val c = galleryColors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pagerState = rememberPagerState(initialPage = startIndex, pageCount = { items.size })

    // 0 = posisi sel grid, 1 = ukuran layar penuh.
    val progress = remember { Animatable(0f) }
    var cellRect by remember { mutableStateOf(startRect) }
    var pagerVisible by remember { mutableStateOf(false) }
    var closing by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        progress.animateTo(1f, tween(OPEN_MS, easing = FastOutSlowInEasing))
        pagerVisible = true
    }

    val close: () -> Unit = {
        if (!closing) {
            closing = true
            scope.launch {
                cellRect = resolveCellRect(pagerState.currentPage) ?: cellRect
                pagerVisible = false
                progress.animateTo(0f, tween(CLOSE_MS, easing = FastOutSlowInEasing))
                onClosed()
            }
        }
    }
    BackHandler(enabled = !closing, onBack = close)

    val barAlpha by animateFloatAsState(
        targetValue = if (pagerVisible) 1f else 0f,
        animationSpec = tween(150),
        label = "bar",
    )
    val current = items[pagerState.currentPage.coerceIn(0, items.lastIndex)]

    Box(
        Modifier
            .fillMaxSize()
            // Cegah tap tembus ke grid di bawah selama animasi.
            .pointerInput(Unit) { detectTapGestures(onTap = { }) },
    ) {
        // Latar hitam memudar mengikuti progres animasi.
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = progress.value }
                .background(Color.Black),
        )

        // Pager sudah dikomposisi sejak awal (gambar mulai dimuat), tapi baru terlihat setelah animasi buka selesai.
        HorizontalPager(
            state = pagerState,
            userScrollEnabled = pagerVisible,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = if (pagerVisible) 1f else 0f },
        ) { page ->
            val item = items[page]
            if (item.kind == MediaKind.VIDEO) {
                // Video hanya diputar saat halaman aktif dan terlihat.
                VideoPage(item = item, active = pagerVisible && page == pagerState.currentPage)
            } else {
                ImagePage(item = item, loader = loader)
            }
        }

        // Gambar transisi (thumbnail yang membesar / menyusut).
        if (!pagerVisible) {
            TransitionImage(
                item = current,
                progress = { progress.value },
                cellRect = { cellRect },
            )
        }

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
                        .statusBarsPadding()
                        .height(56.dp)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GIconButton(icon = GIcon.Back, onClick = close)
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
                        icon = GIcon.Open,
                        onClick = { openWithOtherApp(context, current) },
                    )
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

/**
 * Thumbnail yang bergerak dari sel grid (crop persegi) ke ukuran "fit" layar.
 * Posisi/ukuran dihitung di fase layout, jadi animasi tidak memicu recomposition per frame.
 * Container selalu memakai Crop: di awal persegi (sama dengan grid), di akhir
 * rasionya sama dengan gambar sehingga Crop = Fit.
 */
@Composable
private fun TransitionImage(
    item: MediaItem,
    progress: () -> Float,
    cellRect: () -> Rect,
) {
    val c = galleryColors
    val bitmap = remember(item.uri) { Thumbs.peek(item)?.asImageBitmap() }
    val aspect = if (bitmap != null && bitmap.height > 0) bitmap.width.toFloat() / bitmap.height else 1f

    Box(
        Modifier.layout { measurable, constraints ->
            val sw = constraints.maxWidth.toFloat()
            val sh = constraints.maxHeight.toFloat()
            val fitW: Float
            val fitH: Float
            if (sw / sh > aspect) {
                fitH = sh
                fitW = sh * aspect
            } else {
                fitW = sw
                fitH = sw / aspect
            }
            val toLeft = (sw - fitW) / 2f
            val toTop = (sh - fitH) / 2f

            val p = progress()
            val from = cellRect()
            val w = mix(from.width, fitW, p).roundToInt().coerceAtLeast(1)
            val h = mix(from.height, fitH, p).roundToInt().coerceAtLeast(1)
            val x = mix(from.left, toLeft, p).roundToInt()
            val y = mix(from.top, toTop, p).roundToInt()

            val placeable = measurable.measure(Constraints.fixed(w, h))
            layout(constraints.maxWidth, constraints.maxHeight) {
                placeable.place(x, y)
            }
        },
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(Modifier.fillMaxSize().background(c.surface))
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
            BasicText(
                text = "Format ${item.kind.label()} belum bisa ditampilkan di sini.\n" +
                    "Tekan \"Buka…\" untuk membuka dengan aplikasi lain.",
                modifier = Modifier.padding(24.dp),
                style = TextStyle(color = Color.White, fontSize = 14.sp),
            )
        }
    }
}

@Composable
private fun VideoPage(item: MediaItem, active: Boolean) {
    // Thumbnail menutupi video sampai frame pertama benar-benar tampil (tanpa kedip hitam).
    var rendered by remember(item.uri, active) { mutableStateOf(false) }

    Box(Modifier.fillMaxSize()) {
        if (active) {
            VideoPlayer(uri = item.uri, onRendered = { rendered = true })
        }
        if (!rendered) {
            ThumbLayer(item)
        }
    }
}

@Composable
private fun VideoPlayer(uri: Uri, onRendered: () -> Unit) {
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            VideoView(ctx).apply {
                setVideoURI(uri)
                setMediaController(MediaController(ctx).also { it.setAnchorView(this) })
                setOnInfoListener { _, what, _ ->
                    if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) onRendered()
                    true
                }
                setOnPreparedListener { mp ->
                    mp.isLooping = false
                    start()
                    // Cadangan kalau perangkat tidak mengirim event RENDERING_START.
                    postDelayed({ onRendered() }, 700)
                }
                requestFocus()
            }
        },
        onRelease = { view -> view.stopPlayback() },
    )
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
