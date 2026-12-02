package com.sally.gallery

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore

enum class MediaKind { IMAGE, GIF, VIDEO, RAW }

data class MediaItem(
    val uri: Uri,
    val name: String,
    val mimeType: String,
    val dateAdded: Long,
    val kind: MediaKind,
)

object MediaRepository {

    val RAW_EXTENSIONS: List<String> = listOf(
        "dng", "cr2", "cr3", "crw", "nef", "nrw", "arw", "srf", "sr2",
        "orf", "raf", "rw2", "pef", "srw", "raw", "3fr", "erf", "kdc", "mrw", "x3f",
    )

    fun load(context: Context): List<MediaItem> {
        val out = ArrayList<MediaItem>()

        // Gambar & GIF (RAW dilewati di sini, diambil dari tabel Files)
        scan(
            context = context,
            collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            selection = null,
            selectionArgs = null,
            out = out,
        ) { name, mime ->
            when {
                isRaw(name) -> null
                mime == "image/gif" || name.endsWith(".gif", ignoreCase = true) -> MediaKind.GIF
                mime.startsWith("image/") -> MediaKind.IMAGE
                else -> null
            }
        }

        // Video
        scan(
            context = context,
            collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            selection = null,
            selectionArgs = null,
            out = out,
        ) { _, mime -> if (mime.startsWith("video/")) MediaKind.VIDEO else null }

        // RAW: tabel Files difilter berdasarkan ekstensi
        val rawSelection = RAW_EXTENSIONS.joinToString(" OR ") {
            "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?"
        }
        val rawArgs = RAW_EXTENSIONS.map { "%.$it" }.toTypedArray()
        scan(
            context = context,
            collection = MediaStore.Files.getContentUri("external"),
            selection = rawSelection,
            selectionArgs = rawArgs,
            out = out,
        ) { name, _ -> if (isRaw(name)) MediaKind.RAW else null }

        return out.sortedByDescending { it.dateAdded }
    }

    private fun isRaw(name: String): Boolean =
        name.substringAfterLast('.', "").lowercase() in RAW_EXTENSIONS

    private fun scan(
        context: Context,
        collection: Uri,
        selection: String?,
        selectionArgs: Array<String>?,
        out: MutableList<MediaItem>,
        classify: (name: String, mime: String) -> MediaKind?,
    ) {
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.DATE_ADDED,
        )

        context.contentResolver.query(
            collection,
            projection,
            selection,
            selectionArgs,
            "${MediaStore.MediaColumns.DATE_ADDED} DESC",
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val nameCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
            val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
            val dateCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)

            while (cursor.moveToNext()) {
                val name = cursor.getString(nameCol) ?: continue
                val mime = cursor.getString(mimeCol) ?: ""
                val kind = classify(name, mime) ?: continue
                out += MediaItem(
                    uri = ContentUris.withAppendedId(collection, cursor.getLong(idCol)),
                    name = name,
                    mimeType = mime,
                    dateAdded = cursor.getLong(dateCol),
                    kind = kind,
                )
            }
        }
    }
}
