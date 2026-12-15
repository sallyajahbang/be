package com.sally.scratchlauncher.core

import android.app.Activity
import android.os.Bundle
import android.view.SurfaceView

/**
 * Hosts the running game surface. Lives in the :game process (see
 * AndroidManifest) so that a native crash in the JVM/GL bridge doesn't take
 * the launcher UI down with it.
 *
 * Not wired to JvmBridge yet — see core/jvm/JvmBridge.kt for status.
 */
class GameActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val surfaceView = SurfaceView(this)
        setContentView(surfaceView)
    }
}
