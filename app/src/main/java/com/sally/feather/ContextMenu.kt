package com.sally.feather

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.liquidglass.Backdrop
import com.example.liquidglass.glass

// Menu tekan lama, isinya menyesuaikan jenis target (tautan atau gambar).
@Composable
fun LongPressPanel(target: HitTarget, tabs: TabsState, backdrop: Backdrop, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    fun done(action: () -> Unit) { action(); onDismiss() }

    Column(Modifier.width(300.dp).glass(backdrop, 36.dp).padding(vertical = 16.dp)) {
        Text(
            if (target.kind == HitKind.LINK) "Tautan" else "Gambar",
            style = haloStyle(MaterialTheme.typography.titleMedium),
            modifier = Modifier.padding(horizontal = 24.dp)
        )
        Text(
            target.url,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            style = haloStyle(MaterialTheme.typography.bodySmall),
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp)
        )
        if (target.kind == HitKind.LINK) {
            MenuRow(FIcons.Open, "Buka di tab baru") { done { tabs.open(target.url) } }
            MenuRow(FIcons.Copy, "Salin tautan") { done { copyText(ctx, target.url) } }
        } else {
            MenuRow(FIcons.Download, "Unduh gambar") {
                done { Downloads.enqueue(ctx, target.url, null, null, "image/*") }
            }
            MenuRow(FIcons.Open, "Buka di tab baru") { done { tabs.open(target.url) } }
            MenuRow(FIcons.Copy, "Salin alamat gambar") { done { copyText(ctx, target.url) } }
        }
        MenuRow(FIcons.Share, "Bagikan") { done { shareText(ctx, target.url) } }
        MenuRow(FIcons.Close, "Batal") { onDismiss() }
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
