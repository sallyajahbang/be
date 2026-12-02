package com.sally.waclient

import android.content.Context
import java.io.File

// Android/data/com.sally.waclient/files (app-specific external storage, tanpa izin tambahan).
// Fallback ke filesDir internal jika external tidak tersedia.
fun appBaseDir(context: Context): File =
    (context.getExternalFilesDir(null) ?: context.filesDir).apply { mkdirs() }
