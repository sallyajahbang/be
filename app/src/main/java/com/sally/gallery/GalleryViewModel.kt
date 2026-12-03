package com.sally.gallery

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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Jeda untuk menggabungkan banyak notifikasi MediaStore menjadi satu kali muat ulang. */
private const val RELOAD_DEBOUNCE_MS = 400L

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
    var tab by mutableStateOf(GalleryTab.PHOTOS)
    /** Path folder yang sedang dibuka di tab Folder; null = daftar folder. */
    var openFolder by mutableStateOf<String?>(null)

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
        loading = true
        try {
            data = withContext(Dispatchers.IO) {
                buildGalleryData(MediaRepository.load(getApplication()))
            }
            error = null
            if (data.media.isEmpty()) session = null
            // Folder yang sedang dibuka sudah kosong/terhapus: kembali ke daftar folder.
            if (openFolder != null && data.folders.none { it.path == openFolder }) {
                openFolder = null
                session = null
            }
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
