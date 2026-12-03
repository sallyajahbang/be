package com.sally.gallery

import android.app.RecoverableSecurityException
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

enum class OpResult { OK, CANCELLED, FAILED }

private val VOLUME_PREFIX = Regex("^/storage/[^/]+")

/** "/storage/emulated/0/Pictures/Foo" -> "Pictures/Foo/". Kosong untuk root penyimpanan, null kalau bukan path penyimpanan. */
fun relativePathOf(folderPath: String): String? {
    val m = VOLUME_PREFIX.find(folderPath) ?: return null
    val rest = folderPath.removePrefix(m.value).trim('/')
    return if (rest.isEmpty()) "" else "$rest/"
}

fun volumeRootOf(path: String): String = VOLUME_PREFIX.find(path)?.value ?: "/storage/emulated/0"

/** Folder yang bisa dijadikan tujuan pindah / diganti namanya (bukan root penyimpanan dan bukan "Lainnya"). */
fun isRealFolder(path: String): Boolean = !relativePathOf(path).isNullOrEmpty()

/**
 * Hapus dan pindah lewat MediaStore.
 *  - Android 11+: permintaan sistem (createDeleteRequest / createWriteRequest), user menyetujui lewat dialog sistem.
 *  - Android 10: langsung, dan kalau file milik app lain, minta izin lewat RecoverableSecurityException.
 *  - Android 8-9: langsung lewat File / ContentResolver (butuh izin tulis).
 * [launchSender] membuka IntentSender dan mengembalikan true kalau user menyetujui.
 */
class MediaActions(
    private val context: Context,
    private val launchSender: suspend (IntentSender) -> Boolean,
) {
    private val resolver get() = context.contentResolver

    suspend fun delete(items: List<MediaItem>): OpResult {
        if (items.isEmpty()) return OpResult.OK
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val sender = try {
                MediaStore.createDeleteRequest(resolver, items.map { it.uri }).intentSender
            } catch (e: Exception) {
                return OpResult.FAILED
            }
            return if (launchSender(sender)) OpResult.OK else OpResult.CANCELLED
        }
        for (item in items) {
            when (deleteOne(item.uri)) {
                OpResult.OK -> Unit
                OpResult.CANCELLED -> return OpResult.CANCELLED
                OpResult.FAILED -> return OpResult.FAILED
            }
        }
        return OpResult.OK
    }

    private suspend fun deleteOne(uri: Uri): OpResult {
        repeat(2) { attempt ->
            try {
                val rows = withContext(Dispatchers.IO) { resolver.delete(uri, null, null) }
                return if (rows > 0) OpResult.OK else OpResult.FAILED
            } catch (e: Exception) {
                val sender = recoverableSender(e)
                if (sender == null || attempt > 0) return OpResult.FAILED
                if (!launchSender(sender)) return OpResult.CANCELLED
            }
        }
        return OpResult.FAILED
    }

    /** Pindahkan [items] ke folder [destRel] (path relatif, diakhiri "/"), contoh "Pictures/Liburan/". */
    suspend fun move(items: List<MediaItem>, destRel: String): OpResult {
        if (items.isEmpty()) return OpResult.OK
        return when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> {
                val sender = try {
                    MediaStore.createWriteRequest(resolver, items.map { it.uri }).intentSender
                } catch (e: Exception) {
                    return OpResult.FAILED
                }
                if (!launchSender(sender)) return OpResult.CANCELLED
                val ok = withContext(Dispatchers.IO) { items.all { updatePath(it.uri, destRel) } }
                if (ok) OpResult.OK else OpResult.FAILED
            }

            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> {
                for (item in items) {
                    when (moveOneQ(item.uri, destRel)) {
                        OpResult.OK -> Unit
                        OpResult.CANCELLED -> return OpResult.CANCELLED
                        OpResult.FAILED -> return OpResult.FAILED
                    }
                }
                OpResult.OK
            }

            else -> withContext(Dispatchers.IO) { moveLegacy(items, destRel) }
        }
    }

    private fun updatePath(uri: Uri, destRel: String): Boolean {
        val values = ContentValues().apply { put(MediaStore.MediaColumns.RELATIVE_PATH, destRel) }
        return try {
            resolver.update(uri, values, null, null) > 0
        } catch (e: Exception) {
            false
        }
    }

    private suspend fun moveOneQ(uri: Uri, destRel: String): OpResult {
        val values = ContentValues().apply { put(MediaStore.MediaColumns.RELATIVE_PATH, destRel) }
        repeat(2) { attempt ->
            try {
                val rows = withContext(Dispatchers.IO) { resolver.update(uri, values, null, null) }
                return if (rows > 0) OpResult.OK else OpResult.FAILED
            } catch (e: Exception) {
                val sender = recoverableSender(e)
                if (sender == null || attempt > 0) return OpResult.FAILED
                if (!launchSender(sender)) return OpResult.CANCELLED
            }
        }
        return OpResult.FAILED
    }

    /** Android 8-9: pindahkan file langsung, lalu minta MediaStore memindai ulang. */
    @Suppress("DEPRECATION")
    private fun moveLegacy(items: List<MediaItem>, destRel: String): OpResult {
        val destDir = File(Environment.getExternalStorageDirectory(), destRel)
        if (!destDir.exists() && !destDir.mkdirs()) return OpResult.FAILED
        val touched = ArrayList<String>()
        for (item in items) {
            val from = File(item.folderPath, item.name)
            var to = File(destDir, item.name)
            var n = 1
            while (to.exists()) {
                val base = item.name.substringBeforeLast('.', item.name)
                val ext = item.name.substringAfterLast('.', "")
                to = File(destDir, if (ext.isEmpty()) "$base ($n)" else "$base ($n).$ext")
                n++
            }
            if (!from.renameTo(to)) return OpResult.FAILED
            touched += from.absolutePath
            touched += to.absolutePath
        }
        MediaScannerConnection.scanFile(context, touched.toTypedArray(), null, null)
        return OpResult.OK
    }

    private fun recoverableSender(e: Exception): IntentSender? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && e is RecoverableSecurityException) {
            e.userAction.actionIntent.intentSender
        } else {
            null
        }
}

/** Bagikan satu atau banyak media lewat share sheet. */
fun shareItems(context: Context, items: List<MediaItem>) {
    if (items.isEmpty()) return
    val uris = ArrayList(items.map { it.uri })
    val mimes = items.mapNotNull { it.mime }.distinct()
    val type = when {
        items.all { it.kind == MediaKind.VIDEO } -> if (mimes.size == 1) mimes[0] else "video/*"
        items.none { it.kind == MediaKind.VIDEO } -> if (mimes.size == 1) mimes[0] else "image/*"
        else -> "*/*"
    }
    val send = if (uris.size == 1) {
        Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
    } else {
        Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
    }
    send.setType(type)
    send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    // ClipData supaya izin baca ikut diberikan ke aplikasi tujuan.
    val clip = ClipData.newRawUri("media", uris[0])
    for (i in 1 until uris.size) clip.addItem(ClipData.Item(uris[i]))
    send.clipData = clip

    val chooser = Intent.createChooser(send, "Bagikan").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(chooser) }
}

/** Jadikan gambar sebagai wallpaper lewat layar "Atur sebagai" milik sistem / aplikasi wallpaper. */
fun setAsWallpaper(context: Context, item: MediaItem) {
    val mime = item.mime?.takeIf { it.startsWith("image/") } ?: "image/*"
    val intent = Intent(Intent.ACTION_ATTACH_DATA).apply {
        addCategory(Intent.CATEGORY_DEFAULT)
        setDataAndType(item.uri, mime)
        putExtra("mimeType", mime)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    val chooser = Intent.createChooser(intent, "Jadikan wallpaper").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(chooser) }
}
