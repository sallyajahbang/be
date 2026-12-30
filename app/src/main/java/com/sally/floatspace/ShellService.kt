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
  private val displays = HashMap<Int, VirtualDisplay>()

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
    val d = dm.createVirtualDisplay("FloatSpace-${System.nanoTime()}", w, h, dpi, surface, flags)
    displays[d.display.displayId] = d
    modeError = forceFullscreen(d.display.displayId)
    return d.display.displayId
  }

  private var modeError = ""

  /** Set windowing mode layar virtual ke fullscreen (1), supaya tidak ada caption freeform. */
  private fun forceFullscreen(id: Int): String = try {
    val binder = Class.forName("android.os.ServiceManager")
      .getMethod("getService", String::class.java).invoke(null, "window")
    val wm = Class.forName("android.view.IWindowManager\$Stub")
      .getMethod("asInterface", android.os.IBinder::class.java).invoke(null, binder)!!
    val int = Int::class.javaPrimitiveType
    wm.javaClass.getMethod("setWindowingMode", int, int).invoke(wm, id, 1)
    ""
  } catch (e: Exception) {
    "Error set mode: ${e.cause ?: e}\n"
  }

  private val owners = java.util.concurrent.ConcurrentHashMap<Int, String>() // displayId -> package

  /** Tarik kembali aplikasi yang "kabur" ke layar utama saat pindah activity. */
  private val watcher = java.util.concurrent.Executors.newSingleThreadScheduledExecutor().apply {
    scheduleWithFixedDelay({ pullBack() }, 500, 500, java.util.concurrent.TimeUnit.MILLISECONDS)
  }

  private fun pullBack() {
    if (owners.isEmpty()) return
    try {
      val atm = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null)!!
      val stacks = atm.javaClass.getMethod("getAllStackInfos").invoke(atm) as List<*>
      val int = Int::class.javaPrimitiveType
      for (st in stacks) {
        val c = st!!.javaClass
        if (c.getField("displayId").getInt(st) != 0 || !c.getField("visible").getBoolean(st)) continue
        val names = c.getField("taskNames").get(st) as Array<*>
        val pkg = (names.lastOrNull() as? String)?.substringBefore('/') ?: continue
        val target = owners.entries.firstOrNull { it.value == pkg }?.key ?: continue
        atm.javaClass.getMethod("moveStackToDisplay", int, int)
          .invoke(atm, c.getField("stackId").getInt(st), target)
      }
    } catch (e: Exception) {
      android.util.Log.w("FloatSpace", "pullBack", e)
    }
  }

  override fun resize(id: Int, w: Int, h: Int, dpi: Int) { displays[id]?.resize(w, h, dpi) }

  override fun prepare() {
    ProcessBuilder("settings", "put", "global", "force_resizable_activities", "1").start().waitFor()
  }

  override fun setSurface(id: Int, surface: Surface?) { displays[id]?.surface = surface }

  override fun launch(id: Int, component: String): String {
    if (id !in displays) return "display belum ada"
    owners[id] = component.substringBefore('/')
    val p = ProcessBuilder("am", "start", "-S", "--display", "$id", "--windowingMode", "1", "-n", component)
      .redirectErrorStream(true).start()
    return modeError + p.inputStream.bufferedReader().readText()
  }

  private fun inject(id: Int, e: InputEvent) {
    if (id !in displays) return
    e.javaClass.getMethod("setDisplayId", Int::class.javaPrimitiveType).invoke(e, id)
    input.javaClass.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)
      .invoke(input, e, 0)
  }

  override fun touch(id: Int, e: MotionEvent) {
    val n = e.pointerCount
    val props = Array(n) { i -> MotionEvent.PointerProperties().also { e.getPointerProperties(i, it) } }
    val coords = Array(n) { i -> MotionEvent.PointerCoords().also { e.getPointerCoords(i, it) } }
    val copy = MotionEvent.obtain(e.downTime, e.eventTime, e.action, n, props, coords,
      0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
    inject(id, copy)
    copy.recycle()
  }

  override fun back(id: Int) {
    val t = SystemClock.uptimeMillis()
    for (action in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
      inject(id, KeyEvent(t, t, action, KeyEvent.KEYCODE_BACK, 0, 0, -1, 0, 0, InputDevice.SOURCE_KEYBOARD))
    }
  }

  @Synchronized override fun release(id: Int, pkg: String) {
    owners.remove(id)
    ProcessBuilder("am", "force-stop", pkg).start().waitFor()
    displays.remove(id)?.release()
  }
  override fun destroy() { displays.values.forEach { it.release() }; exitProcess(0) }
}
