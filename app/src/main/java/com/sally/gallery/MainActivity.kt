package com.sally.gallery

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import coil.ImageLoader
import coil.decode.GifDecoder
import coil.decode.VideoFrameDecoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val PREFS_NAME = "gallery_prefs"
private const val KEY_INDEX = "grid_index"
private const val KEY_OFFSET = "grid_offset"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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

    // Posisi scroll terakhir: dibaca sekali saat app dibuka, disimpan setiap kali berubah.
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    val savedIndex = remember { prefs.getInt(KEY_INDEX, 0) }
    val savedOffset = remember { prefs.getInt(KEY_OFFSET, 0) }

    // State grid dipegang di sini (bukan di GalleryScreen), supaya tidak hilang saat viewer dibuka.
    val gridState = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    var restored by remember { mutableStateOf(false) }

    var granted by remember { mutableStateOf(hasMediaPermission(context)) }
    var loading by remember { mutableStateOf(false) }
    var reloadKey by remember { mutableIntStateOf(0) }
    var items by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var viewerIndex by rememberSaveable { mutableStateOf(-1) }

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
            items = withContext(Dispatchers.IO) { MediaRepository.load(context) }
            loading = false
        }
    }

    // Pulihkan posisi scroll setelah daftar media termuat.
    LaunchedEffect(items) {
        if (items.isNotEmpty() && !restored) {
            gridState.scrollToItem(savedIndex.coerceAtMost(items.lastIndex), savedOffset)
            restored = true
        }
    }

    // Simpan posisi scroll. Baru aktif setelah dipulihkan, supaya nilai lama tidak tertimpa.
    LaunchedEffect(restored) {
        if (restored) {
            snapshotFlow { gridState.firstVisibleItemIndex to gridState.firstVisibleItemScrollOffset }
                .distinctUntilChanged()
                .collect { (index, offset) ->
                    prefs.edit().putInt(KEY_INDEX, index).putInt(KEY_OFFSET, offset).apply()
                }
        }
    }

    Box(Modifier.fillMaxSize().background(c.background)) {
        when {
            !granted -> PermissionScreen(
                onRequest = { requestPermission.launch(mediaPermissions()) },
            )

            viewerIndex in items.indices -> ViewerScreen(
                items = items,
                startIndex = viewerIndex,
                loader = loader,
                onBack = { index ->
                    viewerIndex = -1
                    // Grid langsung scroll ke foto terakhir yang dibuka di viewer.
                    scope.launch { gridState.scrollToItem(index) }
                },
            )

            else -> GalleryScreen(
                items = items,
                loading = loading,
                gridState = gridState,
                onOpen = { viewerIndex = it },
                onRefresh = { reloadKey++ },
            )
        }
    }
}
