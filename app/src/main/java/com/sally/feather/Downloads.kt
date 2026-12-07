package com.sally.feather

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.widget.Toast

data class DownloadItem(val id: Long, val name: String, val status: Int, val done: Long, val total: Long)

// Memakai DownloadManager bawaan sistem: notifikasi dan file tersimpan di folder Download.
object Downloads {
    private fun manager(ctx: Context) =
        ctx.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager

    fun enqueue(
        ctx: Context,
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?
    ) {
        val fileName = URLUtil.guessFileName(url, contentDisposition, mimeType)
        val request = DownloadManager.Request(Uri.parse(url))
            .setTitle(fileName)
            .setDescription(url)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
        mimeType?.let { request.setMimeType(it) }
        userAgent?.let { request.addRequestHeader("User-Agent", it) }
        CookieManager.getInstance().getCookie(url)?.let { request.addRequestHeader("Cookie", it) }
        manager(ctx).enqueue(request)
        Toast.makeText(ctx, "Download dimulai: $fileName", Toast.LENGTH_SHORT).show()
    }

    fun list(ctx: Context): List<DownloadItem> {
        val out = mutableListOf<DownloadItem>()
        manager(ctx).query(DownloadManager.Query())?.use { c ->
            val idCol = c.getColumnIndexOrThrow(DownloadManager.COLUMN_ID)
            val titleCol = c.getColumnIndexOrThrow(DownloadManager.COLUMN_TITLE)
            val statusCol = c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)
            val doneCol = c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
            val totalCol = c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
            while (c.moveToNext()) {
                out.add(
                    DownloadItem(
                        id = c.getLong(idCol),
                        name = c.getString(titleCol).orEmpty(),
                        status = c.getInt(statusCol),
                        done = c.getLong(doneCol),
                        total = c.getLong(totalCol)
                    )
                )
            }
        }
        return out.sortedByDescending { it.id }
    }

    fun remove(ctx: Context, id: Long) {
        manager(ctx).remove(id)
    }

    fun statusText(status: Int): String = when (status) {
        DownloadManager.STATUS_SUCCESSFUL -> "Selesai"
        DownloadManager.STATUS_FAILED -> "Gagal"
        DownloadManager.STATUS_PAUSED -> "Dijeda"
        DownloadManager.STATUS_PENDING -> "Menunggu"
        DownloadManager.STATUS_RUNNING -> "Mengunduh"
        else -> "-"
    }

    fun formatSize(bytes: Long): String = when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024 -> "%.1f KB".format(bytes / 1024.0)
        bytes < 1024L * 1024 * 1024 -> "%.1f MB".format(bytes / 1048576.0)
        else -> "%.2f GB".format(bytes / 1073741824.0)
    }
}
