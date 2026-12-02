package com.sally.gallery

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import coil.request.ImageRequest

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ViewerScreen(
    items: List<MediaItem>,
    startIndex: Int,
    loader: ImageLoader,
    onBack: (Int) -> Unit,
) {
    val c = galleryColors
    val context = LocalContext.current
    val pagerState = rememberPagerState(initialPage = startIndex, pageCount = { items.size })
    // Kembali memberi tahu index foto yang sedang dilihat, supaya grid bisa scroll ke sana.
    BackHandler { onBack(pagerState.currentPage) }
    val current = items.getOrNull(pagerState.currentPage) ?: return

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
            val item = items[page]
            if (item.kind == MediaKind.VIDEO) {
                // Only the visible page gets a player, so off-screen videos don't keep playing.
                if (page == pagerState.currentPage) {
                    VideoPage(uri = item.uri)
                } else {
                    Box(Modifier.fillMaxSize())
                }
            } else {
                ImagePage(item = item, loader = loader)
            }
        }

        // Top bar
        Row(
            Modifier
                .fillMaxWidth()
                .background(Color(0x99000000))
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicText(
                text = "‹ Kembali",
                modifier = Modifier.clickable { onBack(pagerState.currentPage) }.padding(8.dp),
                style = TextStyle(color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
            )
            Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                BasicText(
                    text = current.name,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = TextStyle(color = c.text, fontSize = 14.sp),
                )
                BasicText(
                    text = "${pagerState.currentPage + 1} / ${items.size}" +
                        (current.kind.label()?.let { " · $it" } ?: ""),
                    style = TextStyle(color = c.textMuted, fontSize = 12.sp),
                )
            }
            BasicText(
                text = "Buka…",
                modifier = Modifier
                    .clickable { openWithOtherApp(context, current) }
                    .padding(8.dp),
                style = TextStyle(color = c.accent, fontSize = 14.sp),
            )
        }
    }
}

@Composable
private fun ImagePage(item: MediaItem, loader: ImageLoader) {
    val context = LocalContext.current
    // Decode at screen size, not at the original resolution (a 12MP photo is ~48MB in memory).
    val metrics = context.resources.displayMetrics
    val request = remember(item.uri) {
        ImageRequest.Builder(context)
            .data(item.uri)
            .size(metrics.widthPixels, metrics.heightPixels)
            .build()
    }
    var failed by remember(item.uri) { mutableStateOf(false) }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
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
private fun VideoPage(uri: Uri) {
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            VideoView(ctx).apply {
                setVideoURI(uri)
                setMediaController(MediaController(ctx).also { it.setAnchorView(this) })
                setOnPreparedListener { mp ->
                    mp.isLooping = false
                    start()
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
