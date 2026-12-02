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

        // nodejs-mobile butuh file nyata di disk, jadi salin main.js dari assets
        val script = File(context.filesDir, "main.js")
        context.assets.open("nodejs-project/main.js").use { input ->
            script.outputStream().use { input.copyTo(it) }
        }

        Thread {
            // VERIFIKASI: nama class dan method start sesuai versi nodejs-mobile.
            // Blocking, jadi wajib di thread sendiri.
            com.janeasystems.nodejs.NodeJS.start(
                arrayOf("node", script.absolutePath, authDir.absolutePath)
            )
        }.apply {
            name = "node-engine"
            isDaemon = true
            start()
        }
    }
}
