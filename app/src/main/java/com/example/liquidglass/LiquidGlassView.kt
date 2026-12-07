package com.example.liquidglass

import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLSurfaceView
import android.util.AttributeSet
import android.view.MotionEvent
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/** Menggambar latar + satu panel kaca. Semua ukuran dalam dp. */
class LiquidGlassView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : GLSurfaceView(context, attrs), GLSurfaceView.Renderer {

    private val density = resources.displayMetrics.density

    @Volatile var glassWidth = 280f
    @Volatile var glassHeight = 160f
    @Volatile var cornerRadius = 56f
    @Volatile var bezel = 40f        // lebar zona distorsi
    @Volatile var strength = 32f     // kekuatan pembiasan
    @Volatile var chroma = 0.08f
    @Volatile var tint = 0f
    @Volatile var dim = 0f
    var draggable = true             // false = panel selalu di tengah

    @Volatile private var centerX = -1f   // px
    @Volatile private var centerY = -1f
    @Volatile private var backdrop: Bitmap? = null
    @Volatile private var dirty = false
    private var handle = 0L
    private var lastX = 0f
    private var lastY = 0f

    init {
        setEGLContextClientVersion(3)
        setRenderer(this)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    /** Jangan recycle() bitmap ini; dipakai ulang bila EGL context dibuat lagi. */
    fun setBackgroundBitmap(bitmap: Bitmap) {
        backdrop = if (bitmap.config == Bitmap.Config.ARGB_8888) bitmap
                     else bitmap.copy(Bitmap.Config.ARGB_8888, false)
        dirty = true
        requestRender()
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        if (handle != 0L) NativeGlass.destroy(handle)
        handle = NativeGlass.create()
        dirty = true
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        NativeGlass.resize(handle, width, height)
        if (centerX < 0f || !draggable) { centerX = width / 2f; centerY = height / 2f }
    }

    override fun onDrawFrame(gl: GL10?) {
        if (dirty) {
            dirty = false
            backdrop?.let { NativeGlass.setBackground(handle, it) }
        }
        NativeGlass.draw(
            handle, centerX, centerY,
            glassWidth * density / 2, glassHeight * density / 2,
            cornerRadius * density, bezel * density, strength * density, chroma, tint, dim
        )
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!draggable) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { lastX = event.x; lastY = event.y }
            MotionEvent.ACTION_MOVE -> {
                centerX += event.x - lastX
                centerY += event.y - lastY
                lastX = event.x
                lastY = event.y
                requestRender()
            }
        }
        return true
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()   // GL thread sudah berhenti setelah ini
        if (handle != 0L) NativeGlass.destroy(handle)
        handle = 0L
    }
}
