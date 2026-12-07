package com.sally.feather

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.liquidglass.LiquidGlassView

private const val PANEL_WIDTH = 300
private const val HEADER = 56
private const val ITEM = 48
private const val PAD = 12
private const val MENU_TINT = 0.6f   // 0 = bening, 1 = putih polos

// Menu tekan lama bergaya liquid glass. Latarnya adalah foto layar saat menu dibuka.
@Composable
fun LiquidMenu(target: HitTarget, tabs: TabsState, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val view = LocalView.current
    var snapshot by remember(target) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(target) { mutableStateOf(false) }

    LaunchedEffect(target) {
        val window = (ctx as? Activity)?.window
        if (window == null || view.width == 0 || view.height == 0) {
            failed = true
            return@LaunchedEffect
        }
        val pos = IntArray(2).also { view.getLocationInWindow(it) }
        val area = Rect(pos[0], pos[1], pos[0] + view.width, pos[1] + view.height)
        val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        try {
            PixelCopy.request(window, area, bmp, { result ->
                if (result == PixelCopy.SUCCESS) snapshot = bmp else failed = true
            }, Handler(Looper.getMainLooper()))
        } catch (e: IllegalArgumentException) {
            failed = true
        }
    }

    // Foto layar gagal: pakai dialog lama
    if (failed) {
        LongPressDialog(target, tabs, onDismiss)
        return
    }
    val background = snapshot ?: return

    // Foto jadi tidak pas setelah rotasi, jadi menu ditutup
    val orientation = LocalConfiguration.current.orientation
    val openedAt = remember(target) { orientation }
    LaunchedEffect(orientation) { if (orientation != openedAt) onDismiss() }
    BackHandler(onBack = onDismiss)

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
    val noRipple = remember { MutableInteractionSource() }

    Box(Modifier.fillMaxSize()) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = {
                LiquidGlassView(it).apply {
                    draggable = false
                    glassWidth = PANEL_WIDTH.toFloat()
                    cornerRadius = 56f
                    bezel = 48f
                    strength = 40f
                    tint = MENU_TINT
                    chroma = 0f
                    dim = 0.18f
                    setBackgroundBitmap(background)
                }
            },
            update = {
                it.glassHeight = panelHeight.toFloat()
                it.requestRender()
            }
        )
        // Ketuk di luar panel untuk menutup
        Box(
            Modifier.fillMaxSize().clickable(noRipple, indication = null, onClick = onDismiss),
            contentAlignment = Alignment.Center
        ) {
            Column(
                Modifier
                    .width(PANEL_WIDTH.dp)
                    .height(panelHeight.dp)
                    .clickable(noRipple, indication = null) {}
                    .padding(vertical = PAD.dp, horizontal = 28.dp)
            ) {
                Column(
                    Modifier.fillMaxWidth().height(HEADER.dp),
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        if (target.kind == HitKind.LINK) "Tautan" else "Gambar",
                        style = MaterialTheme.typography.titleSmall,
                        color = Color.Black
                    )
                    Text(
                        target.url,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.DarkGray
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
                        Text(label, color = Color.Black, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
    }
}
