package com.sally.glass

/** Box blur 3 kali (mendekati gaussian). Biaya per piksel tidak bergantung pada radius. */
internal fun boxBlur(pixels: IntArray, width: Int, height: Int, radius: Int) {
    if (radius < 1 || width < 1 || height < 1) return
    val temp = IntArray(pixels.size)
    repeat(3) {
        // Horizontal (pixels -> temp), lalu vertikal (temp -> pixels).
        blurLines(pixels, temp, lines = height, length = width, lineStep = width, step = 1, radius = radius)
        blurLines(temp, pixels, lines = width, length = height, lineStep = 1, step = width, radius = radius)
    }
}

private fun blurLines(
    src: IntArray,
    dst: IntArray,
    lines: Int,
    length: Int,
    lineStep: Int,
    step: Int,
    radius: Int,
) {
    val window = radius * 2 + 1
    val last = length - 1
    for (line in 0 until lines) {
        val start = line * lineStep
        var a = 0
        var r = 0
        var g = 0
        var b = 0
        // Piksel di luar tepi diisi dengan piksel tepi (clamp).
        for (i in -radius..radius) {
            val p = src[start + i.coerceIn(0, last) * step]
            a += p ushr 24
            r += p shr 16 and 0xFF
            g += p shr 8 and 0xFF
            b += p and 0xFF
        }
        for (i in 0 until length) {
            dst[start + i * step] =
                (a / window shl 24) or (r / window shl 16) or (g / window shl 8) or (b / window)
            val add = src[start + (i + radius + 1).coerceAtMost(last) * step]
            val remove = src[start + (i - radius).coerceAtLeast(0) * step]
            a += (add ushr 24) - (remove ushr 24)
            r += (add shr 16 and 0xFF) - (remove shr 16 and 0xFF)
            g += (add shr 8 and 0xFF) - (remove shr 8 and 0xFF)
            b += (add and 0xFF) - (remove and 0xFF)
        }
    }
}
