package com.sally.waclient

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.os.Build
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import android.content.Context

class MyApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val version = packageManager.getPackageInfo(packageName, 0).versionName
        breadcrumb(this, "Application.onCreate version=$version")
        installCrashLogger(this)
        dumpExitReasons(this)
    }
}

// Crash Java di thread mana pun -> crash.txt
private fun installCrashLogger(app: Application) {
    val base = appBaseDir(app)
    val previous = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { thread, error ->
        runCatching {
            val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
            File(base, "crash.txt").appendText(
                "=== $time thread=${thread.name}\n${Log.getStackTraceString(error)}\n\n"
            )
        }
        previous?.uncaughtException(thread, error)
    }
}

// Riwayat alasan proses berhenti (Android 11+): kehabisan memori, crash native, dll.
// Ditulis ke exit.txt, ditimpa setiap app dibuka.
@SuppressLint("NewApi")
private fun dumpExitReasons(app: Application) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
    runCatching {
        val base = appBaseDir(app)
        val am = app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val list = am.getHistoricalProcessExitReasons(app.packageName, 0, 5)
        val sb = StringBuilder()
        for (info: ApplicationExitInfo in list) {
            val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(info.timestamp))
            sb.append("=== $time reason=${info.reason} status=${info.status} desc=${info.description}\n")
            info.traceInputStream?.use { sb.append(it.bufferedReader().readText()).append("\n") }
            sb.append("\n")
        }
        File(base, "exit.txt").writeText(if (sb.isEmpty()) "tidak ada riwayat\n" else sb.toString())
    }
}
