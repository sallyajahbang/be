package com.sally.javalauncher.core.launch

import com.sally.javalauncher.core.GameDirectory
import com.sally.javalauncher.core.mojang.VersionDetail
import java.io.File

/**
 * Susun urutan classpath: semua library jar yang berhasil diunduh, lalu
 * client jar paling akhir.
 *
 * Belum dihandle (lihat juga catatan di MojangRepository): "rules" OS-
 * spesifik di beberapa library — untuk sekarang semua library yang punya
 * artifact langsung dimasukkan classpath tanpa difilter per-platform.
 */
object ClasspathBuilder {
    fun build(gameDirectory: GameDirectory, detail: VersionDetail): List<File> {
        val libraryJars = detail.libraries
            .mapNotNull { it.relativePath }
            .map { File(gameDirectory.libraries, it) }
            .filter { it.exists() }

        val clientJar = gameDirectory.versionJar(detail.id)
        return libraryJars + clientJar
    }

    /** Classpath string dengan separator ':' (Linux/Android — beda dari ';' di Windows). */
    fun buildClasspathString(gameDirectory: GameDirectory, detail: VersionDetail): String =
        build(gameDirectory, detail).joinToString(":") { it.absolutePath }
}
