package com.sally.floatspace

import android.app.*
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.SurfaceTexture
import android.graphics.drawable.GradientDrawable
import android.os.IBinder
import android.view.*
import android.widget.*
import rikka.shizuku.Shizuku
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

class FloatService : Service() {
  private class Win(val component: String) {
    lateinit var root: LinearLayout
    lateinit var lp: WindowManager.LayoutParams
    var displayId = -1
    var w = 0
    var h = 0
    var bubble: View? = null
  }

  private var shell: IShell? = null
  private var binding = false
  private val windows = LinkedHashMap<String, Win>()
  private val pending = LinkedHashSet<String>()
  private val wm by lazy { getSystemService(WINDOW_SERVICE) as WindowManager }
  private val args by lazy {
    Shizuku.UserServiceArgs(ComponentName(packageName, ShellService::class.java.name))
      .daemon(false).processNameSuffix("shell").version(7)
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

  /** Satu aplikasi = satu jendela. Kalau sudah ada, tampilkan / naikkan ke depan. */
  private fun open(component: String) {
    windows[component]?.let {
      if (it.bubble != null) restore(it) else { wm.removeView(it.root); wm.addView(it.root, it.lp) }
      return
    }
    val win = Win(component)
    val m = resources.displayMetrics
    win.w = (m.widthPixels * 0.62f).roundToInt()
    win.h = (m.heightPixels * 0.45f).roundToInt()
    val lp = overlay(-2, -2)
    lp.x = 40 + windows.size % 5 * 60; lp.y = 120 + windows.size % 5 * 140
    win.lp = lp
    val dpi = (m.densityDpi * 0.65f).roundToInt()
    // Aplikasi menyisakan ruang status bar walau layar virtual tidak punya: potong bagian itu.
    val sbId = resources.getIdentifier("status_bar_height", "dimen", "android")
    val statusBar = if (sbId > 0) resources.getDimensionPixelSize(sbId) * 0.65f else 0f
    val levels = floatArrayOf(1f, 1.5f, 2f, 0f)
    var level = 0
    fun crop() = (statusBar * levels[level]).roundToInt()

    val view = TextureView(this)
    val frame = FrameLayout(this)
    frame.addView(view, FrameLayout.LayoutParams(win.w, win.h + crop()))
    fun layout() {
      val v = view.layoutParams as FrameLayout.LayoutParams
      v.width = win.w; v.height = win.h + crop(); v.topMargin = -crop()
      view.layoutParams = v
      frame.layoutParams?.let { it.width = win.w; it.height = win.h; frame.layoutParams = it }
    }
    /** Samakan ukuran layar virtual dengan ukuran jendela. */
    fun commit() {
      view.surfaceTexture?.setDefaultBufferSize(win.w, win.h + crop())
      if (win.displayId >= 0) safe { shell?.resize(win.displayId, win.w, win.h + crop(), dpi) }
    }

    view.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
      private var surface: Surface? = null
      override fun onSurfaceTextureAvailable(st: SurfaceTexture, sw: Int, sh: Int) = safe {
        val vh = win.h + crop()
        st.setDefaultBufferSize(win.w, vh)
        val s = Surface(st)
        surface = s
        if (win.displayId < 0) {
          win.displayId = shell!!.create(s, win.w, vh, dpi)
          val out = shell!!.launch(win.displayId, component)
          if (out.contains("Error") || out.contains("Exception")) toast(out)
        } else shell!!.setSurface(win.displayId, s)
      }
      override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, sw: Int, sh: Int) {}
      override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
      override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
        safe { shell?.setSurface(win.displayId, null) }
        surface?.release()
        surface = null
        return true
      }
    }
    view.setOnTouchListener { _, e -> safe { shell?.touch(win.displayId, e) }; true }

    // Gagang bawah: usap atas = tutup, usap samping = back, tahan = pindah / bubble, ketuk 2x = potongan.
    val grip = FrameLayout(this)
    val pill = View(this)
    pill.background = GradientDrawable().apply { setColor(Color.LTGRAY); cornerRadius = dp(3).toFloat() }
    grip.addView(pill, FrameLayout.LayoutParams(dp(90), dp(5), Gravity.CENTER))

    val slop = ViewConfiguration.get(this).scaledTouchSlop
    var downX = 0f; var downY = 0f; var startX = 0; var startY = 0
    var held = false; var moved = false; var lastTap = 0L
    val hold = Runnable { held = true; grip.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS) }
    grip.setOnTouchListener { _, e ->
      val dx = e.rawX - downX; val dy = e.rawY - downY
      when (e.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
          downX = e.rawX; downY = e.rawY; startX = lp.x; startY = lp.y
          held = false; moved = false
          grip.postDelayed(hold, 300)
        }
        MotionEvent.ACTION_MOVE -> {
          if (!held && hypot(dx, dy) > slop) { moved = true; grip.removeCallbacks(hold) }
          if (held) {
            lp.x = startX + dx.roundToInt(); lp.y = startY + dy.roundToInt()
            wm.updateViewLayout(win.root, lp)
          }
        }
        MotionEvent.ACTION_UP -> {
          grip.removeCallbacks(hold)
          if (held) {
            if (e.rawX < m.widthPixels * 0.25f && e.rawY < m.heightPixels * 0.2f) minimize(win)
          } else if (-dy > dp(50) && -dy > abs(dx)) close(win)
          else if (abs(dx) > dp(50) && abs(dx) > abs(dy)) safe { shell?.back(win.displayId) }
          else if (!moved) {
            if (e.eventTime - lastTap < 350) { level = (level + 1) % levels.size; layout(); commit() }
            lastTap = e.eventTime
          }
        }
        MotionEvent.ACTION_CANCEL -> grip.removeCallbacks(hold)
      }
      true
    }

    val corner = TextView(this)
    corner.text = "◢"; corner.setTextColor(Color.LTGRAY); corner.gravity = Gravity.END or Gravity.CENTER_VERTICAL
    corner.setPadding(0, 0, dp(6), 0)
    grip.addView(corner, FrameLayout.LayoutParams(dp(48), -1, Gravity.END))
    var sizeW = 0; var sizeH = 0; var sx = 0f; var sy = 0f
    corner.setOnTouchListener { _, e ->
      when (e.actionMasked) {
        MotionEvent.ACTION_DOWN -> { sizeW = win.w; sizeH = win.h; sx = e.rawX; sy = e.rawY }
        MotionEvent.ACTION_MOVE -> {
          win.w = (sizeW + (e.rawX - sx).roundToInt()).coerceIn(dp(160), m.widthPixels)
          win.h = (sizeH + (e.rawY - sy).roundToInt()).coerceIn(dp(200), m.heightPixels - dp(80))
          layout()
        }
        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> commit()
      }
      true
    }

    val box = LinearLayout(this)
    box.orientation = LinearLayout.VERTICAL
    box.background = GradientDrawable().apply { setColor(Color.rgb(32, 32, 36)); cornerRadius = dp(16).toFloat() }
    box.clipToOutline = true
    box.addView(frame, LinearLayout.LayoutParams(win.w, win.h))
    box.addView(grip, LinearLayout.LayoutParams(-1, dp(28)))
    layout()
    win.root = box
    windows[component] = win
    wm.addView(box, lp)
  }

  private fun dp(v: Int) = (v * resources.displayMetrics.density).roundToInt()

  private fun overlay(w: Int, h: Int) = WindowManager.LayoutParams(w, h,
    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
    PixelFormat.TRANSLUCENT).also { it.gravity = Gravity.TOP or Gravity.START }

  private fun minimize(win: Win) {
    val icon = ImageView(this)
    safe { icon.setImageDrawable(packageManager.getActivityIcon(ComponentName.unflattenFromString(win.component)!!)) }
    val lp = overlay(dp(56), dp(56))
    lp.x = 0; lp.y = dp(80) + windows.values.count { it.bubble != null } * dp(64)
    val slop = ViewConfiguration.get(this).scaledTouchSlop
    var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var moved = false
    icon.setOnTouchListener { _, e ->
      val dx = e.rawX - downX; val dy = e.rawY - downY
      when (e.actionMasked) {
        MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; startX = lp.x; startY = lp.y; moved = false }
        MotionEvent.ACTION_MOVE -> if (moved || hypot(dx, dy) > slop) {
          moved = true
          lp.x = startX + dx.roundToInt(); lp.y = startY + dy.roundToInt()
          wm.updateViewLayout(icon, lp)
        }
        MotionEvent.ACTION_UP -> if (!moved) restore(win)
      }
      true
    }
    win.root.visibility = View.GONE
    win.bubble = icon
    wm.addView(icon, lp)
  }

  private fun restore(win: Win) {
    win.bubble?.let { wm.removeView(it) }
    win.bubble = null
    win.root.visibility = View.VISIBLE
  }

  private fun close(win: Win) {
    windows.remove(win.component)
    wm.removeView(win.root)
    safe { shell?.release(win.displayId, win.component.substringBefore('/')) }
    if (windows.isEmpty()) stopSelf()
  }

  override fun onDestroy() {
    windows.values.forEach { w -> wm.removeView(w.root); w.bubble?.let { wm.removeView(it) } }
    windows.clear()
    if (binding) try { Shizuku.unbindUserService(args, conn, true) } catch (_: Exception) {}
    super.onDestroy()
  }
}
