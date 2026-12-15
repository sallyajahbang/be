package com.sally.scratchlauncher

import android.app.Application

class LauncherApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // Native libs (JVM bridge, GL translation layer) are loaded lazily
        // from GameActivity/JvmBridge, not at app startup.
    }
}
