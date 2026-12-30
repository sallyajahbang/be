package com.sally.floatspace

import android.app.*
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.SurfaceTexture
import android.os.IBinder
import android.view.*
import android.widget.*
import rikka.shizuku.Shizuku
import kotlin.math.roundToInt

class FloatService : Service() {
  private class Win(val component: String) {
    lateinit var root: LinearLayout
    lateinit var lp: WindowManager.LayoutParams
    var displayId = -1
  }

  private var shell: IShell? = null
  private var binding = false
  private val windows = LinkedHashMap<String, Win>()
  private val pending = LinkedHashSet<String>()
  private val wm by lazy { getSystemService(WINDOW_SERVICE) as WindowManager }
  private val args by lazy {
    Shizuku.UserServiceArgs(ComponentName(packageName, ShellService::class.java.name))
      .daemon(false).processNameSuffix("shell").version(6)
  }
  private val conn = object : ServiceConnection {
    override fun onServiceConnected(n: ComponentName, b: IBinder) {
      shell = IShell.Stub.asInterface(b)
      pending.forEach { open(it) }
      pending.clear()
    }
    override fun onServiceDisconnected(n: ComponentName) { stopSelf() }
  }

  override fun onBind(i: Intent?): IBinder? = null

  override fun onCreate() {
    super.onCreate()
    getSystemService(NotificationManager::class.java).createNotificationChannel(
      NotificationChannel("float", "FloatSpace", NotificationManager.IMPORTANCE_LOW))
    startForeground(1, Notification.Builder(this, "float")
      .setSmallIcon(android.R.drawable.ic_menu_view)
      .setContentTitle("FloatSpace aktif").build())
  }

  override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
    val component = i?.getStringExtra("component") ?: return START_NOT_STICKY
    if (shell != null) open(component) else {
      pending.add(component)
      if (!binding) { binding = true; Shizuku.bindUserService(args, conn) }
    }
    return START_NOT_STICKY
  }

  private fun safe(block: () -> Unit) {
    try { block() } catch (e: Exception) { toast(e.toString()) }
  }

  private fun toast(s: String) = Toast.makeText(this, s.take(300), Toast.LENGTH_LONG).show()

  /** Satu aplikasi = satu jendela. Kalau sudah ada, naikkan ke depan. */
  private fun open(component: String) {
    windows[component]?.let { wm.removeView(it.root); wm.addView(it.root, it.lp); return }
    val win = Win(component)
    val m = resources.displayMetrics
    val w = (m.widthPixels * 0.62f).roundToInt()
    val h = (m.heightPixels * 0.45f).roundToInt()
    val lp = WindowManager.LayoutParams(-2, -2,
      WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
      WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
        WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED, PixelFormat.TRANSLUCENT)
    lp.gravity = Gravity.TOP or Gravity.START
    lp.x = 40 + windows.size % 5 * 60; lp.y = 120 + windows.size % 5 * 140
    win.lp = lp

    // Aplikasi menyisakan ruang status bar walau layar virtual tidak punya: potong bagian itu.
    val sbId = resources.getIdentifier("status_bar_height", "dimen", "android")
    val crop = if (sbId > 0) (resources.getDimensionPixelSize(sbId) * 0.65f).roundToInt() else 0
    val vh = h + crop * 2
    val view = TextureView(this)
    view.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
      private var surface: Surface? = null
      override fun onSurfaceTextureAvailable(st: SurfaceTexture, sw: Int, sh: Int) = safe {
        st.setDefaultBufferSize(w, vh)
        val s = Surface(st)
        surface = s
        if (win.displayId < 0) {
          win.displayId = shell!!.create(s, w, vh, (m.densityDpi * 0.65f).roundToInt())
          val out = shell!!.launch(win.displayId, component)
          if (out.contains("Error") || out.contains("Exception")) toast(out)
        } else shell!!.setSurface(win.displayId, s)
      }
      override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, sw: Int, sh: Int) {
        st.setDefaultBufferSize(w, vh)
      }
      override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
      override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
        safe { shell?.setSurface(win.displayId, null) }
        surface?.release()
        surface = null
        return true
      }
    }
    view.setOnTouchListener { _, e -> safe { shell?.touch(win.displayId, e) }; true }

    val bar = LinearLayout(this)
    bar.setBackgroundColor(Color.rgb(32, 32, 36))
    fun button(text: String, action: () -> Unit) {
      val b = TextView(this)
      b.text = text; b.textSize = 18f; b.setTextColor(Color.WHITE); b.setPadding(30, 16, 30, 16)
      b.setOnClickListener { action() }
      bar.addView(b)
    }
    val handle = TextView(this)
    val info = safeLabel(component)
    handle.text = "⠿ $info"; handle.textSize = 15f; handle.maxLines = 1
    handle.setTextColor(Color.LTGRAY); handle.setPadding(24, 20, 8, 16)
    bar.addView(handle, LinearLayout.LayoutParams(0, -2, 1f))
    val frame = FrameLayout(this)
    val viewLp = FrameLayout.LayoutParams(w, vh)
    viewLp.topMargin = -crop
    frame.addView(view, viewLp)

    // Potongan atas: 1x, 1.5x, 2x, mati
    var level = 0
    val levels = floatArrayOf(1f, 1.5f, 2f, 0f)
    fun applyCrop() {
      val c = (crop * levels[level]).roundToInt()
      viewLp.topMargin = -c
      view.layoutParams = viewLp
      frame.layoutParams?.let { it.height = vh - c; frame.layoutParams = it }
    }
    button("⇕") { level = (level + 1) % levels.size; applyCrop() }
    button("‹") { safe { shell?.back(win.displayId) } }
    button("—") { frame.visibility = if (frame.visibility == View.VISIBLE) View.GONE else View.VISIBLE }
    button("✕") { close(win) }

    var dx = 0f; var dy = 0f
    handle.setOnTouchListener { _, e ->
      if (e.actionMasked == MotionEvent.ACTION_DOWN) { dx = lp.x - e.rawX; dy = lp.y - e.rawY }
      if (e.actionMasked == MotionEvent.ACTION_MOVE) {
        lp.x = (e.rawX + dx).roundToInt(); lp.y = (e.rawY + dy).roundToInt()
        wm.updateViewLayout(win.root, lp)
      }
      true
    }

    val box = LinearLayout(this)
    box.orientation = LinearLayout.VERTICAL
    box.addView(bar, LinearLayout.LayoutParams(w, -2))
    box.addView(frame, LinearLayout.LayoutParams(w, vh - crop))
    win.root = box
    windows[component] = win
    wm.addView(box, lp)
  }

  private fun safeLabel(component: String): String = try {
    packageManager.getActivityInfo(ComponentName.unflattenFromString(component)!!, 0)
      .loadLabel(packageManager).toString()
  } catch (e: Exception) { component.substringBefore('/') }

  private fun close(win: Win) {
    windows.remove(win.component)
    wm.removeView(win.root)
    safe { shell?.release(win.displayId, win.component.substringBefore('/')) }
    if (windows.isEmpty()) stopSelf()
  }

  override fun onDestroy() {
    windows.values.forEach { wm.removeView(it.root) }
    windows.clear()
    if (binding) try { Shizuku.unbindUserService(args, conn, true) } catch (_: Exception) {}
    super.onDestroy()
  }
}
