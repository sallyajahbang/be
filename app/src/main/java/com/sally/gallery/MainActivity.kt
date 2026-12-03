package com.sally.gallery

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.ui.Alignment
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.key
import androidx.compose.foundation.layout.BoxScope
import androidx.activity.compose.BackHandler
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

private val TabEasing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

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

    val folder = vm.openFolder?.let { path -> data.folders.firstOrNull { it.path == path } }
    val folderData = remember(folder) {
        folder?.let { buildGalleryData(it.media, withFolders = false) } ?: GalleryData.Empty
    }
    val folderListState = rememberLazyGridState()
    // Hanya untuk transisi masuk folder; sengaja tidak disimpan saat rotasi.
    var spread by remember { mutableStateOf<FolderSpread?>(null) }
    // Tiap folder punya posisi scroll sendiri, mulai dari atas.
    val folderGridState = key(vm.openFolder) { rememberLazyGridState() }
    val folderGeometry = remember(folderGridState) { GridGeometry(folderGridState) }

    val inFolder = vm.tab == GalleryTab.FOLDERS && folder != null
    LaunchedEffect(inFolder) {
        if (!inFolder) spread = null
    }
    val folderSpread = spread?.takeIf { it.folderPath == vm.openFolder }
    // Posisi sampul saat folder dibuka: tujuan animasi keluar. Hilang saat rotasi (keluar tanpa animasi).
    var folderOrigin by remember { mutableStateOf<Rect?>(null) }
    val shown = if (inFolder) folderData else data
    val shownGeometry = if (inFolder) folderGeometry else geometry
    val currentShown by rememberUpdatedState(shown)
    val currentGeometry by rememberUpdatedState(shownGeometry)

    // Keluar folder: foto menyusut kembali ke sampul, baru setelah itu kembali ke daftar folder.
    val closeFolder: () -> Unit = {
        val path = vm.openFolder
        val origin = folderOrigin
        val running = spread
        if (path != null && running?.closing != true) {
            if (origin != null) {
                spread = FolderSpread(path, origin, closing = true, initial = running?.progress?.value ?: 1f)
            } else {
                vm.openFolder = null
            }
        }
    }

    // Didaftarkan sebelum viewer, jadi tombol kembali di viewer tetap diproses lebih dulu.
    BackHandler(enabled = vm.tab == GalleryTab.FOLDERS) {
        if (vm.openFolder != null) closeFolder() else vm.tab = GalleryTab.PHOTOS
    }

    val open: (Int) -> Unit = { gridIndex ->
        // Tap di header tanggal diabaikan (mediaIndex = -1); tap saat animasi keluar folder juga.
        val mediaIndex = currentShown.mediaIndexAt(gridIndex)
        if (mediaIndex >= 0 && spread?.closing != true) {
            vm.session = ViewerSession(
                currentShown.media[mediaIndex].id,
                mediaIndex,
                currentGeometry.cellRect(gridIndex) ?: Rect.Zero,
            )
        }
    }
    val refresh: () -> Unit = {
        Thumbs.clearFailures()
        vm.reload()
    }
    val tabBar: @Composable BoxScope.() -> Unit = {
        GalleryTabBar(
            selected = vm.tab,
            onSelect = { tab ->
                // Mengetuk tab Folder saat sudah di sana kembali ke daftar folder.
                if (tab == GalleryTab.FOLDERS && vm.tab == tab) closeFolder() else vm.tab = tab
            },
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }

    Box(Modifier.fillMaxSize().background(c.background)) {
        if (vm.access == MediaAccess.NONE) {
            PermissionScreen(
                onRequest = { requestPermission.launch(mediaPermissions()) },
            )
        } else {
            // Pindah tab: geser sedikit + pudar. Masuk/keluar folder diatur animasi FolderSpread, bukan di sini.
            AnimatedContent(
                targetState = vm.tab,
                modifier = Modifier.fillMaxSize(),
                transitionSpec = {
                    val dir = if (targetState.ordinal > initialState.ordinal) 1 else -1
                    (
                        fadeIn(tween(220, delayMillis = 60)) +
                            slideInHorizontally(tween(280, easing = TabEasing)) { it / 8 * dir }
                        ) togetherWith (
                        fadeOut(tween(110)) +
                            slideOutHorizontally(tween(280, easing = TabEasing)) { -it / 8 * dir }
                        )
                },
                label = "tab",
            ) { tab ->
                if (tab == GalleryTab.PHOTOS) {
                    GalleryScreen(
                        data = data,
                        loading = vm.loading,
                        error = vm.error,
                        partialAccess = vm.access == MediaAccess.PARTIAL,
                        rawMissing = vm.rawMissing,
                        onRawAccess = { openRawAccessSettings(context) },
                        gridState = gridState,
                        geometry = geometry,
                        onOpen = open,
                        onRefresh = refresh,
                        onSelectMore = { requestPermission.launch(mediaPermissions()) },
                        title = "Gallery",
                        onBack = null,
                        bottomBar = tabBar,
                    )
                } else if (folder == null) {
                    FolderScreen(
                        folders = data.folders,
                        loading = vm.loading,
                        error = vm.error,
                        gridState = folderListState,
                        onOpen = { opened, cover ->
                            spread = FolderSpread(opened.path, cover)
                            folderOrigin = cover
                            vm.openFolder = opened.path
                        },
                        onRetry = refresh,
                        bottomBar = tabBar,
                    )
                } else {
                    GalleryScreen(
                        data = folderData,
                        loading = vm.loading,
                        error = vm.error,
                        partialAccess = vm.access == MediaAccess.PARTIAL,
                        rawMissing = vm.rawMissing,
                        onRawAccess = { openRawAccessSettings(context) },
                        gridState = folderGridState,
                        geometry = folderGeometry,
                        onOpen = open,
                        onRefresh = refresh,
                        onSelectMore = { requestPermission.launch(mediaPermissions()) },
                        title = folder.name,
                        onBack = closeFolder,
                        spread = folderSpread,
                        onSpreadDone = {
                            // Animasi keluar selesai: baru sekarang benar-benar kembali ke daftar folder.
                            if (spread?.closing == true) vm.openFolder = null
                            spread = null
                        },
                        bottomBar = tabBar,
                    )
                }
            }

            val s = vm.session
            if (s != null && shown.media.isNotEmpty()) {
                // Dicari lewat id karena index bergeser saat daftar dimuat ulang.
                val startIndex = remember(shown, s) {
                    shown.media.indexOfFirst { it.id == s.mediaId }
                        .takeIf { it >= 0 } ?: s.index.coerceIn(0, shown.media.lastIndex)
                }
                ViewerScreen(
                    items = shown.media,
                    startIndex = startIndex,
                    startRect = s.startRect,
                    loader = loader,
                    resolveCellRect = { mediaIndex -> currentGeometry.revealRect(currentShown.gridIndexOf(mediaIndex)) },
                    onPageChanged = { index, id ->
                        vm.session = vm.session?.copy(mediaId = id, index = index)
                    },
                    onClosed = { vm.session = null },
                )
            }
        }
    }
}
