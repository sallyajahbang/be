package com.sally.javalauncher.core.mojang

import com.sally.javalauncher.core.GameDirectory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

sealed class InstallStep {
    data class Downloading(val label: String, val doneCount: Int, val totalCount: Int) : InstallStep()
    data object Done : InstallStep()
}

/**
 * Pasang satu versi: tulis version json, lalu download client jar, semua
 * library, asset index, dan seluruh asset object-nya.
 *
 * Catatan: asset vanilla bisa ribuan file kecil (total bisa ratusan MB), jadi
 * proses ini sengaja sequential dan bisa makan waktu lumayan lama di koneksi
 * lambat. Tahap selanjutnya yang masuk akal: download paralel (mis. 4-8
 * concurrent) dan notifikasi foreground service supaya nggak kebunuh sistem
 * kalau app di-background.
 */
class VersionInstaller(
    private val gameDirectory: GameDirectory,
    private val repository: MojangRepository,
    private val client: OkHttpClient = OkHttpClient()
) {
    suspend fun install(
        entry: VersionManifestEntry,
        onStep: (InstallStep) -> Unit = {}
    ) = withContext(Dispatchers.IO) {
        val detail = repository.fetchVersionDetail(entry)

        // 1. Simpan version json apa adanya (dibutuhkan lagi nanti saat launch)
        gameDirectory.versionJson(detail.id).writeText(fetchRawJson(entry.url))

        // 2. Client jar
        onStep(InstallStep.Downloading("Client jar", 0, 1))
        downloadVerified(detail.client.url, gameDirectory.versionJar(detail.id), detail.client.sha1)

        // 3. Libraries
        val librariesWithArtifact = detail.libraries.filter { it.artifact != null && it.relativePath != null }
        librariesWithArtifact.forEachIndexed { index, lib ->
            onStep(InstallStep.Downloading("Library: ${lib.name}", index, librariesWithArtifact.size))
            val dest = File(gameDirectory.libraries, lib.relativePath!!)
            dest.parentFile?.mkdirs()
            downloadVerified(lib.artifact!!.url, dest, lib.artifact.sha1)
        }

        // 4. Asset index
        onStep(InstallStep.Downloading("Asset index", 0, 1))
        val assetIndexFile = File(gameDirectory.assetIndexes, "${detail.assetIndex.id}.json")
        downloadVerified(detail.assetIndex.url, assetIndexFile, detail.assetIndex.sha1)

        // 5. Semua asset object yang terdaftar di asset index
        val objectsJson = JSONObject(assetIndexFile.readText()).getJSONObject("objects")
        val objectNames = objectsJson.keys().asSequence().toList()
        objectNames.forEachIndexed { index, name ->
            if (index % 25 == 0 || index == objectNames.lastIndex) {
                onStep(InstallStep.Downloading("Assets", index, objectNames.size))
            }
            val hash = objectsJson.getJSONObject(name).getString("hash")
            val subDir = hash.substring(0, 2)
            val dest = File(gameDirectory.assetObjects, "$subDir/$hash")
            if (!dest.exists()) {
                dest.parentFile?.mkdirs()
                downloadVerified("https://resources.download.minecraft.net/$subDir/$hash", dest, hash)
            }
        }

        onStep(InstallStep.Done)
    }

    private fun downloadVerified(url: String, dest: File, expectedSha1: String) {
        if (dest.exists() && sha1Of(dest) == expectedSha1) return // sudah ada & valid, skip

        // Download ke file sementara ".part" dulu. "dest" cuma pernah diisi
        // file yang sudah lengkap & lolos verifikasi SHA-1 — jadi kalau proses
        // ini ke-cancel/mati di tengah jalan (mis. coroutine dibatalkan),
        // tidak ada file setengah-download yang keanggap valid di percobaan
        // berikutnya.
        val partFile = File(dest.parentFile, "${dest.name}.part")
        try {
            val request = Request.Builder().url(url).build()
            client.newCall(request).execute().use { response ->
                check(response.isSuccessful) { "HTTP ${response.code} buat $url" }
                partFile.parentFile?.mkdirs()
                partFile.outputStream().use { out -> response.body!!.byteStream().copyTo(out) }
            }

            val actualSha1 = sha1Of(partFile)
            check(actualSha1 == expectedSha1) {
                "SHA-1 tidak cocok buat $url (dapat $actualSha1, harusnya $expectedSha1)"
            }

            if (dest.exists()) dest.delete()
            if (!partFile.renameTo(dest)) {
                partFile.copyTo(dest, overwrite = true)
            }
        } finally {
            partFile.delete() // bersihkan sisa .part kalau gagal di tengah jalan
        }
    }

    private fun sha1Of(file: File): String {
        val digest = MessageDigest.getInstance("SHA-1")
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun fetchRawJson(url: String): String {
        val request = Request.Builder().url(url).build()
        client.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "HTTP ${response.code} buat $url" }
            return response.body!!.string()
        }
    }
}
