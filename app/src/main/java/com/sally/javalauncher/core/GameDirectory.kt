package com.sally.javalauncher.core

import android.content.Context
import java.io.File

/**
 * Lokasi semua data game (versi, library, asset) disimpan di storage privat
 * app (context.filesDir), jadi tidak perlu izin penyimpanan sama sekali —
 * aman buat scoped storage Android 10+.
 */
class GameDirectory(context: Context) {
    val root: File = File(context.filesDir, ".minecraft").apply { mkdirs() }
    val versions: File = File(root, "versions").apply { mkdirs() }
    val libraries: File = File(root, "libraries").apply { mkdirs() }
    val assetsRoot: File = File(root, "assets").apply { mkdirs() }
    val assetIndexes: File = File(assetsRoot, "indexes").apply { mkdirs() }
    val assetObjects: File = File(assetsRoot, "objects").apply { mkdirs() }

    fun versionDir(versionId: String): File = File(versions, versionId).apply { mkdirs() }
    fun versionJson(versionId: String): File = File(versionDir(versionId), "$versionId.json")
    fun versionJar(versionId: String): File = File(versionDir(versionId), "$versionId.jar")
    fun nativesDir(versionId: String): File = File(versionDir(versionId), "natives").apply { mkdirs() }

    /** Daftar id versi yang sudah terpasang (ada .jar-nya) di penyimpanan lokal. */
    fun installedVersionIds(): List<String> =
        versions.listFiles { f -> f.isDirectory }
            ?.map { it.name }
            ?.filter { versionJar(it).exists() }
            ?: emptyList()
}
