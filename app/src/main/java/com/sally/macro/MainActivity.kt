package com.sally.macro

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.*
import rikka.shizuku.Shizuku

class MainActivity : Activity() {
    private lateinit var box: LinearLayout
    private val received = Shizuku.OnBinderReceivedListener { refresh() }
    private val dead = Shizuku.OnBinderDeadListener { refresh() }
    private val result = Shizuku.OnRequestPermissionResultListener { _, _ -> refresh() }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(48, 48, 48, 48) }
        setContentView(ScrollView(this).apply { setBackgroundColor(0xFF121316.toInt()); addView(box) })
        Shizuku.addBinderReceivedListenerSticky(received)
        Shizuku.addBinderDeadListener(dead)
        Shizuku.addRequestPermissionResultListener(result)
    }

    override fun onResume() { super.onResume(); refresh() }

    override fun onDestroy() {
        Shizuku.removeBinderReceivedListener(received)
        Shizuku.removeBinderDeadListener(dead)
        Shizuku.removeRequestPermissionResultListener(result)
        super.onDestroy()
    }

    private fun text(t: String, size: Float = 15f) = box.addView(TextView(this).apply {
        text = t; textSize = size; setTextColor(Color.WHITE); setPadding(0, 24, 0, 8)
    })

    private fun button(label: String, on: Boolean = true, action: () -> Unit) = box.addView(Button(this).apply {
        text = label; isAllCaps = false; isEnabled = on; setOnClickListener { action() }
    })

    private fun refresh() {
        val overlay = Settings.canDrawOverlays(this)
        val running = Shizuku.pingBinder()
        val allowed = running && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        box.removeAllViews()
        text("Sally Macro", 26f)
        text((if (overlay) "✅" else "1️⃣") + " Izin tampil di atas aplikasi lain")
        if (!overlay) button("Beri izin") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        text((if (allowed) "✅" else "2️⃣") + " Shizuku" +
            if (running) "" else ": belum jalan. Buka aplikasi Shizuku lalu tekan Start")
        if (running && !allowed) button("Izinkan Shizuku") { Shizuku.requestPermission(1) }
        text("3️⃣ Mulai")
        button("Tampilkan panel", overlay && allowed) {
            startForegroundService(Intent(this, OverlayService::class.java))
            moveTaskToBack(true)
        }
        button("Tutup panel") { stopService(Intent(this, OverlayService::class.java)) }
        text("Cara pakai:\n• Buka game, ketuk ☰ Macro\n• ⚙ Atur → Atur posisi → Simpan\n" +
            "• Ketuk ▶ Aktifkan\n• Darurat: tekan tombol power")
    }
}
