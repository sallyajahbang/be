package com.sally.logcam.camera

import java.nio.ByteBuffer

class NativeAnalyzer {
    external fun analyze(
        y: ByteBuffer, w: Int, h: Int, rowStride: Int, pixStride: Int,
        hist: IntArray, stats: FloatArray,
    )

    companion object {
        init {
            System.loadLibrary("logcam_native")
        }
    }
}
