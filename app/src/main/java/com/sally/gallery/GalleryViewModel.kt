package com.sally.gallery

import android.content.Context
import android.app.Application
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Jeda untuk menggabungkan banyak notifikasi MediaStore menjadi satu kali muat ulang. */
private const val RELOAD_DEBOUNCE_MS = 800L

private const val PREFS_NAME = "gallery_prefs"
private const val KEY_TAB = "last_tab"
private const val KEY_FOLDER = "last_folder"

/** Media yang sedang dibuka di viewer + posisi sel grid-nya sebagai titik awal animasi. */
data class ViewerSession(val mediaId: Long, val index: Int, val startRect: Rect)

/** State yang harus bertahan saat Activity dibuat ulang (rotasi, ganti tema, dll). */
class GalleryViewModel(app: Application) : AndroidViewModel(app) {
    var access by mutableStateOf(mediaAccess(app))
        private set
    var rawMissing by mutableStateOf(missingRawAccess())
        private set
    var data by mutableStateOf(GalleryData.Empty)
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var session by mutableStateOf<ViewerSession?>(null)

    /** Pilihan multi-select (media dan folder). */
    val selection = SelectionState()

    /** Pesan singkat di bawah layar; hilang sendiri. */
    var message by mutableStateOf<String?>(null)
        private set
    private var messageJob: Job? = null
    // Tab dan folder terakhir disimpan, jadi tetap sama setelah app ditutup.
    private val prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private var tabState by mutableStateOf(
        GalleryTab.entries.firstOrNull { it.name == prefs.getString(KEY_TAB, null) } ?: GalleryTab.PHOTOS,
    )
    private var folderState by mutableStateOf(prefs.getString(KEY_FOLDER, null))

    var tab: GalleryTab
        get() = tabState
        set(value) {
            tabState = value
            prefs.edit().putString(KEY_TAB, value.name).apply()
        }

    /** Path folder yang sedang dibuka di tab Folder; null = daftar folder. */
    var openFolder: String?
        get() = folderState
        set(value) {
            folderState = value
            prefs.edit().putString(KEY_FOLDER, value).apply()
        }

    private val requests = Channel<Unit>(Channel.CONFLATED)

    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            Thumbs.clearFailures()
            requests.trySend(Unit)
        }
    }

    init {
        app.contentResolver.registerContentObserver(
            MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL),
            true,
            observer,
        )
        viewModelScope.launch {
            for (request in requests) {
                // Muat pertama langsung; perubahan berikutnya ditunggu sebentar supaya tergabung.
                if (data.media.isNotEmpty()) delay(RELOAD_DEBOUNCE_MS)
                requests.tryReceive()
                load()
            }
        }
        reload()
    }

    fun reload() {
        requests.trySend(Unit)
    }

    fun toast(text: String) {
        message = text
        messageJob?.cancel()
        messageJob = viewModelScope.launch {
            delay(2600)
            message = null
        }
    }

    /** Hapus dari daftar sekarang juga (tanpa menunggu MediaStore), supaya animasinya langsung jalan. */
    fun removeLocal(ids: Set<Long>) = patch { list -> list.filter { it.id !in ids } }

    /** Pindahkan di daftar sekarang juga; [newFolderPath] adalah path lengkap folder tujuan. */
    fun moveLocal(ids: Set<Long>, newFolderPath: String) = patch { list ->
        list.map { if (it.id in ids) it.copy(folderPath = newFolderPath) else it }
    }

    private fun patch(transform: (List<MediaItem>) -> List<MediaItem>) {
        viewModelScope.launch {
            val old = data.media
            val fresh = withContext(Dispatchers.Default) { buildGalleryData(transform(old)) }
            data = fresh
            afterDataChanged()
        }
    }

    private fun afterDataChanged() {
        selection.prune(data.media.mapTo(HashSet()) { it.id }, data.folders.mapTo(HashSet()) { it.path })
        if (data.media.isEmpty()) session = null
        // Folder yang sedang dibuka sudah kosong/terhapus: kembali ke daftar folder.
        if (openFolder != null && data.folders.none { it.path == openFolder }) {
            openFolder = null
            session = null
        }
    }

    /** Dipanggil saat app kembali aktif atau setelah dialog izin: izin bisa saja berubah. */
    fun syncAccess(forceReload: Boolean = false) {
        val now = mediaAccess(getApplication())
        val rawNow = missingRawAccess()
        val changed = now != access || rawNow != rawMissing
        access = now
        rawMissing = rawNow
        // Pada akses sebagian, pilihan foto bisa berubah tanpa status izinnya berubah.
        if (changed || forceReload || now == MediaAccess.PARTIAL) reload()
    }

    private suspend fun load() {
        if (access == MediaAccess.NONE) {
            data = GalleryData.Empty
            session = null
            return
        }
        // "Memuat…" hanya pada muat pertama; muat ulang di latar tidak mengganggu UI.
        loading = data.media.isEmpty()
        try {
            val old = data.media
            val fresh = withContext(Dispatchers.IO) {
                val media = MediaRepository.load(getApplication())
                // Tidak ada yang berubah: jangan bangun ulang dan jangan ganti data (hindari recomposition).
                if (media == old) null else buildGalleryData(media)
            }
            if (fresh != null) data = fresh
            error = null
            afterDataChanged()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Daftar lama dipertahankan; pesan error ditampilkan di UI.
            error = e.localizedMessage ?: e.javaClass.simpleName
        } finally {
            loading = false
        }
    }

    override fun onCleared() {
        getApplication<Application>().contentResolver.unregisterContentObserver(observer)
    }
}
