package com.sally.waclient

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Android/data/com.sally.waclient/files (app-specific external storage, tanpa izin tambahan).
// Fallback ke filesDir internal jika external tidak tersedia.
fun appBaseDir(context: Context): File =
    (context.getExternalFilesDir(null) ?: context.filesDir).apply { mkdirs() }

// Breadcrumb: setiap langkah ditulis langsung ke log.txt, sehingga terlihat
// di mana app berhenti walaupun crash-nya native (tidak lewat handler Java).
fun breadcrumb(context: Context, step: String) {
    runCatching {
        val time = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
        File(appBaseDir(context), "log.txt").appendText("$time $step\n")
    }
}
