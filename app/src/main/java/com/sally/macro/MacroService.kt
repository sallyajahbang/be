package com.sally.macro

import kotlin.concurrent.thread
import kotlin.system.exitProcess

// Jalan di proses Shizuku (uid shell)
class MacroService : IMacro.Stub() {
    @Volatile private var proc: Process? = null
    @Volatile private var last = "idle"

    override fun start(args: Array<String>) {
        stop()
        last = "mulai"
        val p = try {
            ProcessBuilder(*args).redirectErrorStream(true).start()
        } catch (e: Exception) {
            last = "cannot start merger: ${e.message}"
            return
        }
        proc = p
        // stream ditutup saat stop(); tanpa catch, service ikut crash
        thread {
            try { p.inputStream.bufferedReader().forEachLine { if (proc === p) last = it } } catch (_: Exception) {}
            // proses mati sendiri tanpa pesan error
            if (proc === p && (last == "mulai" || last.startsWith("jalan"))) last = "process stopped"
        }
    }
    override fun stop() { val p = proc; proc = null; p?.destroy(); last = "idle" }
    override fun status(): String {
        try { proc?.outputStream?.apply { write(1); flush() } } catch (_: Exception) {}
        return last
    }
    override fun shell(args: Array<String>): String = try {
        val p = ProcessBuilder(*args).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText().trim()
        if (p.waitFor() == 0) out else "ERR:$out"
    } catch (e: Exception) { "ERR:${e.message}" }
    override fun destroy() { stop(); exitProcess(0) }
}
