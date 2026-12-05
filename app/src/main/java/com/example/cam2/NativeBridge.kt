package com.example.cam2

import android.graphics.Bitmap
import java.nio.ByteBuffer

/** Jembatan JNI ke libcam2native.so (lihat src/main/cpp/native-lib.cpp dan bokeh_core.h). */
object NativeBridge {
    init {
        System.loadLibrary("cam2native")
    }

    /** Tulis [size] byte dari ByteBuffer direct ke file descriptor [fd]. Return byte tertulis atau -errno. */
    external fun writeBuffer(buf: ByteBuffer, size: Int, fd: Int): Int

    /**
     * Analisis bidang Y. [out] harus FloatArray(5):
     * [meanLuma, sharpness, clipHigh%, clipLow%, ms]. Return 0 jika sukses.
     */
    external fun analyzeLuma(
        buf: ByteBuffer, width: Int, height: Int, rowStride: Int, pixelStride: Int, out: FloatArray
    ): Int

    /**
     * Blur latar bitmap ARGB_8888 (in-place) untuk foto diam.
     * [alpha] = w*h, 0..255 (255 = subjek, tetap tajam; nilai di antaranya dicampur lembut).
     * [rect] = [l, t, r, b] kotak objek terpilih, ternormalisasi 0..1.
     * Return 0 jika sukses.
     */
    external fun applyBokeh(bitmap: Bitmap, alpha: ByteArray, rect: FloatArray, radius: Int): Int

    /**
     * Preview live: ubah YUV_420_888 (analysis stream) menjadi bitmap tegak sekaligus memberi bokeh.
     * [bitmap] harus berdimensi tegak: rot 90/270 -> (srcH x srcW), lainnya (srcW x srcH).
     * [alpha] dan [rect] mengikuti orientasi tegak yang sama. Return 0 jika sukses.
     */
    external fun renderLiveBokeh(
        bitmap: Bitmap,
        y: ByteBuffer, u: ByteBuffer, v: ByteBuffer,
        srcW: Int, srcH: Int,
        yRowStride: Int, yPixStride: Int, cRowStride: Int, cPixStride: Int,
        rot: Int, alpha: ByteArray, rect: FloatArray, radius: Int,
    ): Int

    external fun info(): String
}
