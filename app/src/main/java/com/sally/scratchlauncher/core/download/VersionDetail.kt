package com.sally.scratchlauncher.core.download

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Mirrors the structure of a Mojang per-version JSON
 * (e.g. https://piston-meta.mojang.com/v1/packages/.../1.21.json).
 * Only the fields the downloader/launch pipeline actually needs are kept;
 * unknown keys are ignored at parse time.
 */
@Serializable
data class VersionDetail(
    val id: String,
    val type: String,
    @SerialName("mainClass") val mainClass: String,
    @SerialName("minimumLauncherVersion") val minimumLauncherVersion: Int = 0,
    val assets: String,
    @SerialName("assetIndex") val assetIndex: AssetIndexRef,
    val downloads: VersionDownloads,
    val libraries: List<Library> = emptyList(),
    val arguments: Arguments? = null,
    // Legacy versions (<1.13) use a flat "minecraftArguments" string instead
    // of the structured "arguments" object.
    @SerialName("minecraftArguments") val legacyMinecraftArguments: String? = null,
    @SerialName("javaVersion") val javaVersion: JavaVersionRef? = null
)

@Serializable
data class JavaVersionRef(
    val component: String = "jre-legacy",
    val majorVersion: Int = 8
)

@Serializable
data class AssetIndexRef(
    val id: String,
    val sha1: String,
    val size: Long,
    val url: String,
    val totalSize: Long = 0
)

@Serializable
data class VersionDownloads(
    val client: DownloadArtifact,
    val server: DownloadArtifact? = null
)

@Serializable
data class DownloadArtifact(
    val sha1: String,
    val size: Long,
    val url: String
)

@Serializable
data class Library(
    val name: String,
    val downloads: LibraryDownloads? = null,
    val rules: List<Rule> = emptyList(),
    val natives: Map<String, String>? = null
) {
    /** True if this library's rules allow it on this OS (default allow if no rules). */
    fun appliesToCurrentOs(osName: String = "linux"): Boolean {
        if (rules.isEmpty()) return true
        var allowed = false
        for (rule in rules) {
            val osMatches = rule.os == null || rule.os.name == null || rule.os.name == osName
            if (osMatches) {
                allowed = rule.action == "allow"
            }
        }
        return allowed
    }
}

@Serializable
data class LibraryDownloads(
    val artifact: LibraryArtifact? = null,
    val classifiers: Map<String, LibraryArtifact>? = null
)

@Serializable
data class LibraryArtifact(
    val path: String,
    val sha1: String,
    val size: Long,
    val url: String
)

@Serializable
data class Rule(
    val action: String,
    val os: RuleOs? = null
)

@Serializable
data class RuleOs(
    val name: String? = null
)

@Serializable
data class Arguments(
    val game: List<String> = emptyList(),
    val jvm: List<String> = emptyList()
    // Note: Mojang's schema allows conditional objects (not just plain
    // strings) in these arrays for rule-gated args (e.g. --demo, macOS-only
    // JVM flags). Parsing those conditionals isn't needed for arm64 Android
    // and is left out for now; LaunchController should fall back to a
    // minimal hardcoded arg set rather than relying on this list alone.
)

@Serializable
data class AssetIndex(
    val objects: Map<String, AssetObject>
)

@Serializable
data class AssetObject(
    val hash: String,
    val size: Long
)
