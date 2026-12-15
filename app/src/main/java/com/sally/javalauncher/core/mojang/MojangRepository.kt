package com.sally.javalauncher.core.mojang

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

private const val VERSION_MANIFEST_URL = "https://launchermeta.mojang.com/mc/game/version_manifest_v2.json"

/**
 * Ambil & parse data dari Mojang: daftar versi dan detail tiap versi.
 * Belum menangani:
 *  - "rules" di libraries (OS-specific, misal library khusus Windows/macOS)
 *  - argumen JVM/game spesifik versi baru (field "arguments"), masih dianggap
 *    semua versi pakai pola classpath+mainClass standar
 * Dua hal itu perlu ditambah sebelum launcher ini bisa benar-benar menjalankan
 * game untuk semua versi.
 */
class MojangRepository(private val client: OkHttpClient = OkHttpClient()) {

    suspend fun fetchManifest(): VersionManifest = withContext(Dispatchers.IO) {
        val json = JSONObject(getBody(VERSION_MANIFEST_URL))
        val latest = json.getJSONObject("latest")
        val versionsJson = json.getJSONArray("versions")

        val versions = buildList {
            for (i in 0 until versionsJson.length()) {
                val v = versionsJson.getJSONObject(i)
                add(
                    VersionManifestEntry(
                        id = v.getString("id"),
                        type = v.getString("type"),
                        url = v.getString("url"),
                        releaseTime = v.getString("releaseTime")
                    )
                )
            }
        }

        VersionManifest(
            latestRelease = latest.getString("release"),
            latestSnapshot = latest.getString("snapshot"),
            versions = versions
        )
    }

    suspend fun fetchVersionDetail(entry: VersionManifestEntry): VersionDetail = withContext(Dispatchers.IO) {
        val json = JSONObject(getBody(entry.url))

        val clientJson = json.getJSONObject("downloads").getJSONObject("client")
        val client = DownloadInfo(
            url = clientJson.getString("url"),
            sha1 = clientJson.getString("sha1"),
            size = clientJson.getLong("size")
        )

        val assetIndexJson = json.getJSONObject("assetIndex")
        val assetIndex = AssetIndexInfo(
            id = assetIndexJson.getString("id"),
            url = assetIndexJson.getString("url"),
            sha1 = assetIndexJson.getString("sha1"),
            totalSize = assetIndexJson.getLong("totalSize")
        )

        val librariesJson = json.getJSONArray("libraries")
        val libraries = buildList {
            for (i in 0 until librariesJson.length()) {
                val lib = librariesJson.getJSONObject(i)
                val downloads = lib.optJSONObject("downloads")
                val artifactJson = downloads?.optJSONObject("artifact")

                add(
                    LibraryInfo(
                        name = lib.getString("name"),
                        artifact = artifactJson?.let {
                            DownloadInfo(
                                url = it.getString("url"),
                                sha1 = it.getString("sha1"),
                                size = it.getLong("size")
                            )
                        },
                        relativePath = artifactJson?.optString("path")
                    )
                )
            }
        }

        VersionDetail(
            id = json.getString("id"),
            mainClass = json.getString("mainClass"),
            client = client,
            assetIndex = assetIndex,
            libraries = libraries
        )
    }

    private fun getBody(url: String): String {
        val request = Request.Builder().url(url).build()
        client.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "HTTP ${response.code} buat $url" }
            return response.body?.string() ?: error("Body kosong buat $url")
        }
    }
}
