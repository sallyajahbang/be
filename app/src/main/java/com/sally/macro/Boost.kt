package com.sally.macro

import android.content.SharedPreferences
import org.json.JSONObject

// Mode Game: simpan nilai lama, terapkan, lalu kembalikan saat dimatikan
object Boost {
    val options = listOf("anim" to "Matikan animasi sistem", "hz" to "Kunci refresh rate tertinggi",
        "dnd" to "Jangan ganggu (hanya prioritas)", "bright" to "Kunci kecerahan",
        "power" to "Matikan hemat baterai")

    private fun changes(key: String, hz: Int): List<Triple<String, String, String>> = when (key) {
        "anim" -> listOf("window_animation_scale", "transition_animation_scale", "animator_duration_scale")
            .map { Triple("global", it, "0") }
        "hz" -> listOf("peak_refresh_rate", "min_refresh_rate").map { Triple("system", it, "$hz") }
        "bright" -> listOf(Triple("system", "screen_brightness_mode", "0"))
        "power" -> listOf(Triple("global", "low_power", "0"))
        else -> emptyList()
    }

    fun isOn(p: SharedPreferences) = p.contains("restore")

    /** Mengembalikan jumlah perintah yang gagal. */
    fun enable(m: IMacro, p: SharedPreferences, hz: Int): Int {
        val old = JSONObject()
        var failed = 0
        fun run(vararg a: String) = m.shell(arrayOf(*a)).also { if (it.startsWith("ERR:")) failed++ }
        for ((key, _) in options) {
            if (!p.getBoolean(key, true)) continue
            for ((ns, name, value) in changes(key, hz)) {
                old.put("$ns $name", run("settings", "get", ns, name))
                p.edit().putString("restore", old.toString()).commit()
                run("settings", "put", ns, name, value)
            }
            if (key == "dnd") {
                old.put("dnd", run("settings", "get", "global", "zen_mode"))
                run("cmd", "notification", "set_dnd", "priority")
            }
        }
        p.edit().putString("restore", old.toString()).commit()
        return failed
    }

    fun disable(m: IMacro, p: SharedPreferences): Int {
        val old = JSONObject(p.getString("restore", "{}")!!)
        var failed = 0
        for (k in old.keys()) {
            val v = old.getString(k)
            if (v.startsWith("ERR:")) continue
            val cmd = if (k == "dnd") {
                val mode = mapOf("1" to "priority", "2" to "none", "3" to "alarms")[v] ?: "off"
                arrayOf("cmd", "notification", "set_dnd", mode)
            } else {
                val (ns, name) = k.split(" ")
                if (v == "null") arrayOf("settings", "delete", ns, name)
                else arrayOf("settings", "put", ns, name, v)
            }
            if (m.shell(cmd).startsWith("ERR:")) failed++
        }
        if (failed == 0) p.edit().remove("restore").commit()
        return failed
    }
}
