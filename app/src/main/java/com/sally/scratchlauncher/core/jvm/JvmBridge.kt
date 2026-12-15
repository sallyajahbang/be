package com.sally.scratchlauncher.core.jvm

/**
 * Bridge into the native launch layer (app/src/main/cpp).
 *
 * STATUS: skeleton only. For Minecraft Java to actually run on Android from
 * this codebase, this class needs a real backend behind it:
 *
 *  1. A JRE/JVM built for Android (arm64) — e.g. compiling OpenJDK for
 *     Android, or embedding a prebuilt Android-targeted JRE.
 *  2. An OpenGL-desktop-to-GLES translation layer (GL4ES, ANGLE, or a Zink/
 *     Mesa build) so LWJGL's OpenGL calls resolve to something Android's
 *     driver understands.
 *  3. LWJGL native libraries (.so) rebuilt against that translation layer.
 *
 * Each of those is its own multi-week build/porting project. This class
 * defines the Kotlin-facing contract now so the rest of the app (UI,
 * downloader, version management) can be built and tested independently of
 * that native work.
 */
object JvmBridge {

    init {
        // Will throw UnsatisfiedLinkError until libscratchjvm.so actually
        // implements these natives — expected at this stage.
        System.loadLibrary("scratchjvm")
    }

    /**
     * Starts the embedded JVM with the given classpath and main-class args.
     * Returns immediately; use [isRunning] / a callback (not yet defined) to
     * track game lifecycle once the native side is implemented.
     */
    external fun nativeLaunch(
        javaHome: String,
        classpath: String,
        mainClass: String,
        jvmArgs: Array<String>,
        gameArgs: Array<String>
    ): Int

    external fun isRunning(): Boolean

    external fun requestStop()
}
