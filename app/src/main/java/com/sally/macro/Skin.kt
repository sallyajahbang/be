package com.sally.macro

import android.content.Context
import android.graphics.*
import android.graphics.drawable.Drawable
import java.io.File

// latar dengan gambar pilihan pengguna (center crop) + lapisan gelap supaya teks terbaca
class Skin(private val bmp: Bitmap?, private val radius: Float) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    override fun draw(c: Canvas) {
        val r = RectF(bounds)
        paint.shader = null; paint.color = 0xFF000000.toInt()
        c.drawRoundRect(r, radius, radius, paint)
        val b = bmp ?: return
        val k = maxOf(r.width() / b.width, r.height() / b.height)
        paint.shader = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply {
                setScale(k, k)
                postTranslate(r.centerX() - b.width * k / 2, r.centerY() - b.height * k / 2)
            })
        }
        c.drawRoundRect(r, radius, radius, paint)
        paint.shader = null; paint.color = 0x99000000.toInt()
        c.drawRoundRect(r, radius, radius, paint)
    }

    override fun setAlpha(a: Int) {}
    override fun setColorFilter(f: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT

    companion object {
        private var cache: Bitmap? = null
        private var stamp = 0L

        fun file(c: Context) = File(c.filesDir, "background")

        fun of(c: Context, radius: Float): Skin {
            val f = file(c)
            if (f.lastModified() != stamp) {
                stamp = f.lastModified()
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(f.path, o)
                o.inSampleSize = 1
                while (maxOf(o.outWidth, o.outHeight) / o.inSampleSize > 1600) o.inSampleSize *= 2
                o.inJustDecodeBounds = false
                cache = if (stamp == 0L) null else BitmapFactory.decodeFile(f.path, o)
            }
            return Skin(cache, radius)
        }
    }
}
