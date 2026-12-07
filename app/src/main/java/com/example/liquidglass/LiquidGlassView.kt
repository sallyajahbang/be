package com.example.liquidglass

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Rect
import android.opengl.GLSurfaceView
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.Window
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * Kaca live seukuran view ini. Isi [source] di belakangnya disalin terus-menerus.
 * View ini HARUS berada di window lain (mis. Dialog), agar tidak menyalin dirinya sendiri.
 */
@SuppressLint("ViewConstructor")
class LiquidGlassView(context: Context, private val source: Window) :
    GLSurfaceView(context), GLSurfaceView.Renderer {

    private val density = resources.displayMetrics.density

    @Volatile var cornerRadius = 56f   // dp
    @Volatile var bezel = 48f          // dp, lebar zona distorsi
    @Volatile var strength = 40f       // dp, kekuatan pembiasan

    private val main = Handler(Looper.getMainLooper())
    private var handle = 0L
    private var shot: Bitmap? = null
    @Volatile private var running = false
    private val captureTask = Runnable { capture() }

    init {
        setEGLContextClientVersion(3)
        setEGLConfigChooser(8, 8, 8, 8, 0, 0)      // butuh alpha untuk sudut transparan
        holder.setFormat(PixelFormat.TRANSLUCENT)
        setRenderer(this)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        running = true
        postOnAnimation(captureTask)
    }

    private fun retry() {
        if (running) postDelayed(captureTask, 32)
    }

    // Salin area di belakang view ini -> unggah ke GPU -> gambar -> ulangi.
    private fun capture() {
        if (!running) return
        if (width == 0 || height == 0) return retry()

        val mine = IntArray(2).also { getLocationOnScreen(it) }
        val base = IntArray(2).also { source.decorView.getLocationOnScreen(it) }
        val left = mine[0] - base[0]
        val top = mine[1] - base[1]
        val area = Rect(left, top, left + width, top + height)

        val bmp = shot?.takeIf { it.width == width && it.height == height }
            ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { shot = it }

        try {
            PixelCopy.request(source, area, bmp, { result ->
                if (!running) return@request
                if (result != PixelCopy.SUCCESS) {
                    retry()
                } else {
                    // Salinan berikutnya baru diminta setelah unggahan selesai
                    queueEvent {
                        NativeGlass.setBackground(handle, bmp)
                        requestRender()
                        post { if (running) postOnAnimation(captureTask) }
                    }
                }
            }, main)
        } catch (e: IllegalArgumentException) {
            retry()   // surface window sumber belum siap
        }
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        if (handle != 0L) NativeGlass.destroy(handle)
        handle = NativeGlass.create()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        NativeGlass.resize(handle, width, height)
    }

    override fun onDrawFrame(gl: GL10?) {
        NativeGlass.draw(handle, cornerRadius * density, bezel * density, strength * density)
    }

    override fun onDetachedFromWindow() {
        running = false
        removeCallbacks(captureTask)
        super.onDetachedFromWindow()   // GL thread sudah berhenti setelah ini
        if (handle != 0L) NativeGlass.destroy(handle)
        handle = 0L
    }
}
