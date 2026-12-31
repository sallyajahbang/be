package com.sally.macro

import android.app.*
import android.content.pm.PackageManager
import android.content.*
import android.text.*
import com.google.android.material.checkbox.MaterialCheckBox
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
    private var sp = -1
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
                val w = st.split(' ')
                val np = (w.getOrNull(1)?.toIntOrNull() ?: 0) - 1
                val ns = (w.getOrNull(2)?.toIntOrNull() ?: 0) - 1
                if (np != curP || ns != curS) { curP = np; curS = ns; drawRings(); drawLabel() }
            } else if (st != "mulai") { active = false; draw(); toast("Gagal: $st"); return }
            ui.postDelayed(this, 30)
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
        cur = prefs.getInt("cur", 0).coerceIn(0, presets.length() - 1)
        bind()
        lastRot = wm.defaultDisplay.rotation
        getSystemService(DisplayManager::class.java).registerDisplayListener(rotation, ui)
        registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF))
        panel = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        panelLp = params(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT)
        panelLp.y = 100
        panel.setPadding(dp(2), dp(2), dp(2), dp(2))
        panel.background = GradientDrawable().apply { cornerRadius = dp(20).toFloat(); setColor(0xE6141518.toInt()) }
        wm.addView(panel, panelLp)
        draw()
    }

    private fun newId() = java.util.UUID.randomUUID().toString().take(8)

    private fun newAction(n: Int) = JSONObject().put("id", newId()).put("mode", 0).put("val", 100).put("u", 1)
        .put("px", 0.65 - n * 0.07).put("py", 0.35)

    private fun newTrigger(n: Int) = JSONObject().put("tx", 0.85 - n / 4 * 0.1).put("ty", 0.72 - n % 4 * 0.18)
        .put("a", JSONArray().put(newAction(n)))

    private fun newButton(n: Int) = JSONObject().put("n", "Preset ${n + 1}").put("x", 0.35 + n * 0.08)
        .put("y", 0.12).put("v", JSONObject()).put("s", JSONArray())

    private fun addPreset() {
        presets.put(JSONObject().put("t", JSONArray().put(newTrigger(0))).put("p", JSONArray()))
        save()
    }

    // lengkapi data dari versi lama
    private fun migrate() {
        for (i in 0 until presets.length()) {
            val m = presets.getJSONObject(i)
            if (!m.has("p")) m.put("p", JSONArray())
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
    private val rings = mutableListOf<Pair<View, Int>>() // view, preset induk (-1 = selalu tampil)
    private var ringKey = ""

    private fun drawRings() {
        val s = screen()
        val m = presets.getJSONObject(cur)
        val key = "$m${s.x}x${s.y}"
        if (key != ringKey) {
            ringKey = key
            rings.forEach { wm.removeView(it.first) }; rings.clear()
            fun ring(o: JSONObject, kx: String, ky: String, label: String, parent: Int) {
                val v = TextView(this).apply {
                    text = label; textSize = 9f; setTextColor(PINK); gravity = Gravity.CENTER; visibility = View.GONE
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setStroke(dp(1), PINK) }
                }
                val d = s.y * size(o) / 100
                val lp = params(d, d)
                lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                lp.alpha = 0.6f
                lp.x = (o.getDouble(kx) * s.x).toInt() - d / 2
                lp.y = (o.getDouble(ky) * s.y).toInt() - d / 2
                wm.addView(v, lp); rings.add(v to parent)
            }
            m.getJSONArray("t").objects().forEachIndexed { i, g -> ring(g, "tx", "ty", "${i + 1}", -1) }
            m.getJSONArray("p").objects().forEachIndexed { i, b ->
                ring(b, "x", "y", b.getString("n"), -1)
                b.getJSONArray("s").objects().forEach { ring(it, "x", "y", it.getString("n"), i) }
            }
        }
        val show = !prefs.getBoolean("hide", false) && !editing && popup == null && s.x > s.y
        for ((v, parent) in rings)
            v.visibility = if (show && (parent < 0 || !active || parent == curP)) View.VISIBLE else View.GONE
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

    private val names = listOf("Tarik", "Beruntun", "Tap", "Tahan")

    private fun showMarkers() {
        editing = true; drawRings()
        val m = presets.getJSONObject(cur); val t = m.getJSONArray("t").objects()
        t.forEachIndexed { i, g ->
            if (tp < 0 || tp == i) marker("PEMICU\n${i + 1}", RED, g, "tx", "ty", size(g))
            if (tp == i) g.getJSONArray("a").objects().forEachIndexed { k, a ->
                marker("${k + 1}\n${names[a.getInt("mode")]}", PINK, a, "px", "py")
            }
        }
        if (tp < 0) {
            val all = m.getJSONArray("p").objects()
            val shown = if (pp >= 0) listOf(all[pp]) + all[pp].getJSONArray("s").objects() else all
            shown.forEach { marker(it.getString("n"), PINK, it, "x", "y", size(it)) }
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
            setIconResource(icon); iconTint = ColorStateList.valueOf(PINK)
            iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START; iconPadding = if (text) dp(6) else 0
            textSize = 12f; iconSize = dp(18); insetTop = 0; insetBottom = 0
            minWidth = dp(36); minimumWidth = dp(36); minHeight = dp(36); minimumHeight = dp(36)
            setPadding(dp(9), 0, dp(9), 0)
            layoutParams = LinearLayout.LayoutParams(-2, -2)
            // tanpa bayangan, supaya tidak tampak sebagai kotak per tombol
            if (color == Color.TRANSPARENT) { stateListAnimator = null; elevation = 0f }
            setOnClickListener { action() }
        }

    private fun note(t: String, size: Float = 14f) = TextView(ui3).apply {
        text = t; textSize = size; setTextColor(FG); setPadding(dp(6), dp(4), dp(6), dp(4))
    }

    // judul di kiri (melebar), tombol ikon di kanan
    private fun row(to: LinearLayout, title: String, vararg views: View) {
        val r = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        r.addView(note(title), LinearLayout.LayoutParams(0, -2, 1f))
        views.firstOrNull { it.contentDescription?.startsWith("Edit") == true || it.contentDescription == "Pakai dan edit" }
            ?.let { edit -> r.getChildAt(0).setOnClickListener { edit.performClick() } }
        views.forEach { r.addView(it, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(2) }) }
        to.addView(r)
    }

    private var pp = -1

    private fun refresh() { save(); showPopup() }

    private fun drawLabel() {
        val v = label ?: TextView(this).apply {
            textSize = 14f; setTextColor(Color.RED); typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
            val lp = params(dp(260), WindowManager.LayoutParams.WRAP_CONTENT)
            lp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; lp.y = dp(4)
            lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            lp.alpha = 0.8f
            wm.addView(this, lp); label = this
        }
        v.visibility = if (active) View.VISIBLE else View.GONE
        if (!active) return
        val b = presets.getJSONObject(cur).getJSONArray("p").optJSONObject(curP)
        val sub = b?.getJSONArray("s")?.optJSONObject(curS)
        v.text = (b?.getString("n") ?: "Dasar") + (sub?.let { " - " + it.getString("n") } ?: "")
    }

    private fun slider(to: LinearLayout, title: String, from: Int, max: Int, v: Int, set: (Int) -> Unit) {
        val head = note("$title: $v", 12f)
        val bar = Slider(ui3).apply {
            valueFrom = from.toFloat(); valueTo = max.toFloat(); stepSize = 1f
            value = v.coerceIn(from, max).toFloat(); labelBehavior = LabelFormatter.LABEL_GONE
            addOnChangeListener { _, x, _ -> head.text = "$title: ${x.toInt()}"; set(x.toInt()); save() }
        }
        fun step(d: Int) { bar.value = (bar.value + d).coerceIn(bar.valueFrom, bar.valueTo) }
        val line = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        line.addView(head, LinearLayout.LayoutParams(dp(130), -2))
        line.addView(btn("Kurangi", R.drawable.ic_remove) { step(-1) })
        line.addView(bar, LinearLayout.LayoutParams(0, -2, 1f))
        line.addView(btn("Tambah", R.drawable.ic_add) { step(1) })
        to.addView(line)
    }

    private fun valueSlider(to: LinearLayout, mode: Int, v: Int, set: (Int) -> Unit) =
        slider(to, if (mode == 0) "Kecepatan tarikan" else "Tembakan per detik",
            1, if (mode == 0) 300 else 30, v, set)

    private fun showPopup() {
        closePopup()
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val m = presets.getJSONObject(cur)
        val t = m.getJSONArray("t"); val p = m.getJSONArray("p")
        if (tp >= t.length()) tp = -1
        if (pp >= p.length()) pp = -1
        val full = actions(m).size >= 6
        fun place() = btn("Atur posisi", R.drawable.ic_app, BLUE) { closePopup(); showMarkers(); draw() }
        fun back() = btn("Kembali", R.drawable.ic_back) { if (sp >= 0) sp = -1 else { tp = -1; pp = -1 }; showPopup() }
        fun addAction(a: JSONArray) = btn("Aksi", R.drawable.ic_add, text = true) {
            if (actions(m).size >= 6) toast("Batas 6 aksi") else { a.put(newAction(a.length())); refresh() }
        }
        if (help) {
            box.addView(note("Satu pemicu bisa punya banyak aksi, semuanya jalan bersamaan.\n" +
                "Tombol preset hanya mengganti sensitivitas aksi yang dipilih.\nDarurat: tekan tombol power."))
        } else if (listing) {
            row(box, "Daftar makro")
            for (i in 0 until presets.length()) {
                var sure = false
                row(box, "Makro ${i + 1}" + if (i == cur) " (dipakai)" else "",
                    btn("Pakai dan edit", R.drawable.ic_edit, BLUE) {
                        cur = i; prefs.edit().putInt("cur", i).apply(); listing = false; showPopup()
                    },
                    btn("Hapus", R.drawable.ic_delete) {
                        if (presets.length() == 1) toast("Minimal satu makro")
                        else if (sure) { presets.remove(i); cur = 0; prefs.edit().putInt("cur", 0).apply(); refresh() }
                        else { sure = true; toast("Ketuk lagi untuk menghapus") }
                    })
            }
            if (presets.length() < 4) box.addView(btn("Tambah makro", R.drawable.ic_add, text = true) { addPreset(); showPopup() })
        } else if (tp >= 0) {
            val g = t.getJSONObject(tp); val a = g.getJSONArray("a")
            row(box, "Pemicu ${tp + 1}", back(), place())
            slider(box, "Ukuran tombol", 6, 30, size(g)) { g.put("d", it) }
            a.objects().forEachIndexed { i, x ->
                val mode = x.getInt("mode")
                row(box, "Aksi ${i + 1}: ${names[mode]}", btn("Hapus aksi", R.drawable.ic_delete) {
                    if (a.length() > 1) { a.remove(i); refresh() } else toast("Minimal satu aksi") })
                val types = LinearLayout(this)
                val icons = listOf(R.drawable.ic_down, R.drawable.ic_bolt, R.drawable.ic_play, R.drawable.ic_stop)
                names.forEachIndexed { n, name ->
                    types.addView(btn(name, icons[n], if (n == mode) BLUE else GREY) {
                        if (n != mode) {
                            x.put("mode", n).put("val", if (n == 1) 10 else 100)
                            p.objects().forEach { b -> b.getJSONObject("v").remove(x.getString("id"))
                                b.getJSONArray("s").objects().forEach { it.getJSONObject("v").remove(x.getString("id")) } }
                        }
                        refresh() },
                        LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(4) })
                }
                box.addView(types)
                if (mode < 2) valueSlider(box, mode, x.getInt("val")) { x.put("val", it) }
            }
            box.addView(addAction(a))
        } else if (pp >= 0) {
            val parent = p.getJSONObject(pp); val subs = parent.getJSONArray("s")
            if (sp >= subs.length()) sp = -1
            val b = if (sp >= 0) subs.getJSONObject(sp) else parent
            val set = b.getJSONObject("v")
            row(box, if (sp >= 0) "Tombol di ${parent.getString("n")}" else "Tombol preset", back(), place())
            box.addView(EditText(ui3).apply {
                setText(b.getString("n")); setTextColor(FG); setSingleLine()
                filters = arrayOf(InputFilter.LengthFilter(12))
                addTextChangedListener(object : TextWatcher {
                    override fun afterTextChanged(e: Editable) { b.put("n", e.toString()); save() }
                    override fun beforeTextChanged(c: CharSequence?, a: Int, n: Int, x: Int) {}
                    override fun onTextChanged(c: CharSequence?, a: Int, n: Int, x: Int) {}
                })
            })
            slider(box, "Ukuran tombol", 6, 30, size(b)) { b.put("d", it) }
            box.addView(note("Centang aksi yang sensitivitasnya diganti"))
            t.objects().forEachIndexed { i, g ->
                g.getJSONArray("a").objects().forEachIndexed { k, x ->
                    val id = x.getString("id")
                    if (x.getInt("mode") < 2) {
                        box.addView(MaterialCheckBox(ui3).apply {
                            text = "Pemicu ${i + 1}, aksi ${k + 1}: ${names[x.getInt("mode")]}"
                            setTextColor(FG); isChecked = set.has(id)
                            setOnCheckedChangeListener { _, on ->
                                if (on) set.put(id, parent.getJSONObject("v").optInt(id, x.getInt("val"))) else set.remove(id)
                                refresh()
                            }
                        })
                        if (set.has(id)) valueSlider(box, x.getInt("mode"), set.getInt(id)) { set.put(id, it) }
                    }
                }
            }
            if (sp < 0) {
                row(box, "Tombol tambahan (muncul saat preset ini aktif)")
                subs.objects().forEachIndexed { i, c ->
                    row(box, c.getString("n"), btn("Edit", R.drawable.ic_edit, BLUE) { sp = i; showPopup() },
                        btn("Hapus", R.drawable.ic_delete) { subs.remove(i); refresh() })
                }
                if (subs.length() < 4) {
                    val add = LinearLayout(this)
                    listOf("Jongkok", "Tiarap", "Lainnya").forEach { name ->
                        add.addView(btn(name, R.drawable.ic_add, text = true) {
                            subs.put(newButton(subs.length()).put("n", name).put("y", 0.3)); refresh()
                        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(4) })
                    }
                    box.addView(add)
                }
            }
        } else {
            row(box, "Makro ${cur + 1}", btn("Daftar makro", R.drawable.ic_back) { listing = true; showPopup() }, place())
            t.objects().forEachIndexed { i, g ->
                val a = g.getJSONArray("a")
                row(box, "Pemicu ${i + 1} (${a.length()} aksi)\n" + a.objects().joinToString { names[it.getInt("mode")] },
                    addAction(a),
                    btn("Edit", R.drawable.ic_edit, BLUE) { tp = i; showPopup() },
                    btn("Hapus", R.drawable.ic_delete) { t.remove(i); refresh() })
            }
            if (!full) box.addView(btn("Tambah pemicu", R.drawable.ic_add, text = true) { t.put(newTrigger(t.length())); refresh() })
            row(box, "Tombol preset")
            p.objects().forEachIndexed { i, b ->
                row(box, b.getString("n"), btn("Edit", R.drawable.ic_edit, BLUE) { pp = i; showPopup() },
                    btn("Hapus", R.drawable.ic_delete) { p.remove(i); refresh() })
            }
            if (p.length() < 6) box.addView(btn("Tambah preset", R.drawable.ic_add, text = true) { p.put(newButton(p.length())); refresh() })
        }

        fun nav() { tp = -1; pp = -1; sp = -1; showPopup() }
        val side = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        side.addView(btn("Makro", R.drawable.ic_menu, if (help) GREY else BLUE) { help = false; listing = true; nav() })
        side.addView(btn("Bantuan", R.drawable.ic_help, if (help) BLUE else GREY) { help = true; nav() })
        side.addView(btn("Tutup", R.drawable.ic_close) { closePopup(); draw() })

        val root = LinearLayout(this).apply {
            setPadding(dp(6), dp(8), dp(8), dp(8))
            background = Skin.of(this@OverlayService, dp(16).toFloat())
        }
        root.addView(side, LinearLayout.LayoutParams(-2, -1).apply { marginEnd = dp(6) })
        root.addView(ScrollView(this).apply { addView(box) }, LinearLayout.LayoutParams(0, -1, 1f))

        val s = screen()
        val lp = params((s.x * 0.8f).toInt(), (s.y * 0.92f).toInt())
        lp.x = (s.x * 0.1f).toInt(); lp.y = (s.y * 0.04f).toInt()
        // halaman nama preset butuh fokus supaya keyboard muncul
        if (pp >= 0) lp.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        popup = root
        wm.addView(root, lp)
        drawRings()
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
            fun radius(o: JSONObject) = "${size(o) * 5}"
            val macroNow = presets.getJSONObject(cur)
            for (g in macroNow.getJSONArray("t").objects()) for (x in g.getJSONArray("a").objects())
                a += listOf("T", "${x.getInt("mode")}", pm(g, "tx"), pm(g, "ty"), radius(g),
                    pm(x, "px"), pm(x, "py"), "${x.getInt("val")}")
            macroNow.getJSONArray("p").objects().forEachIndexed { i, b ->
                val set = b.getJSONObject("v")
                fun vals(child: JSONObject?) = actions(macroNow).map {
                    val id = it.getString("id")
                    "${child?.optInt(id, set.optInt(id, it.getInt("val"))) ?: set.optInt(id, it.getInt("val"))}"
                }
                a += listOf("P", pm(b, "x"), pm(b, "y"), radius(b)) + vals(null)
                b.getJSONArray("s").objects().forEach {
                    a += listOf("C", "$i", pm(it, "x"), pm(it, "y"), radius(it)) + vals(it.getJSONObject("v"))
                }
            }
            curP = -1; curS = -1
            m.start(a.toTypedArray())
            active = true
            toast("Macro aktif. Lepas semua jari sebentar")
            ui.removeCallbacks(watch)
            ui.postDelayed(watch, 1500)
        } catch (e: RemoteException) { active = false; macro = null; toast("Service terputus") }
    }

    private fun draw() {
        panel.removeAllViews()
        fun item(v: View) = panel.addView(v, LinearLayout.LayoutParams(-2, -2))
        val head = btn("Geser atau buka panel", if (active) R.drawable.ic_bolt else R.drawable.ic_app) {}
        item(head)
        drag(head, panelLp, panel, { true }) { open = !open; draw() }
        drawRings(); drawLabel()
        if (editing) {
            item(btn("Simpan", R.drawable.ic_check) { savePositions(); draw(); showPopup() })
            item(btn("Batal", R.drawable.ic_close) { discardMarkers(); draw(); showPopup() })
        } else if (open) {
            item(btn(if (active) "Matikan" else "Aktifkan", if (active) R.drawable.ic_stop else R.drawable.ic_play) { closePopup(); setActive(!active); draw() })
            val hidden = prefs.getBoolean("hide", false)
            item(btn(if (hidden) "Tampilkan tombol" else "Sembunyikan tombol",
                if (hidden) R.drawable.ic_eye_off else R.drawable.ic_eye) {
                prefs.edit().putBoolean("hide", !hidden).apply(); draw()
            })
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
        rings.forEach { wm.removeView(it.first) }
        label?.let { wm.removeView(it) }
        wm.removeView(panel)
        super.onDestroy()
    }
}
