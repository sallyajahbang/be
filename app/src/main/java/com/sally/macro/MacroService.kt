package com.sally.macro

import kotlin.concurrent.thread
import kotlin.system.exitProcess

// Jalan di proses Shizuku (uid shell)
class MacroService : IMacro.Stub() {
    private var proc: Process? = null
    @Volatile private var last = "idle"

    override fun start(args: Array<String>) {
        stop()
        last = "mulai"
        val p = ProcessBuilder(*args).redirectErrorStream(true).start()
        proc = p
        // stream ditutup saat stop(); tanpa catch, service ikut crash
        thread { try { p.inputStream.bufferedReader().forEachLine { last = it } } catch (_: Exception) {} }
    }
    override fun stop() { proc?.destroy(); proc = null; last = "idle" }
    override fun status() = last
    override fun destroy() { stop(); exitProcess(0) }
}
