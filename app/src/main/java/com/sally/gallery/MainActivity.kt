package com.sally.gallery

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.core.content.ContextCompat
import coil.ImageLoader
import coil.decode.GifDecoder
import coil.decode.VideoFrameDecoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val PREFS_NAME = "gallery_prefs"
private const val KEY_INDEX = "grid_index_v3"
private const val KEY_OFFSET = "grid_offset_v3"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Status bar dan navigation bar transparan; konten (dan gradient toolbar) digambar sampai ke belakangnya.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        setContent {
            GalleryTheme {
                GalleryApp(context = applicationContext)
            }
        }
    }
}

private fun mediaPermissions(): Array<String> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val list = mutableListOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO,
        )
        if (Build.VERSION.SDK_INT >= 34) {
            list += "android.permission.READ_MEDIA_VISUAL_USER_SELECTED"
        }
        list.toTypedArray()
    } else {
        arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

private fun hasMediaPermission(context: Context): Boolean =
    mediaPermissions().any {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }

/** Media yang sedang dibuka di viewer (index media) + posisi sel grid-nya (px, koordinat layar) sebagai titik awal animasi. */
private class ViewerSession(val index: Int, val startRect: Rect)

@Composable
private fun GalleryApp(context: Context) {
    val c = galleryColors

    val loader = remember {
        ImageLoader.Builder(context)
            .components {
                add(GifDecoder.Factory())
                add(VideoFrameDecoder.Factory())
            }
            .build()
    }

    // Posisi scroll terakhir: dibaca sekali saat app dibuka.
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    val savedIndex = remember { prefs.getInt(KEY_INDEX, 0) }
    val savedOffset = remember { prefs.getInt(KEY_OFFSET, 0) }

    // State grid dipegang di sini, dan grid tetap terkomposisi di bawah viewer,
    // jadi posisi scroll tidak hilang dan animasi tutup punya sel tujuan.
    val gridState = rememberLazyGridState()
    val geometry = remember(gridState) { GridGeometry(gridState) }
    var restored by remember { mutableStateOf(false) }

    var granted by remember { mutableStateOf(hasMediaPermission(context)) }
    var loading by remember { mutableStateOf(false) }
    var reloadKey by remember { mutableIntStateOf(0) }
    var data by remember { mutableStateOf(GalleryData.Empty) }
    var session by remember { mutableStateOf<ViewerSession?>(null) }

    val requestPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        granted = result.values.any { it }
    }

    LaunchedEffect(Unit) {
        if (!granted) requestPermission.launch(mediaPermissions())
    }

    LaunchedEffect(granted, reloadKey) {
        if (granted) {
            loading = true
            data = withContext(Dispatchers.IO) {
                runCatching { buildGalleryData(MediaRepository.load(context)) }
                    .getOrDefault(GalleryData.Empty)
            }
            loading = false
        }
    }

    // Pulihkan posisi scroll setelah daftar media termuat.
    LaunchedEffect(data) {
        if (data.entries.isNotEmpty() && !restored) {
            gridState.scrollToItem(savedIndex.coerceAtMost(data.entries.lastIndex), savedOffset)
            restored = true
        }
    }

    // Simpan posisi hanya saat scroll berhenti (bukan tiap frame, supaya scroll tidak berat).
    LaunchedEffect(restored) {
        if (restored) {
            snapshotFlow { gridState.isScrollInProgress }
                .collect { scrolling ->
                    if (!scrolling) {
                        prefs.edit()
                            .putInt(KEY_INDEX, gridState.firstVisibleItemIndex)
                            .putInt(KEY_OFFSET, gridState.firstVisibleItemScrollOffset)
                            .apply()
                    }
                }
        }
    }

    Box(Modifier.fillMaxSize().background(c.background)) {
        if (!granted) {
            PermissionScreen(
                onRequest = { requestPermission.launch(mediaPermissions()) },
            )
        } else {
            GalleryScreen(
                data = data,
                loading = loading,
                gridState = gridState,
                geometry = geometry,
                onOpen = { gridIndex ->
                    // Tap di header tanggal diabaikan (mediaIndex = -1).
                    val mediaIndex = data.mediaIndexAt(gridIndex)
                    if (mediaIndex >= 0) {
                        session = ViewerSession(mediaIndex, geometry.cellRect(gridIndex) ?: Rect.Zero)
                    }
                },
                onRefresh = {
                    Thumbs.clearFailures()
                    reloadKey++
                },
            )

            val s = session
            if (s != null && s.index in data.media.indices) {
                ViewerScreen(
                    items = data.media,
                    startIndex = s.index,
                    startRect = s.startRect,
                    loader = loader,
                    resolveCellRect = { mediaIndex -> geometry.revealRect(data.gridIndexOf(mediaIndex)) },
                    onClosed = { session = null },
                )
            }
        }
    }
}
