package com.example.liquidglass

import android.graphics.Bitmap

internal object NativeGlass {
    init { System.loadLibrary("liquidglass") }

    external fun create(): Long
    external fun destroy(handle: Long)
    external fun resize(handle: Long, width: Int, height: Int)
    external fun setBackground(handle: Long, bitmap: Bitmap)
    external fun draw(
        handle: Long, cx: Float, cy: Float, halfW: Float, halfH: Float,
        radius: Float, bezel: Float, strength: Float, chroma: Float, tint: Float, dim: Float
    )
}
