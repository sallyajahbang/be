package com.sally.waclient

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object WaApi {
    private const val BASE = "http://127.0.0.1:3000"

    data class Status(val status: String, val registered: Boolean)

    fun getStatus(): Status? = runCatching {
        val json = JSONObject(get("/status"))
        Status(json.getString("status"), json.getBoolean("registered"))
    }.getOrNull()

    fun getQrBitmap(): Bitmap? = runCatching {
        val bytes = getBytes("/qr") ?: return null
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }.getOrNull()

    fun getPairingCode(): String? = runCatching {
        JSONObject(get("/pair")).getString("code")
    }.getOrNull()

    fun requestPairingCode(phone: String): String? = runCatching {
        val conn = URL("$BASE/pair/request").openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.setRequestProperty("Content-Type", "application/json")
        conn.doOutput = true
        conn.connectTimeout = 5000
        conn.readTimeout = 20000
        try {
            conn.outputStream.use { it.write(JSONObject().put("phone", phone).toString().toByteArray()) }
            if (conn.responseCode != 200) null
            else JSONObject(conn.inputStream.readBytes().toString(Charsets.UTF_8)).getString("code")
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    private fun get(path: String): String =
        getBytes(path)?.toString(Charsets.UTF_8) ?: throw IllegalStateException("HTTP error")

    private fun getBytes(path: String): ByteArray? {
        val conn = URL(BASE + path).openConnection() as HttpURLConnection
        conn.connectTimeout = 2000
        conn.readTimeout = 2000
        return try {
            if (conn.responseCode != 200) null else conn.inputStream.readBytes()
        } finally {
            conn.disconnect()
        }
    }
}
