package com.sally.waclient

import android.content.Context
import java.io.File

object NodeEngine {
    private var started = false

    @Synchronized
    fun start(context: Context) {
        if (started) return
        started = true

        val authDir = File(context.filesDir, "auth").apply { mkdirs() }

        // Salin main.js dari assets ke disk (nodejs-mobile butuh file nyata)
        val script = File(context.filesDir, "main.js")
        context.assets.open("nodejs-project/main.js").use { input ->
            script.outputStream().use { input.copyTo(it) }
        }

        // TODO: panggil libnode.so lewat JNI (native glue). Lihat log step diagnostik nm.
        // Sementara engine belum dijalankan, UI tetap bisa dibuka.
        android.util.Log.i("NodeEngine", "script=${script.absolutePath} auth=${authDir.absolutePath}")
    }
}
