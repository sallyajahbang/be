package com.sally.scratchlauncher.core.download

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest

/**
 * Downloads a single file to [destination], skipping the network call
 * entirely if a file already exists there with a matching SHA1 — this is
 * what makes re-launching (or resuming an interrupted install) cheap.
 */
class FileDownloader(
    private val client: OkHttpClient = OkHttpClient()
) {
    sealed class Result {
        data class Skipped(val file: File) : Result()
        data class Downloaded(val file: File) : Result()
        data class Failed(val file: File, val error: Throwable) : Result()
    }

    suspend fun download(
        url: String,
        destination: File,
        expectedSha1: String? = null
    ): Result = withContext(Dispatchers.IO) {
        try {
            if (destination.exists() && expectedSha1 != null && sha1Of(destination) == expectedSha1) {
                return@withContext Result.Skipped(destination)
            }

            destination.parentFile?.mkdirs()
            val tmp = File(destination.parentFile, "${destination.name}.part")

            val request = Request.Builder().url(url).build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("HTTP ${response.code} fetching $url")
                }
                val body = response.body ?: throw IllegalStateException("Empty body for $url")
                tmp.outputStream().use { out -> body.byteStream().copyTo(out) }
            }

            if (expectedSha1 != null) {
                val actual = sha1Of(tmp)
                if (actual != expectedSha1) {
                    tmp.delete()
                    throw IllegalStateException(
                        "SHA1 mismatch for $url: expected $expectedSha1, got $actual"
                    )
                }
            }

            tmp.renameTo(destination)
            Result.Downloaded(destination)
        } catch (e: Exception) {
            Result.Failed(destination, e)
        }
    }

    private fun sha1Of(file: File): String {
        val digest = MessageDigest.getInstance("SHA-1")
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            var read: Int
            while (input.read(buffer).also { read = it } != -1) {
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
