package com.sally.feather

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class HistoryEntry(val url: String, val title: String, val time: Long)

// Riwayat disimpan sebagai JSON di filesDir. Entri terbaru di index 0.
object HistoryStore {
    private const val FILE = "history.json"
    private const val MAX = 1000

    private val entries = mutableListOf<HistoryEntry>()
    private var loaded = false

    @Synchronized
    fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        val f = File(ctx.filesDir, FILE)
        if (!f.exists()) return
        runCatching {
            val arr = JSONArray(f.readText())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                entries.add(HistoryEntry(o.getString("url"), o.getString("title"), o.getLong("time")))
            }
        }
    }

    @Synchronized
    fun add(ctx: Context, url: String, title: String) {
        if (url.isBlank() || url == "about:blank") return
        load(ctx)
        val now = System.currentTimeMillis()
        if (entries.firstOrNull()?.url == url) {
            entries[0] = HistoryEntry(url, title, now)
        } else {
            entries.add(0, HistoryEntry(url, title, now))
        }
        while (entries.size > MAX) entries.removeAt(entries.size - 1)
        save(ctx)
    }

    @Synchronized
    fun all(ctx: Context): List<HistoryEntry> {
        load(ctx)
        return entries.toList()
    }

    @Synchronized
    fun clear(ctx: Context) {
        load(ctx)
        entries.clear()
        save(ctx)
    }

    private fun save(ctx: Context) {
        val arr = JSONArray()
        entries.forEach {
            arr.put(JSONObject().put("url", it.url).put("title", it.title).put("time", it.time))
        }
        File(ctx.filesDir, FILE).writeText(arr.toString())
    }
}
