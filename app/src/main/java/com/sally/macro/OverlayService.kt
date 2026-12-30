package com.sally.macro

import android.app.*
import android.content.pm.PackageManager
import android.content.*
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.*
import android.view.*
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import rikka.shizuku.Shizuku
import kotlin.math.abs
import kotlin.math.hypot

class OverlayService : Service() {
    private lateinit var wm: WindowManager
    private lateinit var prefs: SharedPreferences
    private var macro: IMacro? = null
    private var editing = false
    private var active = false
    private var open = false
    private var cur = 0
    private var popup: View? = null
    private val markers = mutableListOf<Marker>()
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var presets: JSONArray

    private lateinit var panel: LinearLayout
    private lateinit var panelLp: WindowManager.LayoutParams

    private class Marker(val view: View, val lp: WindowManager.LayoutParams, val obj: JSONObject,
                         val kx: String, val ky: String)

    private val args by lazy {
        Shizuku.UserServiceArgs(ComponentName(packageName, MacroService::class.java.name))
            .daemon(false).processNameSuffix("macro").version(4)
    }
    private val conn = object : ServiceConnection {
        override fun onServiceConnected(n: ComponentName, b: IBinder) { macro = IMacro.Stub.asInterface(b) }
        override fun onServiceDisconnected(n: ComponentName) { macro = null; active = false; draw() }
    }

    // perbarui label preset aktif
    private val watch = object : Runnable {
        override fun run() {
            if (!active) return
            val st = try { macro?.status() } catch (_: RemoteException) { null } ?: "service mati"
            if (st.startsWith("jalan")) {
                (panel.getChildAt(0) as? TextView)?.text = "● S" + st.substringAfter(' ')
            } else if (st != "mulai") { active = false; draw(); toast("Gagal: $st"); return }
            ui.postDelayed(this, 500)
        }
    }

    private var lastRot = 0

    // tombol power = jalan keluar darurat kalau layar sentuh tidak merespons
    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (active) { setActive(false); draw() }
        }
    }

    private val rotation = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) {}
        override fun onDisplayRemoved(id: Int) {}
        override fun onDisplayChanged(id: Int) {
            val rot = wm.defaultDisplay.rotation
            if (id != Display.DEFAULT_DISPLAY || rot == lastRot) return
            lastRot = rot
            closePopup()
            // posisi penanda tidak berlaku lagi, buang tanpa disimpan
            markers.forEach { wm.removeView(it.view) }
            markers.clear(); editing = false
            if (active) setActive(rot == Surface.ROTATION_90 || rot == Surface.ROTATION_270)
            draw()
        }
    }

    private fun bind() {
        try {
            if (Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED)
                Shizuku.bindUserService(args, conn)
        } catch (e: Exception) { toast("Gagal menyambung Shizuku") }
    }

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int) = START_NOT_STICKY

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("p", "Panel", NotificationManager.IMPORTANCE_LOW))
        startForeground(1, Notification.Builder(this, "p").setContentTitle("Sally Macro aktif")
            .setSmallIcon(android.R.drawable.ic_menu_edit).build())
        wm = getSystemService(WindowManager::class.java)
        prefs = getSharedPreferences("cfg", MODE_PRIVATE)
        presets = JSONArray(prefs.getString("presets", "[]"))
        if (presets.length() == 0) addPreset()
        bind()
        lastRot = wm.defaultDisplay.rotation
        getSystemService(DisplayManager::class.java).registerDisplayListener(rotation, ui)
        registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF))
        panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        panelLp = params(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT)
        panelLp.y = 100
        wm.addView(panel, panelLp)
        draw()
    }

    private fun newTrigger() = JSONObject().put("mode", 0).put("val", 30)
        .put("tx", 0.85).put("ty", 0.65).put("px", 0.65).put("py", 0.35)

    private fun addPreset() {
        val (x, y) = freeSpot(-1)
        presets.put(JSONObject().put("sx", x).put("sy", y)
            .put("t", JSONArray().put(newTrigger())))
        save()
    }

    // zona ganti senjata tidak boleh bertumpuk dengan preset lain
    private fun overlaps(x: Double, y: Double, skip: Int): Boolean {
        val s = screen()
        val aspect = maxOf(s.x, s.y).toDouble() / minOf(s.x, s.y)
        return (0 until presets.length()).any {
            val p = presets.getJSONObject(it)
            it != skip && hypot((x - p.getDouble("sx")) * aspect, y - p.getDouble("sy")) < 0.16
        }
    }

    private fun freeSpot(skip: Int): Pair<Double, Double> =
        listOf(0.9, 0.72, 0.54).flatMap { y -> listOf(0.4, 0.5, 0.6, 0.7, 0.3).map { it to y } }
            .first { !overlaps(it.first, it.second, skip) }

    private fun save() = prefs.edit().putString("presets", presets.toString()).apply()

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

    private fun marker(label: String, color: Int, obj: JSONObject, kx: String, ky: String) {
        val v = TextView(this).apply {
            text = label; textSize = 11f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL; setColor(color and 0x55FFFFFF); setStroke(3, color)
            }
        }
        val s = screen(); val d = (s.y * 0.16f).toInt()
        val lp = params(d, d)
        lp.x = (obj.getDouble(kx) * s.x).toInt() - d / 2
        lp.y = (obj.getDouble(ky) * s.y).toInt() - d / 2
        drag(v, lp, v, { true }) {}
        wm.addView(v, lp)
        markers.add(Marker(v, lp, obj, kx, ky))
    }

    private fun showMarkers() {
        editing = true
        val p = presets.getJSONObject(cur); val t = p.getJSONArray("t")
        marker("SENJATA ${cur + 1}", Color.CYAN, p, "sx", "sy")
        for (i in 0 until t.length()) {
            val g = t.getJSONObject(i)
            marker("PEMICU ${i + 1}", Color.RED, g, "tx", "ty")
            marker(if (g.getInt("mode") == 0) "GESER ${i + 1}" else "TEMBAK ${i + 1}",
                Color.GREEN, g, "px", "py")
        }
    }

    private fun savePositions() {
        val s = screen()
        for (m in markers) {
            m.obj.put(m.kx, ((m.lp.x + m.lp.width / 2.0) / s.x).coerceIn(0.0, 1.0))
            m.obj.put(m.ky, ((m.lp.y + m.lp.height / 2.0) / s.y).coerceIn(0.0, 1.0))
            wm.removeView(m.view)
        }
        markers.clear(); editing = false
        val p = presets.getJSONObject(cur)
        if (overlaps(p.getDouble("sx"), p.getDouble("sy"), cur)) {
            val (x, y) = freeSpot(cur)
            p.put("sx", x).put("sy", y)
            toast("Zona SENJATA ${cur + 1} bertumpuk, dipindahkan")
        }
        save()
    }

    private fun closePopup() { popup?.let { wm.removeView(it) }; popup = null }

    private fun showPopup() {
        closePopup()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(30, 20, 30, 20)
        }
        fun row() = LinearLayout(this).also { box.addView(it) }
        fun button(to: LinearLayout, label: String, action: () -> Unit) =
            to.addView(Button(this).apply { text = label; setOnClickListener { action() } },
                LinearLayout.LayoutParams(0, -2, 1f))

        val tabs = row()
        for (i in 0 until presets.length())
            button(tabs, if (i == cur) "[S${i + 1}]" else "S${i + 1}") { cur = i; showPopup() }
        if (presets.length() < 4) button(tabs, "+") { addPreset(); cur = presets.length() - 1; showPopup() }
        if (presets.length() > 1) button(tabs, "Hapus") { presets.remove(cur); cur = 0; save(); showPopup() }

        val t = presets.getJSONObject(cur).getJSONArray("t")
        for (i in 0 until t.length()) {
            val g = t.getJSONObject(i)
            val rapid = g.getInt("mode") == 1
            val label = TextView(this).apply { setTextColor(Color.WHITE) }
            fun show(v: Int) {
                label.text = if (rapid) "Kecepatan tembak: ${4 + v * 16 / 100}/detik" else "Sensi geser: $v"
            }
            val head = row()
            button(head, "Pemicu ${i + 1}: ${if (rapid) "Rapid fire" else "Geser"}") {
                g.put("mode", if (rapid) 0 else 1); save(); showPopup()
            }
            button(head, "Buang") { t.remove(i); save(); showPopup() }
            show(g.getInt("val"))
            box.addView(label)
            box.addView(SeekBar(this).apply {
                max = 100; progress = g.getInt("val")
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(b: SeekBar, v: Int, u: Boolean) {
                        g.put("val", v); show(v)
                    }
                    override fun onStartTrackingTouch(b: SeekBar) {}
                    override fun onStopTrackingTouch(b: SeekBar) { save() }
                })
            })
        }
        if (t.length() < 4) button(row(), "+ Pemicu") { t.put(newTrigger()); save(); showPopup() }
        val foot = row()
        button(foot, "Atur posisi") { closePopup(); showMarkers(); open = true; draw() }
        button(foot, "Tutup") { closePopup() }

        val s = screen()
        val lp = params((s.x * 0.6f).toInt(), (s.y * 0.85f).toInt())
        lp.x = (s.x * 0.2f).toInt(); lp.y = (s.y * 0.07f).toInt()
        popup = ScrollView(this).apply { setBackgroundColor(0xEE222222.toInt()); addView(box) }
        wm.addView(popup, lp)
    }

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()

    private fun setActive(on: Boolean) {
        if (!Shizuku.pingBinder()) return toast("Server Shizuku mati, jalankan lagi")
        val m = macro ?: run { bind(); return toast("Menyambung ulang, tekan lagi") }
        try {
            if (!on) { active = false; m.stop(); return }
            val rot = wm.defaultDisplay.rotation
            if (rot != Surface.ROTATION_90 && rot != Surface.ROTATION_270) return toast("Aktifkan saat landscape")
            val s = screen()
            val a = mutableListOf(applicationInfo.nativeLibraryDir + "/libmerger.so",
                if (rot == Surface.ROTATION_270) "1" else "0", "${s.x * 1000 / s.y}")
            fun pm(o: JSONObject, k: String) = (o.getDouble(k) * 1000).toInt().toString()
            for (i in 0 until presets.length()) {
                val p = presets.getJSONObject(i); val t = p.getJSONArray("t")
                a += listOf("P", pm(p, "sx"), pm(p, "sy"))
                for (j in 0 until t.length()) {
                    val g = t.getJSONObject(j)
                    a += listOf("T", "${g.getInt("mode")}", pm(g, "tx"), pm(g, "ty"),
                        pm(g, "px"), pm(g, "py"), "${g.getInt("val")}")
                }
            }
            m.start(a.toTypedArray())
            active = true
            toast("Angkat jari 1 detik")
            ui.removeCallbacks(watch)
            ui.postDelayed(watch, 1500)
        } catch (e: RemoteException) { active = false; macro = null; toast("Service terputus") }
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
        if (editing) {
            item("Simpan posisi", 0xCC2E7D32.toInt()) { savePositions(); showPopup() }
            return
        }
        item(if (active) "Matikan" else "Aktifkan", dark) { closePopup(); setActive(!active) }
        item("Edit", dark) {
            if (screen().x < screen().y) toast("Edit saat landscape")
            else {
                if (active) setActive(false)
                showPopup()
            }
        }
    }

    override fun onDestroy() {
        ui.removeCallbacks(watch)
        getSystemService(DisplayManager::class.java).unregisterDisplayListener(rotation)
        unregisterReceiver(screenOff)
        try { macro?.stop(); Shizuku.unbindUserService(args, conn, true) } catch (_: Exception) {}
        closePopup()
        markers.forEach { wm.removeView(it.view) }
        wm.removeView(panel)
        super.onDestroy()
    }
}
