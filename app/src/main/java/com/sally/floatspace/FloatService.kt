package com.sally.floatspace

import android.app.*
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.IBinder
import android.view.*
import android.widget.*
import rikka.shizuku.Shizuku
import kotlin.math.roundToInt

class FloatService : Service() {
  private var shell: IShell? = null
  private var root: LinearLayout? = null
  private var screen: SurfaceView? = null
  private var component = ""
  private var displayId = -1
  private val wm by lazy { getSystemService(WINDOW_SERVICE) as WindowManager }
  private val args by lazy {
    Shizuku.UserServiceArgs(ComponentName(packageName, ShellService::class.java.name))
      .daemon(false).processNameSuffix("shell").version(1)
  }
  private val conn = object : ServiceConnection {
    override fun onServiceConnected(n: ComponentName, b: IBinder) {
      shell = IShell.Stub.asInterface(b)
      showWindow()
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
    component = i?.getStringExtra("component") ?: return START_NOT_STICKY
    if (shell == null) Shizuku.bindUserService(args, conn) else launch()
    return START_NOT_STICKY
  }

  private fun launch() = safe {
    val out = shell!!.launch(component)
    if (out.contains("Error") || out.contains("Exception")) toast(out)
  }

  private fun safe(block: () -> Unit) {
    try { block() } catch (e: Exception) { toast(e.toString()) }
  }

  private fun toast(s: String) = Toast.makeText(this, s.take(300), Toast.LENGTH_LONG).show()

  private fun showWindow() {
    if (root != null) return launch()
    val m = resources.displayMetrics
    val w = (m.widthPixels * 0.72f).roundToInt()
    val h = (m.heightPixels * 0.6f).roundToInt()
    val lp = WindowManager.LayoutParams(-2, -2,
      WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
      WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT)
    lp.gravity = Gravity.TOP or Gravity.START
    lp.x = 60; lp.y = 160

    val view = SurfaceView(this)
    screen = view
    view.holder.setFixedSize(w, h)
    view.holder.addCallback(object : SurfaceHolder.Callback {
      override fun surfaceCreated(holder: SurfaceHolder) {}
      override fun surfaceChanged(holder: SurfaceHolder, f: Int, sw: Int, sh: Int) = safe {
        if (displayId < 0) {
          displayId = shell!!.create(holder.surface, w, h, (m.densityDpi * 0.75f).roundToInt())
          launch()
        } else shell!!.setSurface(holder.surface)
      }
      override fun surfaceDestroyed(holder: SurfaceHolder) = safe { shell?.setSurface(null) }
    })
    view.setOnTouchListener { _, e -> safe { shell?.touch(e) }; true }

    val bar = LinearLayout(this)
    bar.setBackgroundColor(Color.rgb(32, 32, 36))
    fun button(text: String, action: (TextView) -> Unit) = TextView(this).also { b ->
      b.text = text; b.textSize = 18f; b.setTextColor(Color.WHITE); b.setPadding(36, 18, 36, 18)
      b.setOnClickListener { action(b) }
      bar.addView(b)
    }
    val handle = TextView(this)
    handle.text = "⠿"; handle.textSize = 18f; handle.setTextColor(Color.GRAY); handle.setPadding(36, 18, 36, 18)
    bar.addView(handle, LinearLayout.LayoutParams(0, -2, 1f))
    button("‹") { safe { shell?.back() } }
    button("—") { view.visibility = if (view.visibility == View.VISIBLE) View.GONE else View.VISIBLE }
    button("✕") { stopSelf() }

    var dx = 0f; var dy = 0f
    handle.setOnTouchListener { _, e ->
      if (e.actionMasked == MotionEvent.ACTION_DOWN) { dx = lp.x - e.rawX; dy = lp.y - e.rawY }
      if (e.actionMasked == MotionEvent.ACTION_MOVE) {
        lp.x = (e.rawX + dx).roundToInt(); lp.y = (e.rawY + dy).roundToInt()
        root?.let { wm.updateViewLayout(it, lp) }
      }
      true
    }

    val box = LinearLayout(this)
    box.orientation = LinearLayout.VERTICAL
    box.addView(bar, LinearLayout.LayoutParams(w, -2))
    box.addView(view, LinearLayout.LayoutParams(w, h))
    root = box
    wm.addView(box, lp)
  }

  override fun onDestroy() {
    root?.let { wm.removeView(it) }
    root = null
    if (shell != null) try { Shizuku.unbindUserService(args, conn, true) } catch (_: Exception) {}
    super.onDestroy()
  }
}
