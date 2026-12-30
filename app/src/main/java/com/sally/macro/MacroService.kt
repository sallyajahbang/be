package com.sally.macro

import kotlin.concurrent.thread
import kotlin.system.exitProcess

// Jalan di proses Shizuku (uid shell)
class MacroService : IMacro.Stub() {
    private var proc: Process? = null
    @Volatile private var last = "idle"

    override fun start(args: Array<String>) {
        stop()
        val p = ProcessBuilder(*args).redirectErrorStream(true).start()
        proc = p
        thread { p.inputStream.bufferedReader().forEachLine { last = it } }
    }
    override fun stop() { proc?.destroy(); proc = null }
    override fun status() = last
    override fun destroy() { stop(); exitProcess(0) }
}
