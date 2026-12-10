package com.contoh.tgclient.ui.common

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

// Cache memori: maksimal 1/8 memori aplikasi
object ImageCache {
    private val cache = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 8 / 1024).toInt(),
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }

    fun get(key: String): Bitmap? = cache.get(key)

    fun put(key: String, bitmap: Bitmap) {
        cache.put(key, bitmap)
    }

    // Decode dengan sampling supaya gambar besar tidak membebani memori
    fun decode(path: String, maxPx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (bounds.outWidth / sample > maxPx || bounds.outHeight / sample > maxPx) {
            sample *= 2
        }
        return BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
    }
}

// Memuat gambar di background. Hasilnya null selama belum siap atau jika berkas tidak ada.
@Composable
fun rememberSampledImage(path: String?, maxPx: Int): State<ImageBitmap?> =
    produceState<ImageBitmap?>(initialValue = null, path, maxPx) {
        if (path.isNullOrEmpty() || !File(path).isFile) {
            value = null
            return@produceState
        }
        val key = "$path@$maxPx"
        ImageCache.get(key)?.let {
            value = it.asImageBitmap()
            return@produceState
        }
        value = null
        val bitmap = withContext(Dispatchers.IO) { ImageCache.decode(path, maxPx) }
        if (bitmap != null) {
            ImageCache.put(key, bitmap)
            value = bitmap.asImageBitmap()
        }
    }
