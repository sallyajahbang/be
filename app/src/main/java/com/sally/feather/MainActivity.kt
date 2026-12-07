package com.sally.feather

import android.app.DownloadManager
import android.os.Bundle
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.item
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme { BrowserApp() }
        }
    }
}

enum class Screen { BROWSER, HISTORY, DOWNLOADS }

@Composable
fun BrowserApp() {
    val ctx = LocalContext.current
    val tabs = remember { TabsState(ctx) }
    var screen by remember { mutableStateOf(Screen.BROWSER) }
    var showSettings by remember { mutableStateOf(false) }
    val sel = tabs.selected()

    BackHandler(enabled = screen != Screen.BROWSER || sel?.canGoBack == true) {
        if (screen != Screen.BROWSER) {
            screen = Screen.BROWSER
        } else {
            sel?.webView?.goBack()
        }
    }

    when (screen) {
        Screen.BROWSER -> BrowserScreen(
            tabs = tabs,
            onHistory = { screen = Screen.HISTORY },
            onDownloads = { screen = Screen.DOWNLOADS },
            onSettings = { showSettings = true }
        )
        Screen.HISTORY -> HistoryScreen(
            onBack = { screen = Screen.BROWSER },
            onOpen = { url ->
                sel?.webView?.loadUrl(url)
                screen = Screen.BROWSER
            }
        )
        Screen.DOWNLOADS -> DownloadsScreen(onBack = { screen = Screen.BROWSER })
    }

    if (showSettings) {
        SettingsDialog(onDismiss = { showSettings = false })
    }
}

@Composable
fun BrowserScreen(
    tabs: TabsState,
    onHistory: () -> Unit,
    onDownloads: () -> Unit,
    onSettings: () -> Unit
) {
    val ctx = LocalContext.current
    val sel = tabs.selected()
    var showMenu by remember { mutableStateOf(false) }
    var addressText by remember { mutableStateOf("") }

    LaunchedEffect(sel?.id, sel?.url) {
        addressText = sel?.url.orEmpty()
    }

    Column(Modifier.fillMaxSize()) {
        // Strip tab
        LazyRow(
            Modifier.fillMaxWidth().padding(vertical = 4.dp),
            contentPadding = PaddingValues(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items(tabs.tabs, key = { it.id }) { t ->
                val isSelected = t.id == tabs.selectedId
                Row(
                    Modifier
                        .width(160.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(
                            if (isSelected) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceVariant
                        )
                        .clickable { tabs.select(t.id) }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        t.title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        "×",
                        modifier = Modifier.clickable { tabs.close(t.id) }.padding(start = 6.dp)
                    )
                }
            }
            item {
                TextButton(onClick = { tabs.open(Prefs.homepage(ctx)) }) { Text("+") }
            }
        }

        // Address bar dan menu
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = { sel?.webView?.loadUrl(Prefs.homepage(ctx)) }) { Text("⌂") }
            OutlinedTextField(
                value = addressText,
                onValueChange = { addressText = it },
                singleLine = true,
                modifier = Modifier.weight(1f),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = {
                    sel?.webView?.loadUrl(toUrl(addressText))
                })
            )
            TextButton(onClick = { sel?.webView?.reload() }) { Text("↻") }
            Box {
                TextButton(onClick = { showMenu = true }) { Text("⋮") }
                DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                    DropdownMenuItem(
                        text = { Text("Tab baru") },
                        onClick = {
                            showMenu = false
                            tabs.open(Prefs.homepage(ctx))
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Beranda") },
                        onClick = {
                            showMenu = false
                            sel?.webView?.loadUrl(Prefs.homepage(ctx))
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Tutup tab") },
                        onClick = {
                            showMenu = false
                            sel?.let { tabs.close(it.id) }
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Buka lagi tab yang ditutup") },
                        enabled = tabs.canUndoClose(),
                        onClick = {
                            showMenu = false
                            tabs.undoClose()
                        }
                    )
                    HorizontalDivider()
                    DropdownMenuItem(
                        text = { Text("Riwayat") },
                        onClick = {
                            showMenu = false
                            onHistory()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Download") },
                        onClick = {
                            showMenu = false
                            onDownloads()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Pengaturan") },
                        onClick = {
                            showMenu = false
                            onSettings()
                        }
                    )
                }
            }
        }

        val progress = sel?.progress ?: 100
        if (progress < 100) {
            LinearProgressIndicator(
                progress = { progress / 100f },
                modifier = Modifier.fillMaxWidth()
            )
        }

        // Konten WebView dari tab yang dipilih
        if (sel != null) {
            key(sel.id) {
                AndroidView(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    factory = {
                        (sel.webView.parent as? ViewGroup)?.removeView(sel.webView)
                        sel.webView
                    }
                )
            }
        }
    }
}

@Composable
fun HistoryScreen(onBack: () -> Unit, onOpen: (String) -> Unit) {
    val ctx = LocalContext.current
    var history by remember { mutableStateOf(HistoryStore.all(ctx)) }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = onBack) { Text("← Kembali") }
            Text(
                "Riwayat",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = {
                HistoryStore.clear(ctx)
                history = emptyList()
            }) { Text("Hapus") }
        }
        HorizontalDivider()
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            items(history) { entry ->
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onOpen(entry.url) }
                        .padding(12.dp)
                ) {
                    Text(entry.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        entry.url,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
fun DownloadsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var downloads by remember { mutableStateOf(Downloads.list(ctx)) }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = onBack) { Text("← Kembali") }
            Text(
                "Download",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = { downloads = Downloads.list(ctx) }) { Text("Segarkan") }
        }
        HorizontalDivider()
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            items(downloads, key = { it.id }) { d ->
                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                    Text(d.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val totalText = if (d.total > 0) Downloads.formatSize(d.total) else "?"
                    Text(
                        "${Downloads.statusText(d.status)}  •  " +
                            "${Downloads.formatSize(d.done)} / $totalText",
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (d.status == DownloadManager.STATUS_RUNNING && d.total > 0) {
                        LinearProgressIndicator(
                            progress = { (d.done.toFloat() / d.total).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    TextButton(onClick = {
                        Downloads.remove(ctx, d.id)
                        downloads = Downloads.list(ctx)
                    }) { Text("Hapus") }
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
fun SettingsDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var home by remember { mutableStateOf(Prefs.homepage(ctx)) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Pengaturan") },
        text = {
            Column {
                Text("Mesin pencari: Google", style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    value = home,
                    onValueChange = { home = it },
                    singleLine = true,
                    label = { Text("Beranda") },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (home.isNotBlank()) Prefs.setHomepage(ctx, toUrl(home))
                onDismiss()
            }) { Text("Simpan") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Batal") }
        }
    )
}
