package com.sally.macro

import android.app.*
import android.content.*
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.drawable.GradientDrawable
import android.os.*
import android.view.*
import android.widget.*
import rikka.shizuku.Shizuku
import kotlin.math.abs

class OverlayService : Service() {
    private lateinit var wm: WindowManager
    private lateinit var prefs: SharedPreferences
    private var macro: IMacro? = null
    private var editing = false
    private var active = false
    private var open = false
    private var speed = 30

    private lateinit var panel: LinearLayout
    private lateinit var panelLp: WindowManager.LayoutParams
    private lateinit var trigger: Marker
    private lateinit var pull: Marker

    private class Marker(val view: TextView, val lp: WindowManager.LayoutParams, val key: String,
                         val dx: Float, val dy: Float)

    private val args by lazy {
        Shizuku.UserServiceArgs(ComponentName(packageName, MacroService::class.java.name))
            .daemon(false).processNameSuffix("macro").version(2)
    }
    private val conn = object : ServiceConnection {
        override fun onServiceConnected(n: ComponentName, b: IBinder) { macro = IMacro.Stub.asInterface(b) }
        override fun onServiceDisconnected(n: ComponentName) { macro = null; active = false; draw() }
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("p", "Panel", NotificationManager.IMPORTANCE_LOW))
        startForeground(1, Notification.Builder(this, "p").setContentTitle("Sally Macro aktif")
            .setSmallIcon(android.R.drawable.ic_menu_edit).build())
        wm = getSystemService(WindowManager::class.java)
        prefs = getSharedPreferences("cfg", MODE_PRIVATE)
        speed = prefs.getInt("speed", 30)
        Shizuku.bindUserService(args, conn)

        trigger = marker("t", "PEMICU", Color.RED, 0.85f, 0.65f)
        pull = marker("p", "GESER ↓", Color.GREEN, 0.65f, 0.35f)
        panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        panelLp = params(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT)
        panelLp.y = 100
        wm.addView(panel, panelLp)
        draw()
    }

    private fun screen() = Point().also { wm.defaultDisplay.getRealSize(it) }

    private fun params(w: Int, h: Int) = WindowManager.LayoutParams(w, h,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT).apply {
        gravity = Gravity.TOP or Gravity.LEFT
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
    }

    private fun drag(v: View, lp: WindowManager.LayoutParams, root: View, allowed: () -> Boolean, tap: () -> Unit) {
        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0; var moved = false
        v.setOnTouchListener { _, e ->
            val x = e.rawX - sx; val y = e.rawY - sy
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = lp.x; oy = lp.y; moved = false }
                MotionEvent.ACTION_MOVE -> if (allowed() && (moved || abs(x) > 12 || abs(y) > 12)) {
                    moved = true; lp.x = ox + x.toInt(); lp.y = oy + y.toInt(); wm.updateViewLayout(root, lp)
                }
                MotionEvent.ACTION_UP -> if (!moved) tap()
            }
            true
        }
    }

    private fun marker(key: String, label: String, color: Int, dx: Float, dy: Float): Marker {
        val v = TextView(this).apply {
            text = label; textSize = 11f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL; setColor(color and 0x55FFFFFF); setStroke(3, color)
            }
        }
        val lp = params(0, 0)
        drag(v, lp, v, { editing }) {}
        return Marker(v, lp, key, dx, dy).also { place(it, true) }
    }

    // ukuran dan posisi disimpan sebagai pecahan layar landscape
    private fun place(m: Marker, add: Boolean) {
        val s = screen(); val w = maxOf(s.x, s.y); val h = minOf(s.x, s.y)
        val d = (h * 0.24f).toInt()
        m.lp.width = d; m.lp.height = d
        m.lp.x = (prefs.getFloat(m.key + "x", m.dx) * w).toInt() - d / 2
        m.lp.y = (prefs.getFloat(m.key + "y", m.dy) * h).toInt() - d / 2
        m.lp.flags = if (editing) m.lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            else m.lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        m.view.visibility = if (editing) View.VISIBLE else View.GONE
        if (add) wm.addView(m.view, m.lp) else wm.updateViewLayout(m.view, m.lp)
    }

    private fun save() {
        val s = screen()
        val e = prefs.edit().putInt("speed", speed)
        for (m in listOf(trigger, pull)) {
            e.putFloat(m.key + "x", ((m.lp.x + m.lp.width / 2f) / s.x).coerceIn(0f, 1f))
            e.putFloat(m.key + "y", ((m.lp.y + m.lp.height / 2f) / s.y).coerceIn(0f, 1f))
        }
        e.apply()
    }

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()

    private fun setActive(on: Boolean) {
        val m = macro ?: return toast("Shizuku belum tersambung")
        try {
            if (!on) { m.stop(); active = false; return }
            val rot = wm.defaultDisplay.rotation
            if (rot != Surface.ROTATION_90 && rot != Surface.ROTATION_270) return toast("Aktifkan saat landscape")
            fun pct(k: String, d: Float) = (prefs.getFloat(k, d) * 100).toInt().toString()
            m.start(arrayOf(applicationInfo.nativeLibraryDir + "/libmerger.so",
                pct("tx", 0.85f), pct("ty", 0.65f), pct("px", 0.65f), pct("py", 0.35f),
                "$speed", if (rot == Surface.ROTATION_270) "1" else "0"))
            active = true
            toast("Angkat jari 1 detik")
            Handler(Looper.getMainLooper()).postDelayed({
                val st = macro?.status()
                if (active && st != "jalan") { active = false; draw(); toast("Gagal: $st") }
            }, 2000)
        } catch (e: RemoteException) { active = false; toast("Service terputus") }
    }

    private fun draw() {
        panel.removeAllViews()
        fun item(label: String, color: Int, action: () -> Unit): TextView {
            val t = TextView(this).apply {
                text = label; textSize = 13f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
                setPadding(28, 18, 28, 18)
                background = GradientDrawable().apply { cornerRadius = 20f; setColor(color) }
                setOnClickListener { action(); draw() }
            }
            panel.addView(t, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 6 })
            return t
        }
        val dark = 0xCC222222.toInt()
        val head = item(if (active) "● ON" else "☰", if (active) 0xCCB71C1C.toInt() else dark) {}
        drag(head, panelLp, panel, { true }) { open = !open; draw() }
        if (!open) return
        if (!editing) {
            item(if (active) "Matikan" else "Aktifkan", dark) { setActive(!active) }
            item("Edit", dark) {
                if (screen().x < screen().y) toast("Edit saat landscape")
                else {
                    if (active) setActive(false)
                    editing = true; place(trigger, false); place(pull, false)
                }
            }
        } else {
            item("Sensitivitas: $speed", dark) {}
            item("+ 5", dark) { speed = (speed + 5).coerceAtMost(100) }
            item("− 5", dark) { speed = (speed - 5).coerceAtLeast(0) }
            item("Simpan", 0xCC2E7D32.toInt()) {
                save(); editing = false; place(trigger, false); place(pull, false)
            }
        }
    }

    override fun onDestroy() {
        try { macro?.stop(); Shizuku.unbindUserService(args, conn, true) } catch (_: Exception) {}
        listOf(panel, trigger.view, pull.view).forEach { wm.removeView(it) }
        super.onDestroy()
    }
}
