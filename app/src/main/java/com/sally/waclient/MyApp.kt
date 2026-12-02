package com.sally.waclient

import android.app.Application
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MyApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val version = packageManager.getPackageInfo(packageName, 0).versionName
        breadcrumb(this, "Application.onCreate version=$version")
        installCrashLogger(this)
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
