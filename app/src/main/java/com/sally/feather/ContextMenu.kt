package com.sally.feather

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow

// Menu tekan lama, isinya menyesuaikan jenis target (tautan atau gambar).
@Composable
fun LongPressDialog(target: HitTarget, tabs: TabsState, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val title = when (target.kind) {
        HitKind.LINK -> "Tautan"
        HitKind.IMAGE -> "Gambar"
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                Text(
                    target.url,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall
                )
                when (target.kind) {
                    HitKind.LINK -> {
                        ActionButton("Buka di tab baru") {
                            tabs.open(target.url)
                            onDismiss()
                        }
                        ActionButton("Salin tautan") {
                            copyText(ctx, target.url)
                            onDismiss()
                        }
                        ActionButton("Bagikan") {
                            shareText(ctx, target.url)
                            onDismiss()
                        }
                    }
                    HitKind.IMAGE -> {
                        ActionButton("Unduh gambar") {
                            Downloads.enqueue(ctx, target.url, null, null, "image/*")
                            onDismiss()
                        }
                        ActionButton("Buka gambar di tab baru") {
                            tabs.open(target.url)
                            onDismiss()
                        }
                        ActionButton("Salin alamat gambar") {
                            copyText(ctx, target.url)
                            onDismiss()
                        }
                        ActionButton("Bagikan") {
                            shareText(ctx, target.url)
                            onDismiss()
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Batal") }
        }
    )
}

@Composable
fun ActionButton(label: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier) {
        Text(label)
    }
}

fun copyText(ctx: Context, text: String) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("Feather", text))
    Toast.makeText(ctx, "Disalin", Toast.LENGTH_SHORT).show()
}

fun shareText(ctx: Context, text: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    ctx.startActivity(Intent.createChooser(intent, "Bagikan"))
}
