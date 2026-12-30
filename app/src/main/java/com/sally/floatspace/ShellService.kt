package com.sally.floatspace

import android.content.Context
import android.content.ContextWrapper
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.SystemClock
import android.view.*
import kotlin.system.exitProcess

/** Jalan di proses shell (uid 2000) lewat Shizuku. */
class ShellService(private val base: Context) : IShell.Stub() {
  private var display: VirtualDisplay? = null

  private class ShellContext(c: Context) : ContextWrapper(c) {
    override fun getPackageName() = "com.android.shell"
    override fun getOpPackageName() = "com.android.shell"
  }

  private val input by lazy {
    val c = Class.forName("android.hardware.input.InputManager")
    c.getMethod("getInstance").invoke(null)!!
  }

  override fun create(surface: Surface, w: Int, h: Int, dpi: Int): Int {
    val ctor = DisplayManager::class.java.getDeclaredConstructor(Context::class.java)
    ctor.isAccessible = true
    val dm = ctor.newInstance(ShellContext(base))
    // PUBLIC | PRESENTATION | OWN_CONTENT_ONLY | SUPPORTS_TOUCH
    val flags = 1 or 2 or 8 or (1 shl 6)
    display = dm.createVirtualDisplay("FloatSpace", w, h, dpi, surface, flags)
    return display!!.display.displayId
  }

  override fun setSurface(surface: Surface?) { display?.surface = surface }

  override fun launch(component: String): String {
    val id = display?.display?.displayId ?: return "display belum ada"
    val p = ProcessBuilder("am", "start", "-S", "--display", "$id", "-n", component)
      .redirectErrorStream(true).start()
    return p.inputStream.bufferedReader().readText()
  }

  private fun inject(e: InputEvent) {
    val id = display?.display?.displayId ?: return
    e.javaClass.getMethod("setDisplayId", Int::class.javaPrimitiveType).invoke(e, id)
    input.javaClass.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)
      .invoke(input, e, 0)
  }

  override fun touch(e: MotionEvent) {
    val n = e.pointerCount
    val props = Array(n) { i -> MotionEvent.PointerProperties().also { e.getPointerProperties(i, it) } }
    val coords = Array(n) { i -> MotionEvent.PointerCoords().also { e.getPointerCoords(i, it) } }
    val copy = MotionEvent.obtain(e.downTime, e.eventTime, e.action, n, props, coords,
      0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
    inject(copy)
    copy.recycle()
  }

  override fun back() {
    val t = SystemClock.uptimeMillis()
    for (action in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
      inject(KeyEvent(t, t, action, KeyEvent.KEYCODE_BACK, 0, 0, -1, 0, 0, InputDevice.SOURCE_KEYBOARD))
    }
  }

  override fun release() { display?.release(); display = null }
  override fun destroy() { release(); exitProcess(0) }
}
