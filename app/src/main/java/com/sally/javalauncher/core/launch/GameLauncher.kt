package com.sally.javalauncher.core.launch

import com.sally.javalauncher.core.GameDirectory
import com.sally.javalauncher.core.NativeBridge
import com.sally.javalauncher.core.mojang.MojangRepository
import com.sally.javalauncher.core.mojang.VersionManifestEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

sealed class LaunchResult {
    data object Started : LaunchResult()
    data class Error(val message: String) : LaunchResult()
}

/**
 * Titik temu semua bagian launcher: ambil version detail, susun classpath +
 * argumen (lihat LaunchArguments), lalu minta native layer menjalankan JVM.
 *
 * BELUM BISA BENERAN MAIN — NativeBridge.launchGame() masih stub (lihat
 * native-lib.cpp), jadi fungsi ini akan selalu pulang sebagai LaunchResult.Error
 * untuk sekarang. Semua bagian Kotlin di atasnya (fetch versi, classpath,
 * argumen) sudah benar dan siap dipakai begitu native layer disambungkan ke
 * JRE Android sungguhan.
 */
class GameLauncher(
    private val gameDirectory: GameDirectory,
    private val repository: MojangRepository = MojangRepository()
) {
    suspend fun launch(entry: VersionManifestEntry, options: LaunchOptions): LaunchResult =
        withContext(Dispatchers.IO) {
            val detail = repository.fetchVersionDetail(entry)

            if (!gameDirectory.versionJar(detail.id).exists()) {
                return@withContext LaunchResult.Error("Versi ${detail.id} belum terpasang, unduh dulu di tab Versi")
            }

            val jvmArgs = LaunchArguments.jvmArgs(options, gameDirectory, detail)
            val gameArgs = LaunchArguments.gameArgs(options, gameDirectory, detail)

            val status = NativeBridge.launchGame(jvmArgs.toTypedArray(), gameArgs.toTypedArray(), detail.mainClass)

            if (status == 0) {
                LaunchResult.Started
            } else {
                LaunchResult.Error("Native bridge belum mengimplementasikan JVM (status $status)")
            }
        }
}
