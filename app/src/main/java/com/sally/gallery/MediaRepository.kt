package com.sally.gallery

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore

enum class MediaKind { IMAGE, GIF, VIDEO, RAW }

data class MediaItem(
    val id: Long,
    val uri: Uri,
    val name: String,
    val mime: String?,
    val kind: MediaKind,
    /** Waktu diambil (ms). Kalau tidak ada: waktu modifikasi, lalu waktu ditambahkan. */
    val dateMillis: Long,
    /** Path lengkap folder tempat file berada. */
    val folderPath: String,
)

fun MediaKind.label(): String? = when (this) {
    MediaKind.IMAGE -> null
    MediaKind.GIF -> "GIF"
    MediaKind.VIDEO -> "VIDEO"
    MediaKind.RAW -> "RAW"
}

object MediaRepository {

    private val RAW_EXTENSIONS = setOf(
        "dng", "cr2", "cr3", "nef", "arw", "orf", "rw2", "raf", "pef", "srw",
    )

    /** Dikenali lewat ekstensi kalau MIME-nya kosong / tidak dikenali MediaStore. */
    private val IMAGE_EXTENSIONS = setOf(
        "jpg", "jpeg", "jpe", "jfif", "png", "webp", "gif", "bmp", "wbmp",
        "heic", "heif", "avif", "tif", "tiff", "ico",
    )
    private val VIDEO_EXTENSIONS = setOf(
        "mp4", "m4v", "mkv", "webm", "3gp", "3gpp", "3g2", "mov", "avi", "wmv",
        "flv", "mts", "m2ts", "mpg", "mpeg", "ogv",
    )
    private val ALL_EXTENSIONS = RAW_EXTENSIONS + IMAGE_EXTENSIONS + VIDEO_EXTENSIONS

    /** Memuat gambar, GIF, video, dan RAW dari MediaStore, diurutkan dari tanggal diambil terbaru. */
    fun load(context: Context): List<MediaItem> {
        val list = try {
            query(context, withTaken = true)
        } catch (e: Exception) {
            // Beberapa perangkat lama tidak punya kolom datetaken di tabel Files.
            query(context, withTaken = false)
        }
        return list.sortedWith(
            compareByDescending<MediaItem> { it.dateMillis }.thenByDescending { it.id },
        )
    }

    private fun query(context: Context, withTaken: Boolean): List<MediaItem> {
        val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        val idCol = MediaStore.Files.FileColumns._ID
        val nameCol = MediaStore.Files.FileColumns.DISPLAY_NAME
        val mimeCol = MediaStore.Files.FileColumns.MIME_TYPE
        val typeCol = MediaStore.Files.FileColumns.MEDIA_TYPE
        val addedCol = MediaStore.Files.FileColumns.DATE_ADDED
        val modifiedCol = MediaStore.Files.FileColumns.DATE_MODIFIED
        val takenCol = MediaStore.Images.ImageColumns.DATE_TAKEN
        // Deprecated untuk membuka file, tapi masih cara paling seragam (API 26+) untuk tahu foldernya.
        @Suppress("DEPRECATION")
        val dataCol = MediaStore.Files.FileColumns.DATA

        val projection = buildList {
            add(idCol)
            add(nameCol)
            add(mimeCol)
            add(addedCol)
            add(modifiedCol)
            add(dataCol)
            if (withTaken) add(takenCol)
        }.toTypedArray()

        // Image + video, ditambah ekstensi yang tidak selalu dikenali MediaStore (RAW, dll).
        val rawClause = ALL_EXTENSIONS.joinToString(" OR ") { "LOWER($nameCol) LIKE ?" }
        val selection = "($typeCol = ? OR $typeCol = ? OR $rawClause)"
        val args = (
            listOf(
                MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
                MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString(),
            ) + ALL_EXTENSIONS.map { "%.$it" }
            ).toTypedArray()

        val result = mutableListOf<MediaItem>()
        val cursorOrNull = context.contentResolver.query(collection, projection, selection, args, "$addedCol DESC")
            ?: error("MediaStore tidak merespons")
        cursorOrNull.use { cursor ->
            val idIdx = cursor.getColumnIndexOrThrow(idCol)
            val nameIdx = cursor.getColumnIndexOrThrow(nameCol)
            val mimeIdx = cursor.getColumnIndexOrThrow(mimeCol)
            val addedIdx = cursor.getColumnIndexOrThrow(addedCol)
            val modifiedIdx = cursor.getColumnIndexOrThrow(modifiedCol)
            val dataIdx = cursor.getColumnIndexOrThrow(dataCol)
            val takenIdx = if (withTaken) cursor.getColumnIndexOrThrow(takenCol) else -1

            while (cursor.moveToNext()) {
                val id = cursor.getLong(idIdx)
                val name = cursor.getString(nameIdx) ?: continue
                val mime = cursor.getString(mimeIdx)
                val kind = classify(name, mime) ?: continue

                val taken = if (takenIdx >= 0) cursor.getLong(takenIdx) else 0L
                val modified = cursor.getLong(modifiedIdx)
                val added = cursor.getLong(addedIdx)
                val date = when {
                    taken > 0L -> taken
                    modified > 0L -> modified * 1000L
                    else -> added * 1000L
                }

                result += MediaItem(
                    id = id,
                    uri = ContentUris.withAppendedId(collection, id),
                    name = name,
                    mime = mime,
                    kind = kind,
                    dateMillis = date,
                    folderPath = cursor.getString(dataIdx)?.substringBeforeLast('/', "").orEmpty(),
                )
            }
        }
        return result
    }

    private fun classify(name: String, mime: String?): MediaKind? {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when {
            ext in RAW_EXTENSIONS -> MediaKind.RAW
            mime?.startsWith("video/") == true || ext in VIDEO_EXTENSIONS -> MediaKind.VIDEO
            mime == "image/gif" || ext == "gif" -> MediaKind.GIF
            mime?.startsWith("image/") == true || ext in IMAGE_EXTENSIONS -> MediaKind.IMAGE
            else -> null
        }
    }
}
