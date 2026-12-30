package com.sally.floatspace

import android.animation.ValueAnimator
import android.app.*
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.content.res.Configuration
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.SurfaceTexture
import android.graphics.drawable.GradientDrawable
import android.os.IBinder
import android.view.*
import android.view.animation.DecelerateInterpolator
import android.widget.*
import rikka.shizuku.Shizuku
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

class FloatService : Service() {
  private class Win(val component: String) {
    lateinit var root: View
    lateinit var lp: WindowManager.LayoutParams
    var displayId = -1
    var w = 0
    var h = 0
    var bubble: View? = null
    lateinit var box: View
    var homeX = 0
    var homeY = 0
    var full = false
    var refit: () -> Unit = {}
  }

  private var shell: IShell? = null
  private var orientation = 0
  private var binding = false
  private val windows = LinkedHashMap<String, Win>()
  private val pending = LinkedHashSet<String>()
  private val wm by lazy { getSystemService(WINDOW_SERVICE) as WindowManager }
  private val args by lazy {
    Shizuku.UserServiceArgs(ComponentName(packageName, ShellService::class.java.name))
      .daemon(false).processNameSuffix("shell").version(8)
  }
  private val conn = object : ServiceConnection {
    override fun onServiceConnected(n: ComponentName, b: IBinder) {
      shell = IShell.Stub.asInterface(b)
      safe { shell!!.prepare() }
      pending.forEach { open(it) }
      pending.clear()
    }
    override fun onServiceDisconnected(n: ComponentName) { stopSelf() }
  }

  override fun onBind(i: Intent?): IBinder? = null

  override fun onCreate() {
    super.onCreate()
    orientation = resources.configuration.orientation
    getSystemService(NotificationManager::class.java).createNotificationChannel(
      NotificationChannel("float", "FloatSpace", NotificationManager.IMPORTANCE_LOW))
    startForeground(1, Notification.Builder(this, "float")
      .setSmallIcon(android.R.drawable.ic_menu_view)
      .setContentTitle("FloatSpace aktif")
      .addAction(Notification.Action.Builder(null as Icon?, "Matikan", PendingIntent.getService(this, 0,
        Intent(this, FloatService::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)).build())
      .build())
  }

  override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
    if (i?.action == "stop") { stopSelf(); return START_NOT_STICKY }
    if (handle == null) addHandle()
    i?.getStringExtra("component")?.let { request(it) }
    return START_NOT_STICKY
  }

  private fun request(component: String) {
    if (shell != null) open(component) else {
      pending.add(component)
      bind()
    }
  }

  private fun bind() {
    if (!binding) { binding = true; Shizuku.bindUserService(args, conn) }
  }

  private var handle: View? = null
  private var panel: View? = null

  /** Gagang di tepi kanan: ketuk untuk buka sidebar. */
  private fun addHandle() {
    val v = View(this)
    v.background = GradientDrawable().apply { setColor(0xCC8B7CF6.toInt()); cornerRadius = dp(4).toFloat() }
    val lp = overlay(dp(8), dp(72))
    lp.gravity = Gravity.END or Gravity.CENTER_VERTICAL
    v.setOnClickListener { showPanel() }
    handle = v
    wm.addView(v, lp)
    bind()
  }

  private fun showPanel() {
    hidePanel()
    val col = LinearLayout(this)
    col.orientation = LinearLayout.VERTICAL
    col.setPadding(dp(10), dp(10), dp(10), dp(10))
    fun item(icon: Drawable, click: () -> Unit) {
      val v = ImageView(this)
      v.setImageDrawable(icon)
      v.setPadding(dp(4), dp(8), dp(4), dp(8))
      v.setOnClickListener { hidePanel(); click() }
      col.addView(v, LinearLayout.LayoutParams(dp(52), dp(60)))
    }
    getSharedPreferences("cfg", MODE_PRIVATE).getStringSet("side", emptySet())!!.sorted().forEach { c ->
      safe { item(packageManager.getActivityIcon(ComponentName.unflattenFromString(c)!!)) { request(c) } }
    }
    item(getDrawable(android.R.drawable.ic_input_add)!!) {
      startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
    val scroll = ScrollView(this)
    scroll.background = GradientDrawable().apply { setColor(0xF2111116.toInt()); cornerRadius = dp(20).toFloat() }
    scroll.addView(col)
    scroll.setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) hidePanel(); false }
    val lp = overlay(-2, -2)
    lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
    lp.gravity = Gravity.END or Gravity.CENTER_VERTICAL
    lp.x = dp(10)
    panel = scroll
    wm.addView(scroll, lp)
    scroll.translationX = dp(80).toFloat()
    scroll.animate().translationX(0f).setDuration(200).start()
  }

  private fun hidePanel() {
    panel?.let { wm.removeView(it) }
    panel = null
  }

  override fun onConfigurationChanged(c: Configuration) {
    super.onConfigurationChanged(c)
    val turned = c.orientation != orientation
    orientation = c.orientation
    if (turned) windows.values.forEach { it.refit() }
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
    val crop = statusBar.roundToInt()

    val view = TextureView(this)
    val frame = FrameLayout(this)
    frame.addView(view, FrameLayout.LayoutParams(win.w, win.h + crop))
    fun layout() {
      val v = view.layoutParams as FrameLayout.LayoutParams
      v.width = win.w; v.height = win.h + crop; v.topMargin = -crop
      view.layoutParams = v
      frame.layoutParams?.let { it.width = win.w; it.height = win.h; frame.layoutParams = it }
    }
    /** Samakan ukuran layar virtual dengan ukuran jendela. */
    fun commit() {
      view.surfaceTexture?.setDefaultBufferSize(win.w, win.h + crop)
      if (win.displayId >= 0) safe { shell?.resize(win.displayId, win.w, win.h + crop, dpi) }
    }

    var oldW = 0; var oldH = 0; var oldX = 0; var oldY = 0
    fun fitFull() {
      val d = resources.displayMetrics
      win.w = d.widthPixels
      win.h = d.heightPixels - (statusBar / 0.65f).roundToInt() - dp(28)
      lp.x = 0; lp.y = 0
    }
    fun applySize() {
      layout()
      wm.updateViewLayout(win.root, lp)
      commit()
    }
    fun toggleFull() {
      win.full = !win.full
      if (win.full) {
        oldW = win.w; oldH = win.h; oldX = lp.x; oldY = lp.y
        fitFull()
      } else { win.w = oldW; win.h = oldH; lp.x = oldX; lp.y = oldY }
      applySize()
    }
    win.refit = {
      val d = resources.displayMetrics
      val w = win.w
      win.w = win.h.coerceAtMost(d.widthPixels)
      win.h = w.coerceAtMost(d.heightPixels - dp(80))
      val ow = oldW; oldW = oldH; oldH = ow
      if (win.full) fitFull()
      applySize()
    }

    view.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
      private var surface: Surface? = null
      override fun onSurfaceTextureAvailable(st: SurfaceTexture, sw: Int, sh: Int) = safe {
        val vh = win.h + crop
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

    // Gagang bawah: usap atas = tutup, usap samping = back, tahan = pindah / bubble, tahan ke pojok kiri atas = bubble.
    val grip = FrameLayout(this)
    val pill = View(this)
    pill.background = GradientDrawable().apply { setColor(Color.LTGRAY); cornerRadius = dp(3).toFloat() }
    grip.addView(pill, FrameLayout.LayoutParams(dp(90), dp(5), Gravity.CENTER))

    val slop = ViewConfiguration.get(this).scaledTouchSlop
    var downX = 0f; var downY = 0f; var startX = 0; var startY = 0
    var held = false
    val hold = Runnable { held = true; grip.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS) }
    grip.setOnTouchListener { _, e ->
      val dx = e.rawX - downX; val dy = e.rawY - downY
      when (e.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
          downX = e.rawX; downY = e.rawY; startX = lp.x; startY = lp.y
          held = false
          grip.postDelayed(hold, 300)
        }
        MotionEvent.ACTION_MOVE -> {
          if (!held && hypot(dx, dy) > slop) grip.removeCallbacks(hold)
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
          else if (dy > dp(30) && dy > abs(dx)) toggleFull()
          else if (abs(dx) > dp(50) && abs(dx) > abs(dy)) safe { shell?.back(win.displayId) }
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
        MotionEvent.ACTION_DOWN -> {
          sizeW = win.w; sizeH = win.h; sx = e.rawX; sy = e.rawY
          view.animate().alpha(0.75f).setDuration(120).start()
        }
        MotionEvent.ACTION_MOVE -> {
          win.w = (sizeW + (e.rawX - sx).roundToInt()).coerceIn(dp(160), m.widthPixels)
          win.h = (sizeH + (e.rawY - sy).roundToInt()).coerceIn(dp(200), m.heightPixels - dp(80))
          layout()
        }
        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
          commit()
          view.animate().alpha(1f).setStartDelay(80).setDuration(220).withEndAction { view.animate().startDelay = 0 }.start()
        }
      }
      true
    }

    val box = LinearLayout(this)
    box.orientation = LinearLayout.VERTICAL
    box.background = GradientDrawable().apply { setColor(Color.rgb(17, 17, 22)); cornerRadius = dp(16).toFloat() }
    box.clipToOutline = true
    box.addView(frame, LinearLayout.LayoutParams(win.w, win.h))
    box.addView(grip, LinearLayout.LayoutParams(-1, dp(28)))
    layout()
    val container = FrameLayout(this)
    container.addView(box, FrameLayout.LayoutParams(-2, -2))
    win.box = box
    win.root = container
    box.alpha = 0f; box.scaleX = 0.8f; box.scaleY = 0.8f
    windows[component] = win
    wm.addView(container, lp)
    box.post { box.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(240)
      .setInterpolator(DecelerateInterpolator()).start() }
  }

  private fun dp(v: Int) = (v * resources.displayMetrics.density).roundToInt()

  private fun overlay(w: Int, h: Int) = WindowManager.LayoutParams(w, h,
    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
    PixelFormat.TRANSLUCENT).also { it.gravity = Gravity.TOP or Gravity.START }

  /** Geser posisi jendela dengan animasi. */
  private fun slide(win: Win, x: Int, y: Int) {
    val fromX = win.lp.x; val fromY = win.lp.y
    ValueAnimator.ofFloat(0f, 1f).apply {
      duration = 240
      interpolator = DecelerateInterpolator()
      addUpdateListener {
        if (!win.root.isAttachedToWindow) return@addUpdateListener
        val t = it.animatedValue as Float
        win.lp.x = fromX + ((x - fromX) * t).roundToInt()
        win.lp.y = fromY + ((y - fromY) * t).roundToInt()
        wm.updateViewLayout(win.root, win.lp)
      }
      start()
    }
  }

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
    win.bubble = icon
    icon.alpha = 0f; icon.scaleX = 0.3f; icon.scaleY = 0.3f
    wm.addView(icon, lp)
    win.homeX = win.lp.x; win.homeY = win.lp.y
    val box = win.box
    box.pivotX = 0f; box.pivotY = 0f
    val target = dp(56).toFloat() / box.width.coerceAtLeast(1)
    box.animate().scaleX(target).scaleY(target).alpha(0f).setDuration(240)
      .withEndAction { if (win.bubble != null) win.root.visibility = View.GONE }.start()
    slide(win, lp.x, lp.y)
    icon.animate().alpha(1f).scaleX(1f).scaleY(1f).setStartDelay(160).setDuration(160).start()
  }

  private fun restore(win: Win) {
    val icon = win.bubble ?: return
    win.bubble = null
    icon.animate().alpha(0f).scaleX(0.3f).scaleY(0.3f).setStartDelay(0).setDuration(140)
      .withEndAction { wm.removeView(icon) }.start()
    win.root.visibility = View.VISIBLE
    win.box.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(240).withEndAction(null).start()
    slide(win, win.homeX, win.homeY)
  }

  private fun close(win: Win) {
    if (windows.remove(win.component) == null) return
    win.box.animate().translationY(-dp(120).toFloat()).scaleX(0.85f).scaleY(0.85f).alpha(0f)
      .setDuration(200).withEndAction { finishClose(win) }.start()
  }

  private fun finishClose(win: Win) {
    if (win.root.isAttachedToWindow) wm.removeView(win.root)
    safe { shell?.release(win.displayId, win.component.substringBefore('/')) }
  }

  override fun onDestroy() {
    windows.values.forEach { w -> wm.removeView(w.root); w.bubble?.let { wm.removeView(it) } }
    windows.clear()
    hidePanel()
    handle?.let { wm.removeView(it) }
    if (binding) try { Shizuku.unbindUserService(args, conn, true) } catch (_: Exception) {}
    super.onDestroy()
  }
}
