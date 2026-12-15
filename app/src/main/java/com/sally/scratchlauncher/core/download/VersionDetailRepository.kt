package com.sally.scratchlauncher.core.download

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File

/**
 * Fetches the per-version JSON (libraries, downloads, asset index ref,
 * main class, args) that MojangVersion.url points to, and caches it on
 * disk so re-launching a version doesn't re-fetch it every time.
 */
class VersionDetailRepository(
    private val cacheDir: File,
    private val client: OkHttpClient = OkHttpClient()
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun fetch(version: MojangVersion): VersionDetail = withContext(Dispatchers.IO) {
        val cacheFile = File(cacheDir, "versions/${version.id}/${version.id}.json")

        val body = if (cacheFile.exists()) {
            cacheFile.readText()
        } else {
            val request = Request.Builder().url(version.url).build()
            val text = client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException(
                        "Failed to fetch version detail for ${version.id}: HTTP ${response.code}"
                    )
                }
                response.body?.string()
                    ?: throw IllegalStateException("Empty version detail response")
            }
            cacheFile.parentFile?.mkdirs()
            cacheFile.writeText(text)
            text
        }

        json.decodeFromString(VersionDetail.serializer(), body)
    }

    suspend fun fetchAssetIndex(ref: AssetIndexRef): AssetIndex = withContext(Dispatchers.IO) {
        val cacheFile = File(cacheDir, "assets/indexes/${ref.id}.json")

        val body = if (cacheFile.exists()) {
            cacheFile.readText()
        } else {
            val request = Request.Builder().url(ref.url).build()
            val text = client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException(
                        "Failed to fetch asset index ${ref.id}: HTTP ${response.code}"
                    )
                }
                response.body?.string()
                    ?: throw IllegalStateException("Empty asset index response")
            }
            cacheFile.parentFile?.mkdirs()
            cacheFile.writeText(text)
            text
        }

        json.decodeFromString(AssetIndex.serializer(), body)
    }
}
