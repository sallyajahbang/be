package com.sally.javalauncher.core.launch

import com.sally.javalauncher.core.GameDirectory
import com.sally.javalauncher.core.mojang.VersionDetail

data class LaunchOptions(
    val username: String,
    val uuid: String,                // offline: di-generate dari username; online: UUID akun Microsoft
    val accessToken: String = "0",   // "0" placeholder buat mode offline
    val userType: String = "legacy", // "msa" kalau sudah login Microsoft
    val ramMb: Int = 1024
)

/**
 * Susun argumen JVM + argumen game ala launcher resmi (skema classic:
 * daftar argumen tetap, bukan template ${...}).
 *
 * TODO besar: versi modern (kira-kira 1.13+) sebenarnya pakai field
 * "arguments.game" / "arguments.jvm" di version json — array berisi
 * placeholder (${auth_player_name}, ${natives_directory}, dst.) dan kondisi
 * per-OS/per-fitur (demo mode, resolusi custom, dll). Yang ditulis di sini
 * baru pola argumen tetap yang umum dipakai — perlu ditambah parser
 * "arguments.*" biar semua versi modern jalan dengan benar.
 */
object LaunchArguments {

    fun jvmArgs(options: LaunchOptions, gameDirectory: GameDirectory, detail: VersionDetail): List<String> = buildList {
        add("-Xmx${options.ramMb}M")
        add("-Djava.library.path=${gameDirectory.nativesDir(detail.id).absolutePath}")
        add("-cp")
        add(ClasspathBuilder.buildClasspathString(gameDirectory, detail))
    }

    fun gameArgs(options: LaunchOptions, gameDirectory: GameDirectory, detail: VersionDetail): List<String> = listOf(
        "--username", options.username,
        "--version", detail.id,
        "--gameDir", gameDirectory.root.absolutePath,
        "--assetsDir", gameDirectory.assetsRoot.absolutePath,
        "--assetIndex", detail.assetIndex.id,
        "--uuid", options.uuid,
        "--accessToken", options.accessToken,
        "--userType", options.userType,
        "--versionType", "release"
    )
}
