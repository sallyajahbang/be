package com.sally.scratchlauncher.core

import com.sally.scratchlauncher.core.download.GameFilesInstaller
import com.sally.scratchlauncher.core.download.InstallProgress
import com.sally.scratchlauncher.core.download.InstalledVersion
import com.sally.scratchlauncher.core.download.MojangVersion
import com.sally.scratchlauncher.core.jvm.JvmBridge
import java.io.File

sealed class LaunchState {
    data class Installing(val progress: InstallProgress) : LaunchState()
    data class ReadyToLaunch(val installed: InstalledVersion) : LaunchState()
    data class NativeLaunchUnavailable(val installed: InstalledVersion) : LaunchState()
    data class Error(val error: Throwable) : LaunchState()
}

/**
 * High-level orchestrator for "Play" once a version is selected:
 *   1. resolve version JSON -> libraries + client jar + assets      [done]
 *   2. download anything missing                                    [done]
 *   3. build classpath                                               [done]
 *   4. hand off to JvmBridge.nativeLaunch                 [stub — see JvmBridge]
 *
 * Steps 1-3 are fully implemented via [GameFilesInstaller] — a version can
 * be resolved and fully downloaded today. Step 4 depends on the native
 * JVM/GL layer described in JvmBridge; nativeLaunch currently returns -1
 * (not implemented), so [launch] will emit [LaunchState.NativeLaunchUnavailable]
 * rather than silently pretending the game started.
 */
class LaunchController(
    private val installer: GameFilesInstaller
) {
    suspend fun launch(
        version: MojangVersion,
        onState: (LaunchState) -> Unit
    ) {
        try {
            val installed = installer.install(version) { progress ->
                onState(LaunchState.Installing(progress))
                if (progress is InstallProgress.Failed) {
                    onState(LaunchState.Error(progress.error))
                }
            }

            onState(LaunchState.ReadyToLaunch(installed))

            val classpath = buildClasspath(installed)
            val result = JvmBridge.nativeLaunch(
                javaHome = "", // not yet resolved — see JvmBridge doc comment
                classpath = classpath,
                mainClass = installed.mainClass,
                jvmArgs = emptyArray(),
                gameArgs = emptyArray()
            )

            if (result != 0) {
                onState(LaunchState.NativeLaunchUnavailable(installed))
            }
        } catch (e: Exception) {
            onState(LaunchState.Error(e))
        }
    }

    private fun buildClasspath(installed: InstalledVersion): String {
        val separator = File.pathSeparator
        return (installed.libraryJars + installed.clientJar)
            .joinToString(separator) { it.absolutePath }
    }
}
