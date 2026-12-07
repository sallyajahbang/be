package com.sally.feather

import android.app.Activity
import android.view.WindowManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.example.liquidglass.LiquidGlassView

private const val PANEL_WIDTH = 300
private const val HEADER = 56
private const val ITEM = 48
private const val PAD = 12

// Menu tekan lama: kaca distorsi live di atas halaman.
// Dialog = window terpisah, jadi halaman bisa disalin tanpa ikut menyalin menu.
@Composable
fun LiquidMenu(target: HitTarget, tabs: TabsState, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val page = (ctx as? Activity)?.window
    if (page == null) {
        LongPressDialog(target, tabs, onDismiss)
        return
    }

    val actions = buildList<Pair<String, () -> Unit>> {
        when (target.kind) {
            HitKind.LINK -> {
                add("Buka di tab baru" to { tabs.open(target.url); Unit })
                add("Salin tautan" to { copyText(ctx, target.url) })
            }
            HitKind.IMAGE -> {
                add("Unduh gambar" to { Downloads.enqueue(ctx, target.url, null, null, "image/*"); Unit })
                add("Buka gambar di tab baru" to { tabs.open(target.url); Unit })
                add("Salin alamat gambar" to { copyText(ctx, target.url) })
            }
        }
        add("Bagikan" to { shareText(ctx, target.url) })
        add("Batal" to {})
    }
    val panelHeight = HEADER + ITEM * actions.size + PAD * 2
    // Garis luar putih pada huruf supaya tetap terbaca di atas halaman
    val halo = Shadow(Color.White, blurRadius = 14f)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        // Matikan penggelapan bawaan dialog
        val dialogView = LocalView.current
        SideEffect {
            (dialogView.parent as? DialogWindowProvider)?.window
                ?.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        }
        Box(Modifier.width(PANEL_WIDTH.dp).height(panelHeight.dp)) {
            AndroidView(
                modifier = Modifier.width(PANEL_WIDTH.dp).height(panelHeight.dp),
                factory = {
                    LiquidGlassView(it, page).apply {
                        cornerRadius = 56f
                        bezel = 48f
                        strength = 40f
                    }
                }
            )
            Column(
                Modifier
                    .width(PANEL_WIDTH.dp)
                    .height(panelHeight.dp)
                    .padding(vertical = PAD.dp, horizontal = 28.dp)
            ) {
                Column(
                    Modifier.fillMaxWidth().height(HEADER.dp),
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        if (target.kind == HitKind.LINK) "Tautan" else "Gambar",
                        style = MaterialTheme.typography.titleSmall.copy(shadow = halo),
                        color = Color.Black
                    )
                    Text(
                        target.url,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall.copy(shadow = halo),
                        color = Color.Black
                    )
                }
                actions.forEach { (label, action) ->
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(ITEM.dp)
                            .clickable { action(); onDismiss() },
                        contentAlignment = Alignment.CenterStart
                    ) {
                        Text(label, color = Color.Black, style = MaterialTheme.typography.bodyLarge.copy(shadow = halo))
                    }
                }
            }
        }
    }
}
