package com.example.liquidglass

import android.graphics.Bitmap

internal object NativeGlass {
    init { System.loadLibrary("liquidglass") }

    external fun create(): Long
    external fun destroy(handle: Long)
    external fun resize(handle: Long, width: Int, height: Int)
    external fun setBackground(handle: Long, bitmap: Bitmap)
    external fun draw(handle: Long, radius: Float, bezel: Float, strength: Float)
}
