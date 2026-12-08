package com.example.liquidglass

import android.graphics.Bitmap

internal object NativeGlass {
    init { System.loadLibrary("liquidglass") }

    external fun apply(src: Bitmap, dst: Bitmap, radius: Float, bezel: Float, strength: Float, line: Float)
}
