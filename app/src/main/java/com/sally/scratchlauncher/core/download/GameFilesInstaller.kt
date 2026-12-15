package com.sally.scratchlauncher.core.download

import java.io.File

/** Reports coarse-grained progress back to the UI during install. */
sealed class InstallProgress {
    data class Stage(val name: String) : InstallProgress()
    data class FileProgress(val completed: Int, val total: Int, val current: String) : InstallProgress()
    data class Failed(val error: Throwable) : InstallProgress()
    object Done : InstallProgress()
}

/** Where on disk everything ends up — this is what LaunchController needs
 *  to build a classpath and hand off to JvmBridge. */
data class InstalledVersion(
    val versionId: String,
    val clientJar: File,
    val libraryJars: List<File>,
    val assetsDir: File,
    val mainClass: String,
    val javaMajorVersion: Int
)

/**
 * Resolves a [VersionDetail] into the concrete set of files Minecraft needs
 * (client jar, libraries filtered to this OS/arch, assets) and downloads
 * whatever's missing. Everything here is plain Kotlin/network/disk I/O —
 * no native/JVM dependency.
 *
 * Native library (.so-bearing) artifacts are intentionally NOT extracted
 * here yet — LWJGL's natives in particular are desktop builds that won't
 * run on Android as-is (see JvmBridge's doc comment). This installer
 * downloads what Mojang serves faithfully; swapping in Android-compatible
 * natives is a separate step once that native layer exists.
 */
class GameFilesInstaller(
    private val baseDir: File,
    private val detailRepository: VersionDetailRepository,
    private val downloader: FileDownloader = FileDownloader(),
    /** Mojang's rule OS name for "this platform" — Android maps to "linux"
     *  for library-rule purposes since the JSON schema doesn't know "android". */
    private val osName: String = "linux"
) {
    private val librariesDir = File(baseDir, "libraries")
    private val assetsDir = File(baseDir, "assets")
    private val versionsDir = File(baseDir, "versions")

    suspend fun install(
        version: MojangVersion,
        onProgress: (InstallProgress) -> Unit = {}
    ): InstalledVersion {
        onProgress(InstallProgress.Stage("Resolving version metadata"))
        val detail = detailRepository.fetch(version)

        val clientJar = File(versionsDir, "${detail.id}/${detail.id}.jar")
        onProgress(InstallProgress.Stage("Downloading client jar"))
        val clientResult = downloader.download(
            url = detail.downloads.client.url,
            destination = clientJar,
            expectedSha1 = detail.downloads.client.sha1
        )
        if (clientResult is FileDownloader.Result.Failed) {
            onProgress(InstallProgress.Failed(clientResult.error))
            throw clientResult.error
        }

        val applicableLibraries = detail.libraries.filter { it.appliesToCurrentOs(osName) }
        onProgress(InstallProgress.Stage("Downloading libraries (${applicableLibraries.size})"))

        val libraryJars = mutableListOf<File>()
        applicableLibraries.forEachIndexed { index, library ->
            val artifact = library.downloads?.artifact
            if (artifact != null) {
                val dest = File(librariesDir, artifact.path)
                onProgress(
                    InstallProgress.FileProgress(index + 1, applicableLibraries.size, library.name)
                )
                val result = downloader.download(artifact.url, dest, artifact.sha1)
                when (result) {
                    is FileDownloader.Result.Failed -> {
                        onProgress(InstallProgress.Failed(result.error))
                        throw result.error
                    }
                    else -> libraryJars.add(dest)
                }
            }
            // Classifier (native) artifacts under library.downloads.classifiers
            // are deliberately skipped here — see class doc comment.
        }

        onProgress(InstallProgress.Stage("Resolving asset index"))
        val assetIndex = detailRepository.fetchAssetIndex(detail.assetIndex)
        val objectsDir = File(assetsDir, "objects")

        onProgress(InstallProgress.Stage("Downloading assets (${assetIndex.objects.size})"))
        assetIndex.objects.entries.forEachIndexed { index, (name, obj) ->
            val hashPrefix = obj.hash.take(2)
            val dest = File(objectsDir, "$hashPrefix/${obj.hash}")
            val url = "https://resources.download.minecraft.net/$hashPrefix/${obj.hash}"
            onProgress(InstallProgress.FileProgress(index + 1, assetIndex.objects.size, name))
            val result = downloader.download(url, dest, obj.hash)
            if (result is FileDownloader.Result.Failed) {
                onProgress(InstallProgress.Failed(result.error))
                throw result.error
            }
        }

        onProgress(InstallProgress.Done)

        return InstalledVersion(
            versionId = detail.id,
            clientJar = clientJar,
            libraryJars = libraryJars,
            assetsDir = assetsDir,
            mainClass = detail.mainClass,
            javaMajorVersion = detail.javaVersion?.majorVersion ?: 8
        )
    }
}
