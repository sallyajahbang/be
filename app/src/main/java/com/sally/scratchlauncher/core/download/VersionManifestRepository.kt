package com.sally.scratchlauncher.core.download

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request

private const val VERSION_MANIFEST_URL =
    "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"

@Serializable
data class MojangVersion(
    val id: String,
    val type: String,
    val url: String,
    val releaseTime: String
)

@Serializable
private data class VersionManifestResponse(
    val latest: Map<String, String>,
    val versions: List<MojangVersion>
)

/**
 * Talks to Mojang's public version manifest. This part works standalone —
 * no launcher fork needed. What happens *after* a version is picked
 * (resolving its libraries, downloading the client jar, assets, and
 * ultimately running it) is the much larger piece — see JvmBridge and
 * core/README.md.
 */
class VersionManifestRepository(
    private val client: OkHttpClient = OkHttpClient()
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun fetchAllVersions(): List<MojangVersion> = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(VERSION_MANIFEST_URL).build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IllegalStateException("Manifest fetch failed: HTTP ${response.code}")
            }
            val body = response.body?.string()
                ?: throw IllegalStateException("Empty manifest response")
            json.decodeFromString<VersionManifestResponse>(body).versions
        }
    }

    suspend fun fetchReleaseVersions(): List<MojangVersion> =
        fetchAllVersions().filter { it.type == "release" }
}
