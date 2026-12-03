package com.sally.glass

import android.graphics.Bitmap

/** Blur C++ (libsallyglass). Kalau library tidak bisa dimuat, dipakai versi Kotlin. */
internal object NativeBlur {
    private val available: Boolean = try {
        System.loadLibrary("sallyglass")
        true
    } catch (e: UnsatisfiedLinkError) {
        false
    }

    /** Memblur [bitmap] (ARGB_8888, mutable) di tempat. */
    fun blur(bitmap: Bitmap, radius: Int) {
        if (available && nativeBlur(bitmap, radius)) return
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        boxBlur(pixels, bitmap.width, bitmap.height, radius)
        bitmap.setPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    }

    private external fun nativeBlur(bitmap: Bitmap, radius: Int): Boolean
}
