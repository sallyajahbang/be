package com.sally.scratchlauncher.core

import com.sally.scratchlauncher.core.download.MojangVersion

/**
 * High-level orchestrator for "Play" once a version is selected:
 *   1. resolve version JSON -> libraries + client jar + assets
 *   2. download anything missing
 *   3. build classpath + JVM/game args
 *   4. hand off to JvmBridge.nativeLaunch
 *
 * Steps 1-3 are plain Kotlin/network work and can be built fully now.
 * Step 4 depends on the native JVM/GL layer described in JvmBridge — until
 * that exists, this controller can prepare everything up to the handoff
 * point but the actual game process won't start.
 */
class LaunchController {
    suspend fun launch(version: MojangVersion) {
        TODO(
            "Resolve version manifest (${version.url}), download libraries/" +
                "assets/client jar, then call JvmBridge.nativeLaunch"
        )
    }
}
