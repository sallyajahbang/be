package com.sally.gallery

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import coil.ImageLoader
import coil.decode.GifDecoder
import coil.decode.VideoFrameDecoder

private const val PREFS_NAME = "gallery_prefs"
private const val KEY_INDEX = "grid_index_v3"
private const val KEY_OFFSET = "grid_offset_v3"

class MainActivity : ComponentActivity() {
    private val viewModel: GalleryViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Status bar dan navigation bar transparan; konten (dan gradient toolbar) digambar sampai ke belakangnya.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        setContent {
            GalleryTheme {
                GalleryApp(context = applicationContext, vm = viewModel)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Izin bisa diubah lewat Pengaturan saat app di background.
        viewModel.syncAccess()
    }
}

@Composable
private fun GalleryApp(context: Context, vm: GalleryViewModel) {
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
    // Saveable: setelah rotasi, posisi dipulihkan oleh gridState sendiri, bukan dari prefs lagi.
    var restored by rememberSaveable { mutableStateOf(false) }
    var asked by rememberSaveable { mutableStateOf(false) }

    val data = vm.data

    val requestPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        vm.syncAccess(forceReload = true)
    }

    LaunchedEffect(Unit) {
        if (vm.access == MediaAccess.NONE && !asked) {
            asked = true
            requestPermission.launch(mediaPermissions())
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
        if (vm.access == MediaAccess.NONE) {
            PermissionScreen(
                onRequest = { requestPermission.launch(mediaPermissions()) },
            )
        } else {
            GalleryScreen(
                data = data,
                loading = vm.loading,
                error = vm.error,
                partialAccess = vm.access == MediaAccess.PARTIAL,
                rawMissing = vm.rawMissing,
                onRawAccess = { openRawAccessSettings(context) },
                gridState = gridState,
                geometry = geometry,
                onOpen = { gridIndex ->
                    // Tap di header tanggal diabaikan (mediaIndex = -1).
                    val mediaIndex = data.mediaIndexAt(gridIndex)
                    if (mediaIndex >= 0) {
                        vm.session = ViewerSession(
                            data.media[mediaIndex].id,
                            mediaIndex,
                            geometry.cellRect(gridIndex) ?: Rect.Zero,
                        )
                    }
                },
                onRefresh = {
                    Thumbs.clearFailures()
                    vm.reload()
                },
                onSelectMore = { requestPermission.launch(mediaPermissions()) },
            )

            val s = vm.session
            if (s != null && data.media.isNotEmpty()) {
                // Dicari lewat id karena index bergeser saat daftar dimuat ulang.
                val startIndex = remember(data, s) {
                    data.media.indexOfFirst { it.id == s.mediaId }
                        .takeIf { it >= 0 } ?: s.index.coerceIn(0, data.media.lastIndex)
                }
                ViewerScreen(
                    items = data.media,
                    startIndex = startIndex,
                    startRect = s.startRect,
                    loader = loader,
                    resolveCellRect = { mediaIndex -> geometry.revealRect(vm.data.gridIndexOf(mediaIndex)) },
                    onPageChanged = { index, id ->
                        vm.session = vm.session?.copy(mediaId = id, index = index)
                    },
                    onClosed = { vm.session = null },
                )
            }
        }
    }
}
