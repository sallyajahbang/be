package com.sally.macro

import android.app.Activity
import android.content.ComponentName
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.IBinder
import android.widget.*
import rikka.shizuku.Shizuku

class MainActivity : Activity() {
    private var service: IMacro? = null
    private lateinit var info: TextView
    private val conn = object : ServiceConnection {
        override fun onServiceConnected(n: ComponentName, b: IBinder) {
            service = IMacro.Stub.asInterface(b); info.text = "Service siap"
        }
        override fun onServiceDisconnected(n: ComponentName) { service = null }
    }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        val prefs = getSharedPreferences("cfg", MODE_PRIVATE)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 40, 40, 40) }
        info = TextView(this).apply { text = "Posisi dalam % layar landscape" }
        box.addView(info)

        fun slider(key: String, label: String, def: Int): () -> Int {
            val t = TextView(this)
            val bar = SeekBar(this).apply { max = 100; progress = prefs.getInt(key, def) }
            t.text = "$label: ${bar.progress}"
            bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(b: SeekBar, p: Int, u: Boolean) {
                    t.text = "$label: $p"; prefs.edit().putInt(key, p).apply()
                }
                override fun onStartTrackingTouch(b: SeekBar) {}
                override fun onStopTrackingTouch(b: SeekBar) {}
            })
            box.addView(t); box.addView(bar)
            return { bar.progress }
        }
        val tx = slider("tx", "Pemicu X", 85)
        val ty = slider("ty", "Pemicu Y", 65)
        val px = slider("px", "Titik geser X", 65)
        val py = slider("py", "Titik geser Y", 35)
        val speed = slider("speed", "Sensitivitas", 30)
        val flip = CheckBox(this).apply { text = "Landscape terbalik" }
        box.addView(flip)

        fun button(label: String, action: () -> Unit) =
            box.addView(Button(this).apply { text = label; setOnClickListener { action() } })

        button("1. Hubungkan Shizuku") {
            when {
                !Shizuku.pingBinder() -> info.text = "Shizuku belum jalan"
                Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED -> Shizuku.requestPermission(1)
                else -> Shizuku.bindUserService(
                    Shizuku.UserServiceArgs(ComponentName(packageName, MacroService::class.java.name))
                        .daemon(false).processNameSuffix("macro").version(1), conn)
            }
        }
        button("2. Mulai tes (60 detik)") {
            val bin = applicationInfo.nativeLibraryDir + "/libmerger.so"
            val args = arrayOf(bin, "${tx()}", "${ty()}", "${px()}", "${py()}", "${speed()}",
                if (flip.isChecked) "1" else "0")
            service?.start(args) ?: run { info.text = "Hubungkan dulu" }
        }
        button("Stop") { service?.stop() }
        button("Cek status") { info.text = service?.status() ?: "Belum terhubung" }
        setContentView(ScrollView(this).apply { addView(box) })
    }
}
