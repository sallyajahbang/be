package com.sally.waclient

import android.content.Context
import android.app.ActivityManager
import android.system.Os
import android.util.Log
import java.io.File

object NodeEngine {
    private const val TAG = "NodeEngine"
    private var started = false

    init {
        // libnode.so ikut dimuat sebagai dependency dari waclient_bridge
        System.loadLibrary("waclient_bridge")
    }

    // Diimplementasikan di native-lib.cpp, memanggil node::Start
    private external fun startNode(args: Array<String>, crashPath: String): Int

    @Synchronized
    fun start(context: Context) {
        if (started) return
        started = true

        breadcrumb(context, "NodeEngine.start enter")
        val base = appBaseDir(context)
        val authDir = File(base, "auth").apply { mkdirs() }

        // Mode uji: kalau file "no-engine" ada, Node tidak dijalankan (untuk memisahkan penyebab crash)
        if (File(base, "no-engine").exists()) {
            breadcrumb(context, "no-engine flag ada: engine TIDAK dijalankan")
            return
        }

        // nodejs-mobile butuh file nyata di disk, jadi salin main.js dari assets
        val script = File(base, "main.js")
        context.assets.open("nodejs-project/main.js").use { input ->
            script.outputStream().use { input.copyTo(it) }
        }

        breadcrumb(context, "main.js copied, starting thread")
        // Android tidak punya TMPDIR bawaan; nodejs-mobile (dan plugin resminya) memakai cacheDir
        Os.setenv("TMPDIR", context.cacheDir.absolutePath, true)
        breadcrumb(context, "TMPDIR=${context.cacheDir.absolutePath}")
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        breadcrumb(context, "mem avail=${mi.availMem / 1048576}MB total=${mi.totalMem / 1048576}MB lowMemory=${mi.lowMemory}")
        val nativeCrash = File(base, "native-crash.txt")

        Thread {
            Log.i(TAG, "starting node: ${script.absolutePath}")
            breadcrumb(context, "calling node::Start")
            val code = startNode(arrayOf("node", script.absolutePath, authDir.absolutePath), nativeCrash.absolutePath)
            Log.e(TAG, "node exited with code $code")
            breadcrumb(context, "node::Start returned $code")
        }.apply {
            name = "node-engine"
            isDaemon = true
            start()
        }
    }
}
