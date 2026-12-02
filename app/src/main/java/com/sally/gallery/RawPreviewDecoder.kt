package com.sally.gallery

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri

/**
 * Sebagian besar file RAW (DNG, CR2, NEF, ARW, dll.) menyimpan JPEG preview
 * yang sudah tertanam. Kode ini mencari JPEG terbesar di dalam file lalu
 * men-decode-nya. Ini BUKAN demosaic RAW penuh, tetapi cukup untuk melihat
 * hasil foto dengan cepat.
 */
object RawPreviewDecoder {

    private const val FF: Byte = 0xFF.toByte()
    private const val D8: Byte = 0xD8.toByte()
    private const val D9: Byte = 0xD9.toByte()

    fun decode(context: Context, uri: Uri, maxSide: Int): Bitmap? {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: return null

        val (start, end) = findLargestJpeg(bytes) ?: return null

        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, start, end - start, opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null

        var sample = 1
        while (maxOf(opts.outWidth, opts.outHeight) / (sample * 2) >= maxSide) sample *= 2

        opts.inSampleSize = sample
        opts.inJustDecodeBounds = false
        return BitmapFactory.decodeByteArray(bytes, start, end - start, opts)
    }

    /** Mengembalikan pasangan (start, endExclusive) dari JPEG terbesar. */
    private fun findLargestJpeg(b: ByteArray): Pair<Int, Int>? {
        var bestStart = -1
        var bestEnd = -1
        var i = 0
        while (i < b.size - 3) {
            if (b[i] == FF && b[i + 1] == D8 && b[i + 2] == FF) {
                val end = findEoi(b, i + 3)
                if (end > 0 && end - i > bestEnd - bestStart) {
                    bestStart = i
                    bestEnd = end
                }
            }
            i++
        }
        return if (bestStart >= 0) bestStart to bestEnd else null
    }

    private fun findEoi(b: ByteArray, from: Int): Int {
        var j = from
        while (j < b.size - 1) {
            if (b[j] == FF && b[j + 1] == D9) return j + 2
            j++
        }
        return -1
    }
}
