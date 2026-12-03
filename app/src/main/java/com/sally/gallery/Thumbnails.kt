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
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

/**
 * Thumbnail statis berukuran kecil untuk grid dan animasi transisi.
 *
 * - Cache memori (LRU) supaya scroll balik tidak decode ulang.
 * - Maksimal 3 decode berjalan bersamaan. Item yang sudah keluar layar sebelum
 *   kebagian giliran dibatalkan, jadi saat fling tidak ada decode yang mubazir.
 * - File yang gagal di-decode diingat, tidak dicoba ulang tiap muncul di layar.
 */
object Thumbs {
    private const val SIZE_PX = 200

    private val cache = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 6 / 1024).toInt(),
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            (value.width * value.height * 4L / 1024).toInt().coerceAtLeast(1)
    }

    private val failed = ConcurrentHashMap.newKeySet<String>()
    private val gate = Semaphore(3)

    /** Ambil dari cache saja (instan), tanpa decode. */
    fun peek(item: MediaItem): Bitmap? = cache.get(item.uri.toString())

    fun hasFailed(item: MediaItem): Boolean = failed.contains(item.uri.toString())

    fun clearFailures() {
        failed.clear()
    }

    suspend fun load(context: Context, item: MediaItem): Bitmap? {
        val key = item.uri.toString()
        cache.get(key)?.let { return it }
        if (failed.contains(key)) return null

        return gate.withPermit {
            cache.get(key) ?: withContext(Dispatchers.IO) { decode(context, item) }.also { bitmap ->
                if (bitmap != null) cache.put(key, bitmap) else failed.add(key)
            }
        }
    }

    private fun decode(context: Context, item: MediaItem): Bitmap? =
        if (item.kind == MediaKind.VIDEO) {
            videoThumb(context, item.uri)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            imageThumb(context, item.uri)
        } else {
            legacyImageThumb(context, item.uri)
        }

    /**
     * Android 9+: ImageDecoder mengecilkan saat decode, otomatis menerapkan rotasi EXIF,
     * dan untuk GIF mengembalikan frame pertama (bukan animasi).
     */
    private fun imageThumb(context: Context, uri: Uri): Bitmap? {
        return try {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE)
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

    /** Frame pertama video, sudah di-scale ke ukuran thumbnail. */
    private fun videoThumb(context: Context, uri: Uri): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            var w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            var h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                ?.toIntOrNull() ?: 0
            if (rotation == 90 || rotation == 270) {
                val t = w
                w = h
                h = t
            }

            if (w > 0 && h > 0 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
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
        } catch (e: Exception) {
            null
        } finally {
            retriever.release()
        }
    }
}
