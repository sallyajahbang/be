package com.example.cam2

import java.nio.ByteBuffer

/** Jembatan JNI ke libcam2native.so (lihat src/main/cpp/native-lib.cpp). */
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

    external fun info(): String
}
