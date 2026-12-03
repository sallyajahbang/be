package com.sally.gallery

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import com.sally.glass.LocalBackdrop
import com.sally.glass.backdropSource
import com.sally.glass.rememberBackdropState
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
import androidx.compose.runtime.DisposableEffect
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
import coil.decode.ImageDecoderDecoder
import coil.decode.VideoFrameDecoder
import android.app.Activity
import android.os.Build
import androidx.activity.result.IntentSenderRequest
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch

private enum class BarMode { Tabs, Media, Folders }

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
    // Latar blur tab bar: seluruh konten tab. Tab bar ada di luar konten ini, jadi tidak ikut bergeser.
    val tabBackdrop = rememberBackdropState()

    val loader = remember {
        ImageLoader.Builder(context)
            .components {
                // Android 9+: GIF dan WebP animasi lewat ImageDecoder; di bawahnya hanya GIF.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    add(ImageDecoderDecoder.Factory())
                } else {
                    add(GifDecoder.Factory())
                }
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
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val selection = vm.selection
    val dialogs = remember { DialogController() }
    val busy = remember { mutableStateOf(false) }

    // Jembatan ke dialog izin sistem (hapus / pindah): dibuka lewat launcher, hasilnya ditunggu coroutine.
    val pendingSender = remember { arrayOfNulls<CompletableDeferred<Boolean>>(1) }
    val senderLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        pendingSender[0]?.complete(result.resultCode == Activity.RESULT_OK)
        pendingSender[0] = null
    }
    val actions = remember(context) {
        MediaActions(context) { sender ->
            val answer = CompletableDeferred<Boolean>()
            pendingSender[0] = answer
            senderLauncher.launch(IntentSenderRequest.Builder(sender).build())
            answer.await()
        }
    }
    val barMode by remember {
        derivedStateOf {
            when {
                selection.ids.isNotEmpty() -> BarMode.Media
                selection.folders.isNotEmpty() -> BarMode.Folders
                else -> BarMode.Tabs
            }
        }
    }
    // Pindah tab atau masuk/keluar folder: pilihan dibatalkan.
    LaunchedEffect(vm.tab, vm.openFolder) { selection.clear() }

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
    // Sudah dibangun di background saat memuat; tidak ada kerja berat di main thread saat folder dibuka.
    val folderData = folder?.gallery ?: GalleryData.Empty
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
    // Blur tab bar dibekukan saat animasi folder dan saat viewer terbuka (tab bar tertutup viewer).
    val blurPaused = spread != null || vm.session != null
    DisposableEffect(blurPaused) {
        if (blurPaused) tabBackdrop.pause()
        onDispose { if (blurPaused) tabBackdrop.resume() }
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
    // Baru didaftarkan saat mode pilih aktif, jadi prioritasnya di atas tombol kembali folder.
    if (barMode != BarMode.Tabs) BackHandler { selection.clear() }

    fun selectedMedia(): List<MediaItem> = data.media.filter { it.id in selection.ids }

    fun launchOp(block: suspend () -> Unit) {
        if (busy.value) return
        busy.value = true
        scope.launch {
            try {
                block()
            } finally {
                busy.value = false
            }
        }
    }

    /** true kalau file sudah terhapus. Android 11+ sudah punya dialog konfirmasi sistem, jadi tidak digandakan. */
    suspend fun deleteItems(items: List<MediaItem>, confirm: Pair<String, String>?): Boolean {
        if (items.isEmpty()) return false
        val ask = confirm ?: if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            (if (items.size == 1) "Hapus item ini?" else "Hapus ${items.size} item?") to
                "File akan dihapus permanen dari perangkat."
        } else {
            null
        }
        if (ask != null && !dialogs.confirm(ask.first, ask.second, "Hapus", danger = true)) return false
        return when (actions.delete(items)) {
            OpResult.OK -> true
            OpResult.CANCELLED -> false
            OpResult.FAILED -> {
                vm.toast("Gagal menghapus")
                false
            }
        }
    }

    fun commitDeleted(items: List<MediaItem>) {
        vm.removeLocal(items.mapTo(HashSet()) { it.id })
        vm.toast(if (items.size == 1) "1 item dihapus" else "${items.size} item dihapus")
    }

    suspend fun moveItems(items: List<MediaItem>): Boolean {
        if (items.isEmpty()) return false
        val sources = items.mapTo(HashSet()) { it.folderPath }
        val targets = data.folders.filter {
            isRealFolder(it.path) && !(sources.size == 1 && it.path in sources)
        }
        val title = if (items.size == 1) "Pindahkan ke" else "Pindahkan ${items.size} item ke"
        val dest = dialogs.pickFolder(title, targets) ?: return false
        val destPath: String
        val destName: String
        when (dest) {
            is Destination.Existing -> {
                destPath = dest.folder.path
                destName = dest.folder.name
            }
            is Destination.New -> {
                // Folder baru dibuat di tempat yang boleh dipakai jenis filenya.
                val base = when {
                    items.all { it.kind == MediaKind.VIDEO } -> "Movies"
                    items.none { it.kind == MediaKind.VIDEO } -> "Pictures"
                    else -> "DCIM"
                }
                destPath = "${volumeRootOf(items.first().folderPath)}/$base/${dest.name}"
                destName = dest.name
            }
        }
        val rel = relativePathOf(destPath)
        if (rel.isNullOrEmpty()) {
            vm.toast("Folder tujuan tidak valid")
            return false
        }
        val toMove = items.filter { it.folderPath != destPath }
        if (toMove.isEmpty()) {
            vm.toast("Item sudah ada di folder itu")
            return false
        }
        return when (actions.move(toMove, rel)) {
            OpResult.OK -> {
                vm.moveLocal(toMove.mapTo(HashSet()) { it.id }, destPath)
                vm.toast("${toMove.size} item dipindahkan ke $destName")
                true
            }
            OpResult.CANCELLED -> false
            OpResult.FAILED -> {
                vm.toast("Gagal memindahkan. Folder tujuan mungkin tidak menerima jenis file ini.")
                false
            }
        }
    }

    suspend fun renameFolder(target: MediaFolder) {
        val newName = dialogs.rename("Ganti nama folder", target.name) ?: return
        if (newName == target.name) return
        val newPath = target.path.substringBeforeLast('/') + "/" + newName
        if (relativePathOf(newPath).isNullOrEmpty()) {
            vm.toast("Nama folder tidak valid")
            return
        }
        if (data.folders.any { it.path.equals(newPath, ignoreCase = true) }) {
            vm.toast("Sudah ada folder dengan nama itu")
            return
        }
        when (actions.move(target.media, relativePathOf(newPath).orEmpty())) {
            OpResult.OK -> {
                vm.moveLocal(target.media.mapTo(HashSet()) { it.id }, newPath)
                selection.clear()
                vm.toast("Folder diganti nama jadi $newName")
            }
            OpResult.CANCELLED -> Unit
            OpResult.FAILED -> vm.toast("Gagal mengganti nama folder")
        }
    }

    suspend fun deleteFolders(folders: List<MediaFolder>) {
        val items = folders.flatMap { it.media }
        val title = if (folders.size == 1) "Hapus folder \"${folders[0].name}\"?" else "Hapus ${folders.size} folder?"
        val text = "${items.size} item di dalamnya akan dihapus permanen dari perangkat."
        if (deleteItems(items, title to text)) {
            commitDeleted(items)
            selection.clear()
        }
    }

    val open: (Int) -> Unit = { gridIndex ->
        // Tap di header tanggal diabaikan (mediaIndex = -1); tap saat animasi keluar folder juga.
        val mediaIndex = currentShown.mediaIndexAt(gridIndex)
        if (mediaIndex >= 0 && spread?.closing != true) {
            if (selection.ids.isNotEmpty()) {
                // Mode pilih: ketuk = pilih / batal pilih.
                selection.toggle(currentShown.media[mediaIndex].id)
            } else {
                vm.session = ViewerSession(
                    currentShown.media[mediaIndex].id,
                    mediaIndex,
                    currentGeometry.cellRect(gridIndex) ?: Rect.Zero,
                )
            }
        }
    }
    val longPress: (Int) -> Unit = { gridIndex ->
        val mediaIndex = currentShown.mediaIndexAt(gridIndex)
        if (mediaIndex >= 0 && spread == null) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            selection.toggle(currentShown.media[mediaIndex].id)
        }
    }
    val refresh: () -> Unit = {
        Thumbs.clearFailures()
        vm.reload()
    }
    Box(Modifier.fillMaxSize().background(c.background)) {
        if (vm.access == MediaAccess.NONE) {
            PermissionScreen(
                onRequest = { requestPermission.launch(mediaPermissions()) },
            )
        } else {
            // Pindah tab: hanya konten yang bergeser. Masuk/keluar folder diatur animasi FolderSpread.
            TabHost(
                target = vm.tab,
                modifier = Modifier.fillMaxSize().backdropSource(tabBackdrop).background(c.background),
                backdrop = tabBackdrop,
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
                        selection = selection,
                        onLongPress = longPress,
                        onSelectAll = { selection.setAll(data.media.map { it.id }) },
                        onClearSelection = selection::clear,
                        title = "Gallery",
                        onBack = null,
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
                        bottomBar = {},
                        selection = selection,
                        onToggle = { selection.toggleFolder(it.path) },
                        onLongPress = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            selection.toggleFolder(it.path)
                        },
                        onSelectAll = { selection.setAllFolders(data.folders.map { it.path }) },
                        onClearSelection = selection::clear,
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
                        selection = selection,
                        onLongPress = longPress,
                        onSelectAll = { selection.setAll(folderData.media.map { it.id }) },
                        onClearSelection = selection::clear,
                        title = folder.name,
                        onBack = closeFolder,
                        spread = folderSpread,
                        onSpreadDone = {
                            // Animasi keluar selesai: baru sekarang benar-benar kembali ke daftar folder.
                            if (spread?.closing == true) vm.openFolder = null
                            spread = null
                        },
                    )
                }
            }

            // Bar bawah satu, diam di tempat; di bawah viewer. Saat multi-select, tab bar berganti jadi
            // toolbar aksi (media: hapus, pindah, bagikan; folder: ganti nama, hapus) dengan animasi.
            CompositionLocalProvider(LocalBackdrop provides tabBackdrop) {
                AnimatedContent(
                    targetState = barMode,
                    modifier = Modifier.align(Alignment.BottomCenter),
                    transitionSpec = {
                        (
                            fadeIn(tween(220)) +
                                slideInVertically(tween(280)) { it / 2 } +
                                scaleIn(tween(240), initialScale = 0.92f)
                            ).togetherWith(
                                fadeOut(tween(120)) + slideOutVertically(tween(200)) { it / 2 },
                            ).using(SizeTransform(clip = false))
                    },
                    label = "bottomBar",
                ) { mode ->
                    when (mode) {
                        BarMode.Tabs -> GalleryTabBar(
                            selected = vm.tab,
                            onSelect = { tab ->
                                // Mengetuk tab Folder saat sudah di sana kembali ke daftar folder.
                                if (tab == GalleryTab.FOLDERS && vm.tab == tab) closeFolder() else vm.tab = tab
                            },
                        )

                        BarMode.Media -> ActionBar(
                            listOf(
                                BarAction(GIcon.Trash, "Hapus", danger = true) {
                                    launchOp {
                                        val items = selectedMedia()
                                        if (deleteItems(items, null)) {
                                            commitDeleted(items)
                                            selection.clear()
                                        }
                                    }
                                },
                                BarAction(GIcon.Move, "Pindah") {
                                    launchOp {
                                        if (moveItems(selectedMedia())) selection.clear()
                                    }
                                },
                                BarAction(GIcon.Share, "Bagikan") {
                                    shareItems(context, selectedMedia())
                                },
                            ),
                        )

                        BarMode.Folders -> {
                            val picked = data.folders.filter { it.path in selection.folders }
                            ActionBar(
                                listOf(
                                    BarAction(
                                        GIcon.Rename,
                                        "Ganti nama",
                                        enabled = picked.size == 1 && isRealFolder(picked[0].path),
                                    ) {
                                        launchOp { picked.singleOrNull()?.let { renameFolder(it) } }
                                    },
                                    BarAction(GIcon.Trash, "Hapus", danger = true) {
                                        launchOp { deleteFolders(picked) }
                                    },
                                ),
                            )
                        }
                    }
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
                    onDelete = { item -> deleteItems(listOf(item), null) },
                    onDeleted = { item -> commitDeleted(listOf(item)) },
                    onShare = { item -> shareItems(context, listOf(item)) },
                    onWallpaper = { item -> setAsWallpaper(context, item) },
                )
            }

            // Dialog (konfirmasi, pilih folder tujuan, ganti nama) dan pesan singkat, di atas semuanya.
            AppDialogHost(dialogs)
            ToastHost(
                message = vm.message,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(bottom = 84.dp),
            )
        }
    }
}
