package com.sally.gallery

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Process
import android.util.LruCache
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/**
 * Thumbnail statis berukuran kecil untuk grid dan animasi transisi.
 *
 * Supaya scroll tidak tersendat saat thumbnail dimuat:
 * - Decode jalan di thread berprioritas BACKGROUND (2 thread untuk gambar, 1 untuk video),
 *   jadi tidak berebut CPU dengan UI thread dan RenderThread.
 * - Item yang sudah keluar layar sebelum kebagian giliran dibatalkan, tidak pernah di-decode.
 * - Di Android 9+ bitmap hasil decode berupa hardware bitmap: sudah di-upload ke GPU di thread
 *   background, bukan di RenderThread saat pertama digambar, dan tidak memakai heap Java.
 * - Cache memori (LRU), file gagal diingat supaya tidak dicoba ulang, dan durasi video disimpan.
 */
object Thumbs {
    private const val SIZE_PX = 200

    private val imageDispatcher = backgroundDispatcher(threads = 2, name = "thumb-image")
    private val videoDispatcher = backgroundDispatcher(threads = 1, name = "thumb-video")

    private val cache = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 6 / 1024).toInt(),
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            (value.width * value.height * 4L / 1024).toInt().coerceAtLeast(1)
    }

    private val failed = ConcurrentHashMap.newKeySet<String>()
    private val durations = ConcurrentHashMap<String, Long>()

    private fun backgroundDispatcher(threads: Int, name: String): CoroutineDispatcher =
        Executors.newFixedThreadPool(threads) { runnable ->
            Thread(
                {
                    Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                    runnable.run()
                },
                name,
            ).apply { isDaemon = true }
        }.asCoroutineDispatcher()

    /** Ambil dari cache saja (instan), tanpa decode. */
    fun peek(item: MediaItem): Bitmap? = cache.get(item.uri.toString())

    fun hasFailed(item: MediaItem): Boolean = failed.contains(item.uri.toString())

    /** Durasi video dalam ms; 0 kalau belum diketahui (diisi saat thumbnail video dimuat). */
    fun durationOf(item: MediaItem): Long = durations[item.uri.toString()] ?: 0L

    fun clearFailures() {
        failed.clear()
    }

    suspend fun load(context: Context, item: MediaItem): Bitmap? {
        val key = item.uri.toString()
        cache.get(key)?.let { return it }
        if (failed.contains(key)) return null

        val dispatcher = if (item.kind == MediaKind.VIDEO) videoDispatcher else imageDispatcher
        // Hasil disimpan ke cache di dalam blok ini, jadi kerja decode tidak terbuang kalau pemanggilnya dibatalkan.
        return withContext(dispatcher) {
            cache.get(key) ?: decode(context, item).also { bitmap ->
                if (bitmap != null) cache.put(key, bitmap) else failed.add(key)
            }
        }
    }

    private fun decode(context: Context, item: MediaItem): Bitmap? =
        if (item.kind == MediaKind.VIDEO) {
            videoThumb(context, item)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            imageThumb(context, item.uri)
        } else {
            legacyImageThumb(context, item.uri)
        }

    /**
     * Android 9+: ImageDecoder mengecilkan saat decode, otomatis menerapkan rotasi EXIF,
     * dan untuk GIF mengembalikan frame pertama (bukan animasi). Hasilnya hardware bitmap.
     */
    private fun imageThumb(context: Context, uri: Uri): Bitmap? {
        return try {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                val w = info.size.width
                val h = info.size.height
                val scale = SIZE_PX.toFloat() / maxOf(w, h)
                if (scale < 1f) {
                    decoder.setTargetSize(
                        (w * scale).roundToInt().coerceAtLeast(1),
                        (h * scale).roundToInt().coerceAtLeast(1),
                    )
                }
            }
        } catch (e: Exception) {
            null
        }
    }

    /** Android 8 (API 26-27). */
    private fun legacyImageThumb(context: Context, uri: Uri): Bitmap? {
        return try {
            val resolver = context.contentResolver
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            var sample = 1
            while (bounds.outWidth / (sample * 2) >= SIZE_PX && bounds.outHeight / (sample * 2) >= SIZE_PX) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            val bitmap = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                ?: return null

            val rotation = resolver.openInputStream(uri)?.use { exifRotation(it) } ?: 0
            if (rotation == 0) {
                bitmap
            } else {
                val m = Matrix().apply { postRotate(rotation.toFloat()) }
                Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, m, true)
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun exifRotation(stream: InputStream): Int = try {
        when (
            ExifInterface(stream).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )
        ) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }
    } catch (e: Exception) {
        0
    }

    /** Frame pertama video (sudah di-scale), sekaligus mengambil durasinya. */
    private fun videoThumb(context: Context, item: MediaItem): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, item.uri)

            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.let { durations[item.uri.toString()] = it }

            var w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            var h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                ?.toIntOrNull() ?: 0
            if (rotation == 90 || rotation == 270) {
                val t = w
                w = h
                h = t
            }

            val frame = if (w > 0 && h > 0 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                val scale = SIZE_PX.toFloat() / maxOf(w, h)
                retriever.getScaledFrameAtTime(
                    0L,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    (w * scale).roundToInt().coerceAtLeast(1),
                    (h * scale).roundToInt().coerceAtLeast(1),
                )
            } else {
                retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            }

            // Upload ke GPU di thread background ini, bukan di RenderThread saat digambar.
            frame?.let { f ->
                runCatching { f.copy(Bitmap.Config.HARDWARE, false) }.getOrNull() ?: f
            }
        } catch (e: Exception) {
            null
        } finally {
            retriever.release()
        }
    }
}
