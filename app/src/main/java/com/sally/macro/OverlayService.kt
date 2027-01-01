package com.sally.macro

import android.app.*
import android.content.pm.PackageManager
import android.content.*
import android.text.*
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.materialswitch.MaterialSwitch
import android.content.res.ColorStateList
import android.view.ContextThemeWrapper
import com.google.android.material.R as M
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.slider.LabelFormatter
import com.google.android.material.slider.Slider
import android.graphics.Color
import android.graphics.Typeface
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
        ContextThemeWrapper(this, R.style.Theme_Sally)
    }
    private fun attr(a: Int) = MaterialColors.getColor(ui3, a, Color.DKGRAY)
    private val GREY by lazy { Color.TRANSPARENT }
    private val BLUE by lazy { attr(M.attr.colorPrimaryContainer) }
    private val GREEN by lazy { BLUE }
    private val RED by lazy { 0xFFB3202A.toInt() }
    private val FG by lazy { attr(M.attr.colorOnSurface) }
    private val PINK = 0xFFFF5A5F.toInt()
    private var curP = -1
    private var curS = -1
    private var label: TextView? = null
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
            .daemon(false).processNameSuffix("macro").version(6)
    }
    private val conn = object : ServiceConnection {
        override fun onServiceConnected(n: ComponentName, b: IBinder) { macro = IMacro.Stub.asInterface(b); drawFps() }
        override fun onServiceDisconnected(n: ComponentName) { macro = null; active = false; draw() }
    }

    // perbarui label preset aktif
    private val watch = object : Runnable {
        override fun run() {
            if (!active) return
            // jangan kirim detak lagi kalau Shizuku sudah mati
            if (!Shizuku.pingBinder()) { setActive(false); draw(); return }
            // koordinat hanya berlaku untuk rotasi awal: portrait atau terbalik = matikan
            if (wm.defaultDisplay.rotation != runRot) { setActive(false); draw(); return }
            val st = try { macro?.status() } catch (_: RemoteException) { null } ?: "service stopped"
            if (st.startsWith("jalan")) {
                val w = st.split(' ')
                val gr = (w.getOrNull(1)?.toIntOrNull() ?: 0) - 1
                val np = (w.getOrNull(2)?.toIntOrNull() ?: 0) - 1
                val ns = (w.getOrNull(3)?.toIntOrNull() ?: 0) - 1
                if (gr in 0 until presets.length() && (gr != cur || np != curP || ns != curS || touches == "-")) {
                    if (gr != cur) { cur = gr; invalidate() }
                    curP = np; curS = ns
                    prefs.edit().putInt("cur", cur).putInt("p$cur", np).putInt("s$cur", ns).apply()
                    drawRings(); drawLabel(); touches = "?"
                }
                val now = w.getOrNull(4) ?: ""
                if (now != touches) { touches = now; light() }
            } else if (st != "mulai") { active = false; draw(); toast("Failed: $st"); return }
            ui.postDelayed(this, 30)
        }
    }

    private var lastRot = 0
    private var runRot = 0 // rotasi saat macro diaktifkan

    // Shizuku mati: lepas layar, tutup panel dan aplikasi
    private val shizukuDead = Shizuku.OnBinderDeadListener {
        ui.post {
            setActive(false); stopSelf()
            ui.postDelayed({ android.os.Process.killProcess(android.os.Process.myPid()) }, 600)
        }
    }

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
            destroyPopup()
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
        } catch (e: Exception) { toast("Shizuku connection failed") }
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
        startForeground(1, Notification.Builder(this, "p").setContentTitle("Sally Macro running")
            .setSmallIcon(R.drawable.ic_app)
            .addAction(Notification.Action.Builder(null as android.graphics.drawable.Icon?, "Close panel",
                PendingIntent.getService(this, 0, Intent(this, OverlayService::class.java).setAction("stop"),
                    PendingIntent.FLAG_IMMUTABLE)).build())
            .build())
        wm = getSystemService(WindowManager::class.java)
        prefs = getSharedPreferences("cfg", MODE_PRIVATE)
        presets = JSONArray(prefs.getString("presets", "[]"))
        migrate()
        if (presets.length() == 0) addPreset()
        cur = prefs.getInt("cur", 0).coerceIn(0, presets.length() - 1)
        Shizuku.addBinderDeadListener(shizukuDead)
        bind()
        lastRot = wm.defaultDisplay.rotation
        redraw = { draw() }
        ui.post(gameTick)
        getSystemService(DisplayManager::class.java).registerDisplayListener(rotation, ui)
        registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF))
        panel = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        panelLp = params(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT)
        panelLp.y = dp(24)
        panelLp.flags = panelLp.flags or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        panel.setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_OUTSIDE && open && !editing) { open = false; draw() }
            false
        }
        wm.addView(panel, panelLp)
        draw()
    }

    private fun newId() = java.util.UUID.randomUUID().toString().take(8)

    private fun newAction(n: Int) = JSONObject().put("id", newId()).put("mode", 0).put("val", 100).put("u", 1)
        .put("px", 0.65 - n % 8 * 0.07).put("py", 0.35)

    private fun newTrigger(n: Int) = JSONObject().put("tx", 0.85 - n / 4 % 6 * 0.1).put("ty", 0.72 - n % 4 * 0.18)
        .put("a", JSONArray().put(newAction(n)))

    private fun newButton(n: Int) = JSONObject().put("n", "Preset ${n + 1}").put("x", 0.35 + n % 7 * 0.08)
        .put("y", 0.12 + n / 7 % 4 * 0.12).put("v", JSONObject()).put("s", JSONArray())

    private fun newSwitch(n: Int) = JSONObject().put("x", 0.3 + n % 8 * 0.08).put("y", 0.04 + n / 8 % 3 * 0.1).put("d", 10)

    private fun addPreset() {
        val n = presets.length()
        presets.put(JSONObject().put("n", "Weapon ${n + 1}").put("w", newSwitch(n))
            .put("t", JSONArray().put(newTrigger(0))).put("p", JSONArray()))
        save()
    }

    private fun clone(o: JSONObject) = JSONObject(o.toString())

    // salinan pemicu membawa nilai sensitivitasnya di setiap preset dan stance
    private fun copyTrigger(m: JSONObject, i: Int) {
        val t = m.getJSONArray("t"); val g = clone(t.getJSONObject(i))
        g.put("tx", (g.getDouble("tx") - 0.08).coerceAtLeast(0.05))
        val sets = m.getJSONArray("p").objects().flatMap { listOf(it) + it.getJSONArray("s").objects() }
            .map { it.getJSONObject("v") }
        g.getJSONArray("a").objects().forEach { x ->
            val old = x.getString("id"); val id = newId(); x.put("id", id)
            sets.forEach { if (it.has(old)) it.put(id, it.getInt(old)) }
        }
        t.put(g)
    }

    private fun copyButton(list: JSONArray, i: Int) {
        val b = clone(list.getJSONObject(i))
        b.put("n", b.getString("n").take(10) + " 2").put("x", (b.getDouble("x") + 0.08).coerceAtMost(0.95))
        list.put(b)
    }

    private fun copyWeapon(i: Int) {
        val m = presets.getJSONObject(i)
        var text = m.toString()
        actions(m).forEach { text = text.replace(it.getString("id"), newId()) }
        val c = JSONObject(text)
        c.put("n", c.getString("n").take(10) + " 2").put("w", newSwitch(presets.length()))
        presets.put(c)
    }

    // lengkapi data dari versi lama
    private fun migrate() {
        for (i in 0 until presets.length()) {
            val m = presets.getJSONObject(i)
            if (!m.has("p")) m.put("p", JSONArray())
            if (!m.has("n")) m.put("n", "Weapon ${i + 1}")
            if (!m.has("w")) m.put("w", newSwitch(i))
            val t = m.getJSONArray("t")
            for (j in 0 until t.length()) {
                val g = t.getJSONObject(j)
                if (!g.has("a")) g.put("a", JSONArray().put(JSONObject().put("mode", g.getInt("mode"))
                    .put("val", g.getInt("val")).put("px", g.getDouble("px")).put("py", g.getDouble("py"))))
                val a = g.getJSONArray("a")
                for (k in 0 until a.length()) a.getJSONObject(k).let { if (!it.has("id")) it.put("id", newId()) }
            }
        }
        // satuan baru: tarikan 1..300, tembak = per detik
        for (i in 0 until presets.length()) {
            val m = presets.getJSONObject(i); val buttons = m.getJSONArray("p").objects()
            buttons.forEach { if (!it.has("s")) it.put("s", JSONArray()) }
            for (x in actions(m)) if (!x.has("u")) {
                val mode = x.getInt("mode")
                fun conv(v: Int) = if (mode == 1) 4 + v * 16 / 100 else 20 + v * 3
                x.put("val", conv(x.getInt("val"))).put("u", 1)
                val id = x.getString("id")
                buttons.forEach { val v = it.getJSONObject("v"); if (v.has(id)) v.put(id, conv(v.getInt(id))) }
            }
        }
        save()
    }

    private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }
    private fun actions(m: JSONObject) = m.getJSONArray("t").objects().flatMap { it.getJSONArray("a").objects() }
    private fun size(o: JSONObject) = o.optInt("d", 14)

    // outline tombol: tidak bisa disentuh, alpha < 0.8 supaya sentuhan tembus di Android 12+
    private val rings = mutableListOf<Triple<View, Int, Int>>() // view, preset induk (-1 = selalu tampil)
    private var ringKey = ""

    companion object { var redraw: (() -> Unit)? = null }

    // sembunyikan semua overlay saat merekam layar penuh
    private val hideAll get() = !inGame ||
        RecorderService.running && prefs.getBoolean("hide_rec", Build.VERSION.SDK_INT < 34)

    private fun drawRings() {
        val s = screen()
        val key = "$presets${s.x}x${s.y}"
        if (key != ringKey) {
            ringKey = key
            rings.forEach { wm.removeView(it.first) }; rings.clear()
            fun ring(o: JSONObject, kx: String, ky: String, label: String, group: Int, parent: Int) {
                val v = TextView(this).apply {
                    text = label; textSize = 9f; setTextColor(PINK); gravity = Gravity.CENTER; visibility = View.GONE
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setStroke(dp(1), PINK, dp(4).toFloat(), dp(3).toFloat()) }
                }
                val d = s.y * size(o) / 100
                val lp = params(d, d)
                lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                lp.alpha = 0.6f
                lp.x = (o.getDouble(kx) * s.x).toInt() - d / 2
                lp.y = (o.getDouble(ky) * s.y).toInt() - d / 2
                v.tag = doubleArrayOf(o.getDouble(kx), o.getDouble(ky), size(o) / 200.0)
                wm.addView(v, lp); rings.add(Triple(v, group, parent))
            }
            presets.objects().forEachIndexed { w, m ->
                ring(m.getJSONObject("w"), "x", "y", m.getString("n"), -1, w)
                m.getJSONArray("t").objects().forEachIndexed { i, g -> ring(g, "tx", "ty", "${i + 1}", w, -1) }
                m.getJSONArray("p").objects().forEachIndexed { i, b ->
                    ring(b, "x", "y", b.getString("n"), w, -1)
                    b.getJSONArray("s").objects().forEach { ring(it, "x", "y", it.getString("n"), w, i) }
                }
            }
        }
        val show = !hideAll && !prefs.getBoolean("hide", false) && !editing && popup?.visibility != View.VISIBLE && s.x > s.y
        for ((v, group, parent) in rings)
            v.visibility = if (show && (group < 0 || group == cur && (parent < 0 || !active || parent == curP)))
                View.VISIBLE else View.GONE
    }

    private class CrossView(c: Context, val shape: Int) : View(c) {
        private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = Color.RED }
        override fun onDraw(canvas: android.graphics.Canvas) {
            val w = width.toFloat(); val m = w / 2
            paint.strokeWidth = maxOf(2f, w / 10)
            paint.style = if (shape == 0 || shape == 3) android.graphics.Paint.Style.FILL
                else android.graphics.Paint.Style.STROKE
            val path = android.graphics.Path()
            when (shape) {
                1 -> { canvas.drawLine(m, 0f, m, w, paint); canvas.drawLine(0f, m, w, m, paint) }
                2 -> { canvas.drawCircle(m, m, m - paint.strokeWidth, paint); canvas.drawPoint(m, m, paint) }
                3 -> {
                    path.moveTo(m, w * 0.9f)
                    path.cubicTo(-w * 0.25f, w * 0.45f, w * 0.15f, -w * 0.1f, m, w * 0.3f)
                    path.cubicTo(w * 0.85f, -w * 0.1f, w * 1.25f, w * 0.45f, m, w * 0.9f)
                    canvas.drawPath(path, paint)
                }
                4 -> {
                    path.moveTo(m, 2f); path.lineTo(w - 2, m); path.lineTo(m, w - 2); path.lineTo(2f, m); path.close()
                    canvas.drawPath(path, paint)
                }
                5 -> { canvas.drawLine(0f, m, w, m, paint); canvas.drawLine(m, m, m, w, paint) }
                else -> canvas.drawCircle(m, m, m, paint)
            }
        }
    }

    private var touches = ""

    private fun light() {
        val s = screen(); val aspect = s.x.toDouble() / s.y
        val points = touches.split(';').mapNotNull {
            val p = it.split(',')
            if (p.size == 2) p[0].toDouble() / 1000 to p[1].toDouble() / 1000 else null
        }
        for ((v, group, index) in rings) {
            val (x, y, r) = v.tag as DoubleArray
            val hit = points.any { kotlin.math.hypot((it.first - x) * aspect, it.second - y) < r }
            (v.background as GradientDrawable).setColor(if (hit) 0xCCFF5A5F.toInt()
                else if (group < 0 && index == cur) 0x66FF5A5F else Color.TRANSPARENT)
        }
    }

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

    private fun drag(v: View, lp: WindowManager.LayoutParams, root: View, allowed: () -> Boolean, moveEnd: () -> Unit = {}, tap: () -> Unit) {
        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0; var moved = false
        v.setOnTouchListener { _, e ->
            val x = e.rawX - sx; val y = e.rawY - sy
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = lp.x; oy = lp.y; moved = false }
                MotionEvent.ACTION_MOVE -> if (allowed() && (moved || abs(x) > 12 || abs(y) > 12)) {
                    moved = true; lp.x = ox + x.toInt(); lp.y = oy + y.toInt(); wm.updateViewLayout(root, lp)
                }
                MotionEvent.ACTION_UP -> if (!moved) tap() else moveEnd()
            }
            true
        }
    }

    private fun marker(label: String, color: Int, obj: JSONObject, kx: String, ky: String, pct: Int = 12) {
        val v = TextView(this).apply {
            text = label; textSize = 11f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL; setColor(color and 0x55FFFFFF); setStroke(3, color)
            }
        }
        val s = screen(); val d = s.y * pct / 100
        val lp = params(d, d)
        lp.x = (obj.getDouble(kx) * s.x).toInt() - d / 2
        lp.y = (obj.getDouble(ky) * s.y).toInt() - d / 2
        drag(v, lp, v, { true }) {}
        wm.addView(v, lp)
        markers.add(Marker(v, lp, obj, kx, ky))
    }

    private val names = listOf("Pull", "Rapid", "Tap", "Hold", "On/Off", "Step")

    // ---- mode edit posisi ----
    private var sel: JSONObject? = null
    private var tool: View? = null
    private var snapshot = ""

    private fun killTool() { tool?.let { wm.removeView(it) }; tool = null }
    private fun clearMarkers() { markers.forEach { wm.removeView(it.view) }; markers.clear(); killTool() }

    private fun commit() {
        val s = screen()
        for (m in markers) {
            m.obj.put(m.kx, ((m.lp.x + m.lp.width / 2.0) / s.x).coerceIn(0.0, 1.0))
            m.obj.put(m.ky, ((m.lp.y + m.lp.height / 2.0) / s.y).coerceIn(0.0, 1.0))
        }
    }

    private fun mk(label: String, obj: JSONObject, kx: String, ky: String, pct: Int, tap: (() -> Unit)?) {
        val s = screen(); val d = s.y * pct / 100
        val v = TextView(this).apply {
            text = label; textSize = 9f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL; setColor(if (obj === sel) 0x66FF5A5F else 0x33000000)
                setStroke(dp(1), PINK, dp(4).toFloat(), dp(3).toFloat())
            }
        }
        val lp = params(d, d)
        lp.x = (obj.getDouble(kx) * s.x).toInt() - d / 2; lp.y = (obj.getDouble(ky) * s.y).toInt() - d / 2
        wm.addView(v, lp); markers.add(Marker(v, lp, obj, kx, ky))
        drag(v, lp, v, { true }, { snap(v, lp) }) { tap?.invoke() }
    }

    // rapikan: sejajarkan dengan tombol lain, selain itu tempel ke grid
    private fun snap(v: View, lp: WindowManager.LayoutParams) {
        if (!prefs.getBoolean("snap", true)) return
        val grid = screen().y / 40
        val others = markers.filter { it.view !== v }
        fun fit(c: Int, lines: List<Int>) =
            lines.minByOrNull { abs(it - c) }?.takeIf { abs(it - c) <= dp(10) } ?: ((c + grid / 2) / grid * grid)
        lp.x = fit(lp.x + lp.width / 2, others.map { it.lp.x + it.lp.width / 2 }) - lp.width / 2
        lp.y = fit(lp.y + lp.height / 2, others.map { it.lp.y + it.lp.height / 2 }) - lp.height / 2
        wm.updateViewLayout(v, lp)
    }

    private fun showMarkers() {
        clearMarkers(); editing = true; drawRings()
        val m = presets.getJSONObject(cur)
        fun pick(o: JSONObject) { commit(); sel = o; showMarkers() }
        m.getJSONArray("t").objects().forEachIndexed { i, g ->
            mk("${i + 1}", g, "tx", "ty", size(g)) { pick(g) }
            if (g === sel) g.getJSONArray("a").objects().forEachIndexed { k, a ->
                mk("A${k + 1}", a, "px", "py", 9, null)
            }
        }
        presets.objects().forEachIndexed { i, weapon ->
            val w = weapon.getJSONObject("w")
            mk(weapon.getString("n"), w, "x", "y", size(w)) { commit(); cur = i; prefs.edit().putInt("cur", i).apply(); sel = w; showMarkers() }
        }
        m.getJSONArray("p").objects().forEach { b ->
            mk(b.getString("n"), b, "x", "y", size(b)) { pick(b) }
            val subs = b.getJSONArray("s").objects()
            if (b === sel || subs.any { it === sel }) subs.forEach { c ->
                mk(c.getString("n"), c, "x", "y", size(c)) { pick(c) }
            }
        }
        showTool()
    }

    // tombol konteks untuk yang sedang dipilih
    private fun showTool() {
        val o = sel ?: return
        val m = presets.getJSONObject(cur)
        val t = m.getJSONArray("t"); val p = m.getJSONArray("p")
        var page = ""; var list = t; var index = -1
        t.objects().forEachIndexed { i, g -> if (g === o) { page = "t$i"; index = i } }
        p.objects().forEachIndexed { i, b ->
            if (b === o) { page = "p$i"; list = p; index = i }
            val subs = b.getJSONArray("s")
            subs.objects().forEachIndexed { j, c -> if (c === o) { page = "s${i}_$j"; list = subs; index = j } }
        }
        if (o === m.getJSONObject("w")) page = "main"
        if (page.isEmpty()) return
        val bar = LinearLayout(this).apply {
            setPadding(dp(4), dp(2), dp(4), dp(2))
            background = GradientDrawable().apply { cornerRadius = dp(20).toFloat(); setColor(0xF2111214.toInt()) }
        }
        fun resize(by: Int) {
            o.put("d", (size(o) + by).coerceIn(6, 30))
            val d = screen().y * size(o) / 100
            markers.filter { it.obj === o }.forEach {
                it.lp.x += (it.lp.width - d) / 2; it.lp.y += (it.lp.height - d) / 2
                it.lp.width = d; it.lp.height = d; wm.updateViewLayout(it.view, it.lp)
            }
        }
        bar.addView(btn("Settings", R.drawable.ic_gear) { finishEdit(true); key = page; showPopup() })
        bar.addView(btn("Smaller", R.drawable.ic_remove) { resize(-1) })
        bar.addView(btn("Bigger", R.drawable.ic_add) { resize(1) })
        if (page.startsWith("t")) bar.addView(btn("Add action", R.drawable.ic_bolt) {
            val a = o.getJSONArray("a")
            commit(); a.put(newAction(a.length())); showMarkers()
        })
        if (index >= 0) bar.addView(btn("Delete", R.drawable.ic_delete) { commit(); list.remove(index); sel = null; showMarkers() })
        val lp = params(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT)
        lp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; lp.y = dp(8)
        wm.addView(bar, lp); tool = bar
    }

    private fun startEdit() {
        closePopup(); snapshot = presets.toString(); sel = null; showMarkers(); draw()
    }

    private fun finishEdit(keep: Boolean) {
        if (keep) commit() else presets = JSONArray(snapshot)
        clearMarkers(); editing = false; sel = null
        save(); invalidate(); draw()
    }

    private fun closePopup() {
        popup?.visibility = View.GONE
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()


    private fun btn(label: String, icon: Int, color: Int = GREY, text: Boolean = false, action: () -> Unit) =
        MaterialButton(ui3).apply {
            contentDescription = label; this.text = if (text) label else ""
            setTextColor(FG); backgroundTintList = ColorStateList.valueOf(color)
            if (icon != 0) setIconResource(icon); iconTint = ColorStateList.valueOf(PINK)
            iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START; iconPadding = if (text) dp(6) else 0
            textSize = 12f; iconSize = dp(18); insetTop = 0; insetBottom = 0
            minWidth = dp(36); minimumWidth = dp(36); minHeight = dp(36); minimumHeight = dp(36)
            setPadding(dp(9), 0, dp(9), 0)
            layoutParams = LinearLayout.LayoutParams(-2, -2)
            // tanpa bayangan, supaya tidak tampak sebagai kotak per tombol
            if (color == Color.TRANSPARENT) { stateListAnimator = null; elevation = 0f }
            setOnClickListener { action() }
        }

    private fun note(t: String, size: Float = 13f) = TextView(ui3).apply {
        text = t; textSize = size; setTextColor(FG); setPadding(dp(4), dp(2), dp(4), dp(2))
    }

    private fun card(to: LinearLayout) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(6), dp(8), dp(6))
        background = GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setColor(0xCC111214.toInt()) }
        to.addView(this, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
    }

    // judul di kiri (ketuk = edit), ikon di kanan dengan jarak tetap
    private fun row(to: LinearLayout, title: String, vararg views: View) {
        val r = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(40) }
        r.addView(note(title, 14f), LinearLayout.LayoutParams(0, -2, 1f))
        views.firstOrNull { it.contentDescription == "Edit" }
            ?.let { e -> r.getChildAt(0).setOnClickListener { e.performClick() } }
        views.forEach { r.addView(it, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) }) }
        to.addView(r)
    }

    private var cross: View? = null

    private fun refresh() { save(); invalidate(); showPopup() }

    private fun drawCross() {
        cross?.let { wm.removeView(it) }; cross = null
        val s = screen()
        if (hideAll || !prefs.getBoolean("x_on", false) || editing || s.x < s.y) return
        val v = CrossView(this, prefs.getInt("x_shape", 0))
        val d = dp(prefs.getInt("x_size", 12))
        val lp = params(d, d)
        lp.gravity = Gravity.CENTER; lp.y = dp(prefs.getInt("x_y", 0))
        lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        lp.alpha = 0.8f
        wm.addView(v, lp); cross = v
    }

    private fun configDir() = java.io.File(filesDir, "configs").apply { mkdirs() }

    private var fpsView: TextView? = null
    private var lastFrames = -1L
    private var lastTime = 0L

    private fun timestats(vararg args: String) = try {
        macro?.shell(arrayOf("dumpsys", "SurfaceFlinger", "--timestats", *args)) ?: ""
    } catch (_: RemoteException) { "" }

    private val fpsTick = object : Runnable {
        override fun run() {
            kotlin.concurrent.thread {
                val out = timestats("-dump", "-maxlayers", "1")
                val frames = Regex("totalFrames\\s*=\\s*(\\d+)").find(out)?.groupValues?.get(1)?.toLong()
                val now = android.os.SystemClock.elapsedRealtime()
                ui.post {
                    val v = fpsView ?: return@post
                    if (frames != null && lastFrames >= 0 && now > lastTime)
                        v.text = "${(frames - lastFrames) * 1000 / (now - lastTime)} FPS"
                    else if (frames == null) v.text = "FPS n/a"
                    lastFrames = frames ?: -1; lastTime = now
                    ui.removeCallbacks(this); ui.postDelayed(this, 1000)
                }
            }
        }
    }

    private fun drawFps() {
        val on = !hideAll && prefs.getBoolean("fps", false) && macro != null
        if (on && fpsView == null) {
            val v = TextView(this).apply {
                text = "-- FPS"; textSize = 11f; setTextColor(Color.GREEN); typeface = Typeface.DEFAULT_BOLD
            }
            val lp = params(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT)
            lp.gravity = Gravity.TOP or Gravity.RIGHT; lp.x = dp(12); lp.y = dp(4)
            lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            lp.alpha = 0.8f
            wm.addView(v, lp); fpsView = v; lastFrames = -1
            kotlin.concurrent.thread { timestats("-clear", "-enable"); ui.post(fpsTick) }
        } else if (!on && fpsView != null) stopFps()
    }

    private fun stopFps() {
        ui.removeCallbacks(fpsTick)
        fpsView?.let { wm.removeView(it); kotlin.concurrent.thread { timestats("-disable") } }
        fpsView = null
    }

    private fun configs(): List<java.io.File> {
        // pindahkan config versi lama ke file
        prefs.getString("configs", null)?.let { old ->
            val list = JSONArray(old)
            for (i in 0 until list.length()) list.getJSONObject(i).let {
                java.io.File(configDir(), it.getString("n").replace(':', '.') + ".json").writeText(it.toString())
            }
            prefs.edit().remove("configs").apply()
        }
        return configDir().listFiles()?.sortedByDescending { it.lastModified() } ?: emptyList()
    }

    private fun saveConfig() {
        val name = java.text.SimpleDateFormat("MMM d HH.mm.ss", java.util.Locale.US).format(java.util.Date())
        val c = JSONObject().put("data", presets.toString()).put("cur", cur)
            .put("on", prefs.getBoolean("x_on", false)).put("y", prefs.getInt("x_y", 0))
            .put("size", prefs.getInt("x_size", 12)).put("shape", prefs.getInt("x_shape", 0))
        java.io.File(configDir(), "$name.json").writeText(c.toString())
    }

    private fun share(f: java.io.File) {
        val uri = androidx.core.content.FileProvider.getUriForFile(this, "com.sally.macro.files", f)
        val send = Intent(Intent.ACTION_SEND).setType("application/json").putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(f.name, uri)
        closePopup()
        startActivity(Intent.createChooser(send, "Share config")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }

    private fun loadConfig(f: java.io.File) {
        val old = presets
        try {
            val c = JSONObject(f.readText())
            presets = JSONArray(c.getString("data"))
            require(presets.length() > 0)
            migrate()
            cur = c.optInt("cur").coerceIn(0, presets.length() - 1)
            val e = prefs.edit().putInt("cur", cur).putBoolean("x_on", c.optBoolean("on"))
                .putInt("x_y", c.optInt("y")).putInt("x_size", c.optInt("size", 12))
                .putInt("x_shape", c.optInt("shape"))
            prefs.all.keys.filter { it.matches(Regex("[ps]\\d+")) }.forEach { e.remove(it) }
            e.apply()
            invalidate(); toast("Config loaded")
        } catch (_: Exception) { presets = old; save(); toast("Invalid config file") }
    }

    private fun drawLabel() {
        val v = label ?: TextView(this).apply {
            textSize = 10f; setTextColor(Color.RED); typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
            val lp = params(dp(260), WindowManager.LayoutParams.WRAP_CONTENT)
            lp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; lp.y = dp(4)
            lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            lp.alpha = 0.8f
            wm.addView(this, lp); label = this
        }
        v.visibility = if (active && !hideAll) View.VISIBLE else View.GONE
        if (!active) return
        val b = presets.getJSONObject(cur).getJSONArray("p").optJSONObject(curP)
        val sub = b?.getJSONArray("s")?.optJSONObject(curS)
        v.text = presets.getJSONObject(cur).getString("n") + " · " + (b?.getString("n") ?: "Default") + (sub?.let { " - " + it.getString("n") } ?: "")
    }

    private fun slider(to: LinearLayout, title: String, from: Int, max: Int, v: Int, set: (Int) -> Unit) {
        val head = note("$title  $v", 12f)
        val bar = Slider(ui3).apply {
            valueFrom = from.toFloat(); valueTo = max.toFloat(); stepSize = 1f
            value = v.coerceIn(from, max).toFloat(); labelBehavior = LabelFormatter.LABEL_GONE
            addOnChangeListener { _, x, _ -> head.text = "$title  ${x.toInt()}"; set(x.toInt()); save() }
        }
        fun step(d: Int) { bar.value = (bar.value + d).coerceIn(bar.valueFrom, bar.valueTo) }
        val line = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        line.addView(head, LinearLayout.LayoutParams(dp(90), -2))
        line.addView(btn("Less", R.drawable.ic_remove) { step(-1) })
        line.addView(bar, LinearLayout.LayoutParams(0, -2, 1f))
        line.addView(btn("More", R.drawable.ic_add) { step(1) })
        to.addView(line)
    }

    private fun valueSlider(to: LinearLayout, mode: Int, v: Int, set: (Int) -> Unit) =
        slider(to, if (mode == 0) "Speed" else "Rate", 1, if (mode == 0) 300 else 30, v, set)

    // hapus butuh dua ketukan
    private fun trash(act: () -> Unit): MaterialButton {
        var sure = false
        lateinit var b: MaterialButton
        b = btn("Delete", R.drawable.ic_delete) {
            if (sure) act() else {
                sure = true; b.backgroundTintList = ColorStateList.valueOf(RED); toast("Tap again to delete")
            }
        }
        return b
    }

    // ---- dialog: dibuat sekali, halaman disimpan ----
    private var key = "main"
    private val pages = HashMap<String, View>()
    private lateinit var content: FrameLayout
    private val nav = mutableMapOf<String, MaterialButton>()
    private var popupWidth = 0

    private fun invalidate() {
        pages.clear()
        if (popup != null) content.removeAllViews()
    }

    private fun destroyPopup() { popup?.let { wm.removeView(it) }; popup = null; pages.clear() }

    private fun showPopup() {
        val s = screen()
        if (popup != null && popupWidth != s.x) destroyPopup()
        val root = popup ?: buildPopup()
        val page = pages[key] ?: ScrollView(this).apply { addView(buildPage()) }.also { pages[key] = it }
        if (page.parent == null) content.addView(page)
        for (i in 0 until content.childCount) content.getChildAt(i).visibility =
            if (content.getChildAt(i) === page) View.VISIBLE else View.GONE
        val tab = if (key == "profiles" || key == "cross" || key == "config") key else "main"
        nav.forEach { (k, b) -> b.backgroundTintList = ColorStateList.valueOf(if (k == tab) BLUE else GREY) }
        // hanya halaman nama preset yang butuh fokus untuk keyboard
        val lp = root.layoutParams as WindowManager.LayoutParams
        val focus = if (key == "main" || key.startsWith("p") && key != "profiles" || key.startsWith("s")) 0
            else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        lp.flags = focus or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        wm.updateViewLayout(root, lp)
        if (root.visibility != View.VISIBLE || root.alpha == 0f) {
            root.alpha = 0f; root.scaleX = 0.92f; root.scaleY = 0.92f
            root.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(180).start()
        }
        root.visibility = View.VISIBLE
        drawRings()
    }

    private fun go(k: String) {
        // daftar file bisa berubah dari luar (import)
        if (k == "config") pages.remove(k)?.let { content.removeView(it) }
        key = k; showPopup()
    }

    private fun buildPopup(): View {
        val root = LinearLayout(this).apply {
            setPadding(dp(8), dp(10), dp(10), dp(10))
            background = Skin.of(this@OverlayService, dp(18).toFloat())
        }
        val side = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun tab(k: String, name: String, icon: Int, act: () -> Unit) = btn(name, icon, text = true, action = act).apply {
            iconGravity = MaterialButton.ICON_GRAVITY_TOP; textSize = 10f; cornerRadius = dp(14); maxLines = 1
            setPadding(dp(2), dp(5), dp(2), dp(3))
        }.also {
            side.addView(it, LinearLayout.LayoutParams(dp(78), -2).apply { bottomMargin = dp(4) })
            if (k.isNotEmpty()) nav[k] = it
        }
        tab("profiles", "Weapons", R.drawable.ic_menu) { go("profiles") }
        tab("main", "Buttons", R.drawable.ic_tune) { go("main") }
        tab("cross", "Crosshair", R.drawable.ic_aim) { go("cross") }
        tab("config", "Configs", R.drawable.ic_save) { go("config") }
        tab("", "Layout", R.drawable.ic_move) { startEdit() }
        root.addView(side, LinearLayout.LayoutParams(-2, -1).apply { marginEnd = dp(10) })
        content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(0, -1, 1f))
        root.setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_OUTSIDE) { closePopup(); drawRings() }
            false
        }
        val s = screen()
        popupWidth = s.x
        val lp = params((s.x * 0.66f).toInt(), (s.y * 0.9f).toInt())
        lp.x = (s.x * 0.17f).toInt(); lp.y = (s.y * 0.05f).toInt()
        popup = root
        root.alpha = 0f
        wm.addView(root, lp)
        return root
    }

    private fun buildPage(): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val m = presets.getJSONObject(cur)
        val t = m.getJSONArray("t"); val p = m.getJSONArray("p")
        fun add(label: String, act: () -> Unit) = btn(label, R.drawable.ic_add, BLUE, action = act)
        fun edit(k: String) = btn("Edit", R.drawable.ic_edit) { go(k) }
        fun back(k: String) = btn("Back", R.drawable.ic_back) { go(k) }
        val n = key.drop(1).split('_').mapNotNull { it.toIntOrNull() }
        if (key == "cross") {
            card(box).addView(MaterialSwitch(ui3).apply {
                text = "Hide overlay while recording"; setTextColor(FG)
                isChecked = prefs.getBoolean("hide_rec", Build.VERSION.SDK_INT < 34)
                setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean("hide_rec", on).apply() }
            })
            card(box).addView(MaterialSwitch(ui3).apply {
                text = "FPS counter"; setTextColor(FG); isChecked = prefs.getBoolean("fps", false)
                setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean("fps", on).apply(); drawFps() }
            })
            val c = card(box)
            c.addView(MaterialSwitch(ui3).apply {
                text = "Crosshair"; setTextColor(FG); isChecked = prefs.getBoolean("x_on", false)
                setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean("x_on", on).apply(); drawCross() }
            })
            slider(c, "Up / Down", -150, 150, -prefs.getInt("x_y", 0)) { prefs.edit().putInt("x_y", -it).apply(); drawCross() }
            val shapes = LinearLayout(this); val shapes2 = LinearLayout(this)
            val picks = mutableListOf<MaterialButton>()
            listOf("Dot", "Cross", "Circle", "Love", "Diamond", "T").forEachIndexed { i, name ->
                val b = btn(name, 0, if (prefs.getInt("x_shape", 0) == i) BLUE else GREY, text = true) {
                    prefs.edit().putInt("x_shape", i).apply(); drawCross()
                    picks.forEachIndexed { k, p -> p.backgroundTintList = ColorStateList.valueOf(if (k == i) BLUE else GREY) }
                }
                picks.add(b); (if (i < 3) shapes else shapes2).addView(b, LinearLayout.LayoutParams(0, -2, 1f))
            }
            c.addView(shapes); c.addView(shapes2)
            slider(c, "Size", 4, 60, prefs.getInt("x_size", 12)) { prefs.edit().putInt("x_size", it).apply(); drawCross() }
        } else if (key == "config") {
            row(box, "Configs", btn("Save current", R.drawable.ic_save, BLUE, text = true) { saveConfig(); refresh() })
            box.addView(btn("Import .json", R.drawable.ic_add, BLUE, text = true) {
                closePopup()
                startActivity(Intent(this, MainActivity::class.java).putExtra("import", true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
            })
            configs().forEach { f ->
                row(card(box), f.nameWithoutExtension,
                    btn("Load", R.drawable.ic_check, BLUE) { loadConfig(f); showPopup(); draw() },
                    btn("Share", R.drawable.ic_share) { share(f) },
                    trash { f.delete(); refresh() })
            }
        } else if (key == "profiles") {
            row(box, "Weapons", add("New weapon") {
                addPreset(); refresh()
            })
            fun use(i: Int) { cur = i; prefs.edit().putInt("cur", i).apply(); invalidate(); go("main") }
            for (i in 0 until presets.length()) row(card(box), presets.getJSONObject(i).getString("n") + if (i == cur) "  •" else "",
                btn("Edit", R.drawable.ic_edit) { use(i) },
                btn("Copy", R.drawable.ic_copy) { copyWeapon(i); refresh() },
                trash {
                    if (presets.length() == 1) toast("Keep at least one")
                    else { presets.remove(i); cur = 0; prefs.edit().putInt("cur", 0).apply(); refresh() }
                })
        } else if (key.startsWith("t") && n.isNotEmpty() && n[0] < t.length()) {
            val g = t.getJSONObject(n[0]); val a = g.getJSONArray("a")
            row(box, "Trigger ${n[0] + 1}", back("main"), add("Add action") {
                a.put(newAction(a.length())); refresh()
            })
            box.addView(btn("Add tap step", R.drawable.ic_add, BLUE, text = true) {
                if (a.objects().count { it.getInt("mode") == 5 } >= 6) toast("Max 6 steps")
                else { a.put(newAction(a.length()).put("mode", 5)); refresh() }
            })
            card(box).addView(passSwitch(g))
            a.objects().forEachIndexed { i, x ->
                val c = card(box)
                row(c, "Action ${i + 1}", trash { if (a.length() > 1) { a.remove(i); refresh() } else toast("Keep at least one") })
                val types = LinearLayout(this); val types2 = LinearLayout(this); val value = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                val chips = mutableListOf<MaterialButton>()
                fun update() {
                    val mode = x.getInt("mode")
                    chips.forEachIndexed { k, b -> b.backgroundTintList = ColorStateList.valueOf(if (k == mode) BLUE else GREY) }
                    value.removeAllViews()
                    if (mode < 2) valueSlider(value, mode, x.getInt("val")) { x.put("val", it) }
                    if (mode == 5) slider(value, "Delay ms", 0, 1000, x.getInt("val")) { x.put("val", it) }
                }
                names.forEachIndexed { k, name ->
                    val b = btn(name, 0, text = true) {
                        if (k == 5 && a.objects().count { it.getInt("mode") == 5 } >= 6) toast("Max 6 steps")
                        else if (k != x.getInt("mode")) {
                            x.put("mode", k).put("val", if (k == 1) 10 else 100)
                            p.objects().forEach { b -> b.getJSONObject("v").remove(x.getString("id"))
                                b.getJSONArray("s").objects().forEach { it.getJSONObject("v").remove(x.getString("id")) } }
                            save(); pages.keys.filter { it != key }.forEach { content.removeView(pages.remove(it)) }
                            update()
                        }
                    }
                    chips.add(b); (if (k < 3) types else types2).addView(b, LinearLayout.LayoutParams(0, -2, 1f))
                }
                c.addView(types); c.addView(types2); c.addView(value); update()
            }
        } else if ((key.startsWith("p") || key.startsWith("s")) && n.isNotEmpty() && n[0] < p.length()) {
            val parent = p.getJSONObject(n[0]); val subs = parent.getJSONArray("s")
            val sub = key.startsWith("s") && n.size > 1 && n[1] < subs.length()
            val b = if (sub) subs.getJSONObject(n[1]) else parent
            val set = b.getJSONObject("v")
            row(box, if (sub) "Stance" else "Preset", back(if (sub) "p${n[0]}" else "main"))
            card(box).addView(passSwitch(b))
            card(box).addView(EditText(ui3).apply {
                setText(b.getString("n")); setTextColor(FG); textSize = 14f; setSingleLine()
                filters = arrayOf(InputFilter.LengthFilter(12))
                addTextChangedListener(object : TextWatcher {
                    override fun afterTextChanged(e: Editable) {
                        b.put("n", e.toString()); save()
                        pages.keys.filter { it != key }.forEach { content.removeView(pages.remove(it)) }
                    }
                    override fun beforeTextChanged(c: CharSequence?, a: Int, n: Int, x: Int) {}
                    override fun onTextChanged(c: CharSequence?, a: Int, n: Int, x: Int) {}
                })
            })
            t.objects().forEachIndexed { i, g ->
                g.getJSONArray("a").objects().forEachIndexed { k, x ->
                    val id = x.getString("id"); val mode = x.getInt("mode")
                    if (mode < 2) {
                        val c = card(box); val value = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                        fun update() {
                            value.removeAllViews()
                            if (set.has(id)) valueSlider(value, mode, set.getInt(id)) { set.put(id, it) }
                        }
                        c.addView(MaterialCheckBox(ui3).apply {
                            text = "T${i + 1} · A${k + 1} · ${names[mode]}"; setTextColor(FG); isChecked = set.has(id)
                            setOnCheckedChangeListener { _, on ->
                                if (on) set.put(id, parent.getJSONObject("v").optInt(id, x.getInt("val"))) else set.remove(id)
                                save(); update()
                            }
                        })
                        c.addView(value); update()
                    }
                }
            }
            if (!sub) {
                row(box, "Stances")
                subs.objects().forEachIndexed { i, c ->
                    row(card(box), c.getString("n"), edit("s${n[0]}_$i"), btn("Copy", R.drawable.ic_copy) { copyButton(subs, i); refresh() }, trash { subs.remove(i); refresh() })
                }
                val line = LinearLayout(this)
                listOf("Crouch", "Prone", "Custom").forEach { name ->
                    line.addView(btn(name, R.drawable.ic_add, BLUE, text = true) {
                        subs.put(newButton(subs.length()).put("n", name).put("y", 0.3)); refresh()
                    }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
                }
                box.addView(line)
            }
        } else {
            row(box, "Weapon")
            val head = card(box)
            head.addView(EditText(ui3).apply {
                setText(m.getString("n")); setTextColor(FG); textSize = 14f; setSingleLine()
                filters = arrayOf(InputFilter.LengthFilter(12))
                addTextChangedListener(object : TextWatcher {
                    override fun afterTextChanged(e: Editable) {
                        m.put("n", e.toString()); save()
                        pages.remove("profiles")?.let { content.removeView(it) }
                    }
                    override fun beforeTextChanged(c: CharSequence?, a: Int, n: Int, x: Int) {}
                    override fun onTextChanged(c: CharSequence?, a: Int, n: Int, x: Int) {}
                })
            })
            head.addView(passSwitch(m.getJSONObject("w")))
            row(box, "Triggers", add("New trigger") {
                t.put(newTrigger(t.length())); refresh()
            })
            t.objects().forEachIndexed { i, g ->
                row(card(box), "${i + 1}   " + g.getJSONArray("a").objects().joinToString(" + ") { names[it.getInt("mode")] },
                    edit("t$i"), btn("Copy", R.drawable.ic_copy) { copyTrigger(m, i); refresh() }, trash { t.remove(i); refresh() })
            }
            row(box, "Presets", add("New preset") {
                p.put(newButton(p.length())); refresh()
            })
            p.objects().forEachIndexed { i, b ->
                row(card(box), b.getString("n"), edit("p$i"), btn("Copy", R.drawable.ic_copy) { copyButton(p, i); refresh() }, trash { p.remove(i); refresh() })
            }
        }
        return box
    }

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()

    private fun blocks(o: JSONObject) = if (o.optBoolean("block")) "1" else "0"

    private fun passSwitch(o: JSONObject) = MaterialSwitch(ui3).apply {
        text = "Pass tap to game"; setTextColor(FG); isChecked = !o.optBoolean("block")
        setOnCheckedChangeListener { _, on -> o.put("block", !on); save() }
    }

    private fun setActive(on: Boolean) {
        if (!on) {
            active = false; ui.removeCallbacks(watch)
            try { macro?.stop() } catch (_: RemoteException) {}
            return
        }
        if (!Shizuku.pingBinder()) return toast("Shizuku is not running")
        val m = macro ?: run { bind(); return toast("Reconnecting, tap again") }
        try {
            val rot = wm.defaultDisplay.rotation
            if (rot != Surface.ROTATION_90 && rot != Surface.ROTATION_270) return toast("Rotate to landscape")
            val s = screen()
            val a = mutableListOf(applicationInfo.nativeLibraryDir + "/libmerger.so",
                if (rot == Surface.ROTATION_270) "1" else "0", "${s.x * 1000 / s.y}")
            fun pm(o: JSONObject, k: String) = (o.getDouble(k) * 1000).toInt().toString()
            fun radius(o: JSONObject) = "${size(o) * 5}"
            presets.objects().forEach { weapon ->
                val w = weapon.getJSONObject("w")
                a += listOf("W", pm(w, "x"), pm(w, "y"), radius(w), blocks(w))
                val base = HashMap<String, Int>()
                val triggers = weapon.getJSONArray("t").objects()
                for (g in triggers) {
                    var delay = 0
                    for (x in g.getJSONArray("a").objects()) base[x.getString("id")] =
                        if (x.getInt("mode") == 5) { delay += x.getInt("val"); delay } else x.getInt("val")
                }
                for (g in triggers) for (x in g.getJSONArray("a").objects())
                    a += listOf("T", "${x.getInt("mode")}", pm(g, "tx"), pm(g, "ty"), radius(g),
                        pm(x, "px"), pm(x, "py"), "${base[x.getString("id")]}", blocks(g))
                weapon.getJSONArray("p").objects().forEachIndexed { i, b ->
                    val set = b.getJSONObject("v")
                    fun vals(child: JSONObject?) = actions(weapon).map {
                        val id = it.getString("id")
                        val own = set.optInt(id, base[id]!!)
                        "${child?.optInt(id, own) ?: own}"
                    }
                    a += listOf("P", pm(b, "x"), pm(b, "y"), radius(b), blocks(b)) + vals(null)
                    b.getJSONArray("s").objects().forEach {
                        a += listOf("C", "$i", pm(it, "x"), pm(it, "y"), radius(it), blocks(it)) + vals(it.getJSONObject("v"))
                    }
                }
            }
            curP = prefs.getInt("p$cur", -1); curS = prefs.getInt("s$cur", -1)
            a += listOf("I", "$cur", "$curP", "$curS")
            runRot = rot; touches = "-"
            m.start(a.toTypedArray())
            active = true
            toast("Macro on. Lift all fingers")
            ui.removeCallbacks(watch)
            ui.postDelayed(watch, 200)
        } catch (e: RemoteException) { active = false; macro = null; toast("Service disconnected") }
    }

    // overlay hanya tampil saat game yang terdaftar ada di depan
    private var inGame = false
    private var alive = true
    private val gameTick = object : Runnable {
        override fun run() {
            val m = macro
            kotlin.concurrent.thread {
                val out = sh(m, "dumpsys activity activities | grep -E 'mResumedActivity|topResumedActivity' | head -1")
                ui.post {
                    if (!alive) return@post
                    val pkg = Regex(" ([A-Za-z0-9_.]+)/").find(out)?.groupValues?.get(1)
                    if (pkg != null && !out.contains("RecordActivity")) {
                        val game = pkg in getSharedPreferences("games", 0).getStringSet("list", emptySet())!!
                        if (game != inGame) {
                            inGame = game
                            if (!game) {
                                if (editing) finishEdit(true)
                                closePopup(); open = false
                                if (active) setActive(false)
                            }
                            draw()
                        }
                    }
                    ui.removeCallbacks(this); ui.postDelayed(this, 1000)
                }
            }
        }
    }

    private fun sh(m: IMacro?, cmd: String) =
        try { m?.shell(arrayOf("sh", "-c", cmd)) ?: "" } catch (_: RemoteException) { "" }

    // statistik hanya dibaca selagi panel terbuka
    private val stats = HashMap<String, TextView>()
    private var cpuLast = 0L to 0L
    private var frameLast = 0L to 0L
    private val statsTick = object : Runnable {
        override fun run() {
            val m = macro
            kotlin.concurrent.thread {
                val out = sh(m, "head -1 /proc/stat; echo G $(cat /sys/class/kgsl/kgsl-3d0/gpu_busy_percentage " +
                    "/sys/kernel/ged/hal/gpu_utilization /sys/class/misc/mali0/device/utilization 2>/dev/null | head -1); " +
                    "for z in /sys/class/thermal/thermal_zone*; do case $(cat \$z/type 2>/dev/null) in " +
                    "*cpu*) echo T $(cat \$z/temp 2>/dev/null); break;; esac; done; " +
                    "dumpsys SurfaceFlinger --timestats -dump -maxlayers 1 | grep -m1 totalFrames")
                ui.post { if (alive && open) { showStats(out); ui.removeCallbacks(this); ui.postDelayed(this, 1000) } }
            }
        }
    }

    private fun showStats(out: String) {
        val lines = out.lines()
        fun field(tag: String) = lines.firstOrNull { it.startsWith("$tag ") }?.split(Regex("\\s+"))
            ?.getOrNull(1)?.trimEnd('%')?.toIntOrNull()
        lines.firstOrNull { it.startsWith("cpu") }?.split(Regex("\\s+"))?.drop(1)?.mapNotNull { it.toLongOrNull() }?.let {
            if (it.size > 4) {
                val total = it.take(8).sum(); val idle = it[3] + it[4]
                val dt = total - cpuLast.first
                if (cpuLast.first > 0 && dt > 0) stats["CPU"]?.text = "${100 - (idle - cpuLast.second) * 100 / dt}%\nCPU"
                cpuLast = total to idle
            }
        }
        stats["GPU"]?.text = (field("G")?.let { "$it%" } ?: "--") + "\nGPU"
        val now = android.os.SystemClock.elapsedRealtime()
        Regex("totalFrames\\s*=\\s*(\\d+)").find(out)?.groupValues?.get(1)?.toLong()?.let {
            val dt = now - frameLast.second
            if (dt in 1..2500 && it >= frameLast.first) stats["FPS"]?.text = "${(it - frameLast.first) * 1000 / dt}\nFPS"
            frameLast = it to now
        }
        val battery = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val mem = ActivityManager.MemoryInfo().also { getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        val cpuTemp = field("T")?.let { "CPU ${if (it > 1000) it / 1000 else it}°   " } ?: ""
        stats["info"]?.text = cpuTemp + "Batt ${battery?.getIntExtra("level", 0)}%  " +
            "${(battery?.getIntExtra("temperature", 0) ?: 0) / 10}°   RAM ${100 - mem.availMem * 100 / mem.totalMem}%"
    }

    private fun tile(label: String, icon: Int, on: Boolean = false, act: () -> Unit) =
        btn(label, icon, if (on) BLUE else attr(M.attr.colorSurfaceContainerHigh), text = true, action = act).apply {
            iconGravity = MaterialButton.ICON_GRAVITY_TOP; textSize = 10f; cornerRadius = dp(14); maxLines = 1
            setPadding(0, dp(6), 0, dp(4))
        }

    private var wasOpen = false
    private fun draw() {
        panel.removeAllViews()
        panel.visibility = if (hideAll && !editing) View.GONE else View.VISIBLE
        if (!editing) killTool()
        drawRings(); drawLabel(); drawCross(); drawFps()
        val opening = open && !wasOpen
        wasOpen = open && !editing
        if (!open || editing) ui.removeCallbacks(statsTick)
        panel.background = null
        if (!open && !editing) {
            val handle = View(this).apply {
                background = GradientDrawable().apply {
                    cornerRadii = floatArrayOf(0f, 0f, 20f, 20f, 20f, 20f, 0f, 0f)
                    setColor(if (active) PINK else 0x99FF5A5F.toInt())
                }
                setOnTouchListener { _, e -> if (e.action == MotionEvent.ACTION_UP) { open = true; draw() }; true }
            }
            panel.addView(handle, LinearLayout.LayoutParams(dp(12), dp(56)))
            return
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                cornerRadii = floatArrayOf(0f, 0f, 60f, 60f, 60f, 60f, 0f, 0f); setColor(0xF2000000.toInt())
                setStroke(dp(1), 0x66FF5A5F)
            }
        }
        fun line(vararg views: View) {
            val r = LinearLayout(this).apply { gravity = Gravity.CENTER }
            views.forEach { r.addView(it, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) }) }
            box.addView(r)
        }
        if (editing) {
            line(tile("Save", R.drawable.ic_check, true) { finishEdit(true) },
                tile("Cancel", R.drawable.ic_close) { finishEdit(false) },
                tile("Snap", R.drawable.ic_snap, prefs.getBoolean("snap", true)) {
                    prefs.edit().putBoolean("snap", !prefs.getBoolean("snap", true)).apply(); draw()
                })
        } else {
            box.addView(note(java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(java.util.Date()) + "   Sally Turbo", 12f))
            val gauges = LinearLayout(this).apply { gravity = Gravity.CENTER }
            for ((key, size) in listOf("CPU" to 58, "FPS" to 76, "GPU" to 58)) {
                val v = note("--\n$key", if (key == "FPS") 16f else 12f).apply {
                    gravity = Gravity.CENTER
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setStroke(dp(3), PINK) }
                }
                stats[key] = v
                gauges.addView(v, LinearLayout.LayoutParams(dp(size), dp(size)).apply { setMargins(dp(8), 0, dp(8), 0) })
            }
            box.addView(gauges)
            val info = note("", 11f).apply { gravity = Gravity.CENTER }
            stats["info"] = info; box.addView(info)
            val hidden = prefs.getBoolean("hide", false)
            line(tile(if (active) "Stop" else "Start", if (active) R.drawable.ic_stop else R.drawable.ic_play, active) {
                    setActive(!active); open = false; draw()
                },
                tile("Editor", R.drawable.ic_tune) {
                    if (screen().x < screen().y) toast("Rotate to landscape")
                    else { if (active) setActive(false); open = false; draw(); showPopup() }
                },
                tile("Layout", R.drawable.ic_move) { if (active) setActive(false); startEdit() })
            line(tile("Buttons", if (hidden) R.drawable.ic_eye_off else R.drawable.ic_eye, !hidden) {
                    prefs.edit().putBoolean("hide", !hidden).apply(); draw()
                },
                tile("Crosshair", R.drawable.ic_aim, prefs.getBoolean("x_on", false)) {
                    prefs.edit().putBoolean("x_on", !prefs.getBoolean("x_on", false)).apply(); draw()
                },
                tile("Record", if (RecorderService.running) R.drawable.ic_stop else R.drawable.ic_record, RecorderService.running) {
                    if (RecorderService.running) stopService(Intent(this, RecorderService::class.java))
                    else startActivity(Intent(this, RecordActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    open = false; draw()
                })
            line(tile("Launcher", R.drawable.ic_app) {
                    open = false; draw()
                    startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                },
                tile("Close", R.drawable.ic_close) { stopSelf() })
            ui.removeCallbacks(statsTick)
            val m = macro
            kotlin.concurrent.thread { sh(m, "dumpsys SurfaceFlinger --timestats -enable"); ui.post(statsTick) }
        }
        panel.addView(box, LinearLayout.LayoutParams(dp(250), -2))
        if (opening) {
            box.translationX = -dp(260).toFloat(); box.alpha = 0f
            box.animate().translationX(0f).alpha(1f).setDuration(220)
                .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
        }
    }

    override fun onDestroy() {
        Shizuku.removeBinderDeadListener(shizukuDead)
                redraw = null
        alive = false; ui.removeCallbacks(gameTick); ui.removeCallbacks(statsTick)
        stopFps()
        cross?.let { wm.removeView(it) }
        ui.removeCallbacks(watch)
        getSystemService(DisplayManager::class.java).unregisterDisplayListener(rotation)
        unregisterReceiver(screenOff)
        try { macro?.stop(); Shizuku.unbindUserService(args, conn, true) } catch (_: Exception) {}
        destroyPopup()
        clearMarkers()
        rings.forEach { wm.removeView(it.first) }
        label?.let { wm.removeView(it) }
        wm.removeView(panel)
        super.onDestroy()
    }
}
