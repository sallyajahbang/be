package com.sally.macro

import android.app.*
import android.content.pm.PackageManager
import android.content.*
import android.content.res.ColorStateList
import android.view.ContextThemeWrapper
import com.google.android.material.R as M
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.DynamicColors
import com.google.android.material.color.MaterialColors
import com.google.android.material.slider.LabelFormatter
import com.google.android.material.slider.Slider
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
    private val ui3 by lazy {
        DynamicColors.wrapContextIfAvailable(ContextThemeWrapper(this, R.style.Theme_Sally))
    }
    private fun attr(a: Int) = MaterialColors.getColor(ui3, a, Color.DKGRAY)
    private val GREY by lazy { attr(M.attr.colorSurfaceContainerHigh) }
    private val BLUE by lazy { attr(M.attr.colorPrimaryContainer) }
    private val GREEN by lazy { BLUE }
    private val RED by lazy { attr(M.attr.colorErrorContainer) }
    private val FG by lazy { attr(M.attr.colorOnSurface) }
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
            .daemon(false).processNameSuffix("macro").version(5)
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
                (panel.getChildAt(0) as? TextView)?.text = st.substringAfter(' ')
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

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        if (i?.action == "stop") stopSelf()
        return START_NOT_STICKY
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("p", "Panel", NotificationManager.IMPORTANCE_LOW))
        startForeground(1, Notification.Builder(this, "p").setContentTitle("Sally Macro aktif")
            .setSmallIcon(R.drawable.ic_app)
            .addAction(Notification.Action.Builder(null as android.graphics.drawable.Icon?, "Tutup panel",
                PendingIntent.getService(this, 0, Intent(this, OverlayService::class.java).setAction("stop"),
                    PendingIntent.FLAG_IMMUTABLE)).build())
            .build())
        wm = getSystemService(WindowManager::class.java)
        prefs = getSharedPreferences("cfg", MODE_PRIVATE)
        presets = JSONArray(prefs.getString("presets", "[]"))
        migrate()
        if (presets.length() == 0) addPreset()
        bind()
        lastRot = wm.defaultDisplay.rotation
        getSystemService(DisplayManager::class.java).registerDisplayListener(rotation, ui)
        registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF))
        panel = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        panelLp = params(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT)
        panelLp.y = 100
        wm.addView(panel, panelLp)
        draw()
    }

    private fun newAction(n: Int) = JSONObject().put("mode", 0).put("val", 30)
        .put("px", 0.65 - n * 0.07).put("py", 0.35)

    private fun newTrigger(n: Int) = JSONObject().put("tx", 0.85 - n / 4 * 0.1).put("ty", 0.72 - n % 4 * 0.18)
        .put("a", JSONArray().put(newAction(n)))

    private fun addPreset() {
        val (x, y) = freeSpot(-1)
        presets.put(JSONObject().put("sx", x).put("sy", y).put("t", JSONArray().put(newTrigger(0))))
        save()
    }

    // format lama: satu pemicu = satu aksi
    private fun migrate() {
        for (i in 0 until presets.length()) {
            val t = presets.getJSONObject(i).getJSONArray("t")
            for (j in 0 until t.length()) {
                val g = t.getJSONObject(j)
                if (!g.has("a")) g.put("a", JSONArray().put(JSONObject().put("mode", g.getInt("mode"))
                    .put("val", g.getInt("val")).put("px", g.getDouble("px")).put("py", g.getDouble("py"))))
            }
        }
        save()
    }

    private fun actionCount(p: JSONObject): Int {
        val t = p.getJSONArray("t")
        return (0 until t.length()).sumOf { t.getJSONObject(it).getJSONArray("a").length() }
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

    private val names = listOf("Tarik", "Beruntun", "Tap", "Tahan")

    private fun showMarkers() {
        editing = true
        val p = presets.getJSONObject(cur); val t = p.getJSONArray("t")
        if (tp < 0) {
            marker("GANTI\nMAKRO ${cur + 1}", Color.CYAN, p, "sx", "sy")
            for (i in 0 until t.length()) marker("PEMICU\n${i + 1}", Color.RED, t.getJSONObject(i), "tx", "ty")
        } else {
            val g = t.getJSONObject(tp); val a = g.getJSONArray("a")
            marker("PEMICU\n${tp + 1}", Color.RED, g, "tx", "ty")
            for (i in 0 until a.length()) a.getJSONObject(i).let {
                marker("${i + 1}\n${names[it.getInt("mode")]}", Color.GREEN, it, "px", "py")
            }
        }
    }

    private fun discardMarkers() {
        markers.forEach { wm.removeView(it.view) }
        markers.clear(); editing = false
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
            toast("Zona makro ${cur + 1} bertumpuk, dipindahkan")
        }
        save()
    }

    private fun closePopup() { popup?.let { wm.removeView(it) }; popup = null }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private var tp = -1
    private var listing = true
    private var help = false

    private fun btn(label: String, icon: Int, color: Int = GREY, text: Boolean = false, action: () -> Unit) =
        MaterialButton(ui3).apply {
            contentDescription = label; this.text = if (text) label else ""
            setTextColor(FG); backgroundTintList = ColorStateList.valueOf(color)
            setIconResource(icon); iconTint = ColorStateList.valueOf(FG)
            iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START; iconPadding = if (text) dp(6) else 0
            minWidth = dp(48); minimumWidth = dp(48); setPadding(dp(12), 0, dp(12), 0)
            setOnClickListener { action() }
        }

    private fun note(t: String, size: Float = 14f) = TextView(ui3).apply {
        text = t; textSize = size; setTextColor(FG); setPadding(dp(8), dp(8), dp(8), dp(8))
    }

    // judul di kiri (melebar), tombol ikon di kanan
    private fun row(to: LinearLayout, title: String, vararg views: View) {
        val r = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        r.addView(note(title, 15f), LinearLayout.LayoutParams(0, -2, 1f))
        views.forEach { r.addView(it, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) }) }
        to.addView(r)
    }

    private fun refresh() { save(); showPopup() }

    private fun showPopup() {
        closePopup()
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        if (help) {
            box.addView(note("Pemicu: tombol yang kamu sentuh di game.\nAksi: sentuhan otomatis yang berjalan selama pemicu ditekan.\n" +
                "Zona ganti: sentuh untuk pindah makro.\nDarurat: tekan tombol power."))
        } else if (cur < 0 || cur >= presets.length()) {
            cur = 0; tp = -1; showPopup(); return
        } else if (listing) {
            row(box, "Daftar makro")
            for (i in 0 until presets.length()) {
                var sure = false
                lateinit var del: MaterialButton
                del = btn("Hapus", R.drawable.ic_delete) {
                    if (presets.length() == 1) toast("Minimal satu makro")
                    else if (sure) { presets.remove(i); cur = 0; refresh() }
                    else { sure = true; del.backgroundTintList = ColorStateList.valueOf(RED); toast("Ketuk lagi untuk menghapus") }
                }
                row(box, "Makro ${i + 1}  (${presets.getJSONObject(i).getJSONArray("t").length()} pemicu)",
                    btn("Edit", R.drawable.ic_edit, BLUE) { cur = i; tp = -1; listing = false; showPopup() }, del)
            }
            if (presets.length() < 4) box.addView(btn("Tambah makro", R.drawable.ic_add, text = true) { addPreset(); showPopup() })
        } else {
            val p = presets.getJSONObject(cur); val t = p.getJSONArray("t")
            val full = actionCount(p) >= 6
            val place = btn("Atur posisi", R.drawable.ic_app, BLUE) { closePopup(); showMarkers(); draw() }
            if (tp < 0 || tp >= t.length()) {
                tp = -1
                row(box, "Makro ${cur + 1}", btn("Kembali", R.drawable.ic_back) { listing = true; showPopup() }, place)
                for (i in 0 until t.length()) {
                    val a = t.getJSONObject(i).getJSONArray("a")
                    val info = (0 until a.length()).joinToString { names[a.getJSONObject(it).getInt("mode")] }
                    row(box, "Pemicu ${i + 1}: $info",
                        btn("Edit", R.drawable.ic_edit, BLUE) { tp = i; showPopup() },
                        btn("Hapus", R.drawable.ic_delete) { t.remove(i); refresh() })
                }
                if (!full) box.addView(btn("Tambah pemicu", R.drawable.ic_add, text = true) { t.put(newTrigger(t.length())); refresh() })
            } else {
                val a = t.getJSONObject(tp).getJSONArray("a")
                row(box, "Pemicu ${tp + 1}", btn("Kembali", R.drawable.ic_back) { tp = -1; showPopup() }, place)
                for (i in 0 until a.length()) {
                    val g = a.getJSONObject(i); val mode = g.getInt("mode")
                    row(box, "Aksi ${i + 1}", btn("Hapus aksi", R.drawable.ic_delete) {
                        if (a.length() > 1) { a.remove(i); refresh() } else toast("Minimal satu aksi") })
                    val types = LinearLayout(this)
                    names.forEachIndexed { m, n ->
                        types.addView(btn(n, listOf(R.drawable.ic_down, R.drawable.ic_bolt, R.drawable.ic_play, R.drawable.ic_stop)[m],
                            if (m == mode) BLUE else GREY) { g.put("mode", m); toast(n); refresh() },
                            LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(4) })
                    }
                    box.addView(types)
                    val label = note("")
                    fun show(v: Int) {
                        label.text = when (mode) {
                            0 -> "Tarik turun, sensitivitas $v"
                            1 -> "Tembak beruntun, ${4 + v * 16 / 100}/detik"
                            2 -> "Tap sekali setiap pemicu ditekan"
                            else -> "Tahan selama pemicu ditekan"
                        }
                    }
                    show(g.getInt("val")); box.addView(label)
                    if (mode < 2) box.addView(Slider(ui3).apply {
                        valueFrom = 0f; valueTo = 100f; stepSize = 1f; value = g.getInt("val").toFloat()
                        labelBehavior = LabelFormatter.LABEL_GONE
                        addOnChangeListener { _, v, _ -> g.put("val", v.toInt()); show(v.toInt()); save() }
                    })
                }
                if (!full) box.addView(btn("Tambah aksi", R.drawable.ic_add, text = true) { a.put(newAction(a.length())); refresh() })
            }
            if (full) box.addView(note("Batas 6 aksi per makro tercapai"))
        }

        val side = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        side.addView(btn("Makro", R.drawable.ic_menu, if (help) GREY else BLUE) { help = false; listing = true; tp = -1; showPopup() })
        side.addView(btn("Bantuan", R.drawable.ic_help, if (help) BLUE else GREY) { help = true; showPopup() })
        side.addView(btn("Tutup", R.drawable.ic_close) { closePopup() })

        val root = LinearLayout(this).apply {
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = GradientDrawable().apply { cornerRadius = dp(20).toFloat(); setColor(attr(M.attr.colorSurfaceContainer)) }
        }
        root.addView(side, LinearLayout.LayoutParams(-2, -1).apply { marginEnd = dp(10) })
        root.addView(ScrollView(this).apply { addView(box) }, LinearLayout.LayoutParams(0, -1, 1f))

        val s = screen()
        val lp = params((s.x * 0.7f).toInt(), (s.y * 0.9f).toInt())
        lp.x = (s.x * 0.15f).toInt(); lp.y = (s.y * 0.05f).toInt()
        popup = root
        wm.addView(root, lp)
    }

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()

    private fun setActive(on: Boolean) {
        if (!Shizuku.pingBinder()) return toast("Server Shizuku mati, jalankan lagi")
        val m = macro ?: run { bind(); return toast("Menyambung ulang, tekan lagi") }
        try {
            if (!on) { active = false; m.stop(); return }
            val rot = wm.defaultDisplay.rotation
            if (rot != Surface.ROTATION_90 && rot != Surface.ROTATION_270) return toast("Putar HP ke landscape dulu")
            val s = screen()
            val a = mutableListOf(applicationInfo.nativeLibraryDir + "/libmerger.so",
                if (rot == Surface.ROTATION_270) "1" else "0", "${s.x * 1000 / s.y}")
            fun pm(o: JSONObject, k: String) = (o.getDouble(k) * 1000).toInt().toString()
            for (i in 0 until presets.length()) {
                val p = presets.getJSONObject(i); val t = p.getJSONArray("t")
                a += listOf("P", pm(p, "sx"), pm(p, "sy"))
                for (j in 0 until t.length()) {
                    val g = t.getJSONObject(j); val acts = g.getJSONArray("a")
                    for (k in 0 until acts.length()) {
                        val x = acts.getJSONObject(k)
                        a += listOf("T", "${x.getInt("mode")}", pm(g, "tx"), pm(g, "ty"),
                            pm(x, "px"), pm(x, "py"), "${x.getInt("val")}")
                    }
                }
            }
            m.start(a.toTypedArray())
            active = true
            toast("Macro aktif. Lepas semua jari sebentar")
            ui.removeCallbacks(watch)
            ui.postDelayed(watch, 1500)
        } catch (e: RemoteException) { active = false; macro = null; toast("Service terputus") }
    }

    private fun draw() {
        panel.removeAllViews()
        fun item(v: View) = panel.addView(v, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(4) })
        val head = btn("Geser atau buka panel", if (active) R.drawable.ic_bolt else R.drawable.ic_app,
            if (active) RED else GREY) {}
        item(head)
        drag(head, panelLp, panel, { true }) { open = !open; draw() }
        if (editing) {
            item(btn("Simpan", R.drawable.ic_check, BLUE) { savePositions(); draw(); showPopup() })
            item(btn("Batal", R.drawable.ic_close) { discardMarkers(); draw(); showPopup() })
        } else if (open) {
            item(btn(if (active) "Matikan" else "Aktifkan", if (active) R.drawable.ic_stop else R.drawable.ic_play,
                if (active) RED else BLUE) { closePopup(); setActive(!active); draw() })
            item(btn("Edit makro", R.drawable.ic_tune) {
                if (screen().x < screen().y) toast("Putar HP ke landscape dulu")
                else { if (active) setActive(false); draw(); showPopup() }
            })
            item(btn("Tutup panel", R.drawable.ic_close) { stopSelf() })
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
