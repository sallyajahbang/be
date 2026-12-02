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

    /** Loads images, GIFs, videos and RAW files from MediaStore, newest first. */
    fun load(context: Context): List<MediaItem> {
        val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        val idCol = MediaStore.Files.FileColumns._ID
        val nameCol = MediaStore.Files.FileColumns.DISPLAY_NAME
        val mimeCol = MediaStore.Files.FileColumns.MIME_TYPE
        val typeCol = MediaStore.Files.FileColumns.MEDIA_TYPE
        val dateCol = MediaStore.Files.FileColumns.DATE_ADDED

        val projection = arrayOf(idCol, nameCol, mimeCol, dateCol)

        // Image + video media types, plus RAW extensions that MediaStore may not classify as images.
        val rawClause = RAW_EXTENSIONS.joinToString(" OR ") { "LOWER($nameCol) LIKE ?" }
        val selection = "($typeCol = ? OR $typeCol = ? OR $rawClause)"
        val args = (
            listOf(
                MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
                MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString(),
            ) + RAW_EXTENSIONS.map { "%.$it" }
            ).toTypedArray()
        val sortOrder = "$dateCol DESC"

        val result = mutableListOf<MediaItem>()
        context.contentResolver.query(collection, projection, selection, args, sortOrder)?.use { cursor ->
            val idIdx = cursor.getColumnIndexOrThrow(idCol)
            val nameIdx = cursor.getColumnIndexOrThrow(nameCol)
            val mimeIdx = cursor.getColumnIndexOrThrow(mimeCol)

            while (cursor.moveToNext()) {
                val id = cursor.getLong(idIdx)
                val name = cursor.getString(nameIdx) ?: continue
                val mime = cursor.getString(mimeIdx)
                val kind = classify(name, mime) ?: continue
                result += MediaItem(
                    id = id,
                    uri = ContentUris.withAppendedId(collection, id),
                    name = name,
                    mime = mime,
                    kind = kind,
                )
            }
        }
        return result
    }

    private fun classify(name: String, mime: String?): MediaKind? {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when {
            ext in RAW_EXTENSIONS -> MediaKind.RAW
            mime?.startsWith("video/") == true -> MediaKind.VIDEO
            mime == "image/gif" || ext == "gif" -> MediaKind.GIF
            mime?.startsWith("image/") == true -> MediaKind.IMAGE
            else -> null
        }
    }
}
