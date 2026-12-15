package com.sally.javalauncher.core.mojang

/** Satu entri di version_manifest_v2.json (daftar semua versi yang ada). */
data class VersionManifestEntry(
    val id: String,
    val type: String, // "release" | "snapshot" | "old_beta" | "old_alpha"
    val url: String,
    val releaseTime: String
)

data class VersionManifest(
    val latestRelease: String,
    val latestSnapshot: String,
    val versions: List<VersionManifestEntry>
)

data class DownloadInfo(
    val url: String,
    val sha1: String,
    val size: Long
)

data class AssetIndexInfo(
    val id: String,
    val url: String,
    val sha1: String,
    val totalSize: Long
)

/** Satu library (jar dependency) yang perlu ada di classpath. */
data class LibraryInfo(
    val name: String,
    val artifact: DownloadInfo?, // null kalau library ini cuma punya classifier native, belum kita handle
    val relativePath: String?    // path tujuan di bawah folder libraries/, dari downloads.artifact.path
)

/** Hasil parse file <version>.json (version detail). */
data class VersionDetail(
    val id: String,
    val mainClass: String,
    val client: DownloadInfo,
    val assetIndex: AssetIndexInfo,
    val libraries: List<LibraryInfo>
)
