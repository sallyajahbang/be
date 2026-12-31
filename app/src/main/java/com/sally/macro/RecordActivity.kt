package com.sally.macro

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle

// hanya untuk meminta izin rekam layar, lalu langsung menutup
class RecordActivity : Activity() {
    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        if (s == null) startActivityForResult(
            getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent(), 1)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        if (result == RESULT_OK && data != null) startForegroundService(
            Intent(this, RecorderService::class.java).putExtra("code", result).putExtra("data", data))
        finish()
    }
}
