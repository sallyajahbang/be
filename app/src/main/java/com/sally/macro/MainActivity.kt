package com.sally.macro

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.*
import rikka.shizuku.Shizuku

class MainActivity : Activity() {
    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        val info = TextView(this)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 40, 40, 40) }
        box.addView(info)
        box.addView(Button(this).apply {
            text = "Tampilkan panel"
            setOnClickListener {
                when {
                    !Settings.canDrawOverlays(context) -> startActivity(Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                    !Shizuku.pingBinder() -> info.text = "Shizuku belum jalan"
                    Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED -> Shizuku.requestPermission(1)
                    else -> {
                        startForegroundService(Intent(context, OverlayService::class.java))
                        info.text = "Panel aktif, buka game"
                    }
                }
            }
        })
        box.addView(Button(this).apply {
            text = "Tutup panel"
            setOnClickListener { stopService(Intent(context, OverlayService::class.java)) }
        })
        setContentView(box)
    }
}
