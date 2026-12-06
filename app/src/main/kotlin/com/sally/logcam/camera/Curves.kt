package com.sally.logcam.camera

import android.hardware.camera2.params.TonemapCurve
import kotlin.math.ln
import kotlin.math.pow

/** Kurva tonemap (input linear -> output ter-encode). */
object Curves {
    fun eval(p: LogProfile, k: Float, x: Float): Float = when (p) {
        LogProfile.LOG -> ln(1f + k * x) / ln(1f + k)
        LogProfile.FLAT -> x.pow(1f / 2.6f)
        LogProfile.LINEAR -> x
        LogProfile.STD -> if (x <= 0.0031308f) 12.92f * x else 1.055f * x.pow(1f / 2.4f) - 0.055f
    }

    /** Cadangan bila perangkat hanya mendukung TONEMAP_MODE_GAMMA_VALUE. */
    fun gamma(p: LogProfile): Float = when (p) {
        LogProfile.FLAT -> 2.6f
        LogProfile.LOG -> 2.8f
        LogProfile.LINEAR -> 1f
        LogProfile.STD -> 2.2f
    }

    fun build(p: LogProfile, k: Float, n: Int): TonemapCurve {
        val a = FloatArray(n * 2)
        for (i in 0 until n) {
            val t = i / (n - 1f)
            val x = t * t // titik lebih rapat di bayangan
            a[2 * i] = x
            a[2 * i + 1] = eval(p, k, x).coerceIn(0f, 1f)
        }
        return TonemapCurve(a, a, a)
    }
}
