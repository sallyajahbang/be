package com.sally.feather

import android.app.DownloadManager
import android.os.Bundle
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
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

enum class Screen { BROWSER, TABS, HISTORY, DOWNLOADS }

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
            onTabs = { screen = Screen.TABS },
            onHistory = { screen = Screen.HISTORY },
            onDownloads = { screen = Screen.DOWNLOADS },
            onSettings = { showSettings = true }
        )
        Screen.TABS -> TabSwitcherScreen(
            tabs = tabs,
            onDone = { screen = Screen.BROWSER }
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

    tabs.longPress?.let { target ->
        LongPressDialog(
            target = target,
            tabs = tabs,
            onDismiss = { tabs.longPress = null }
        )
    }
}

// Layout ala Chrome Android: address bar di atas, toolbar di bawah.
@Composable
fun BrowserScreen(
    tabs: TabsState,
    onTabs: () -> Unit,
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
        // Address bar (pill)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .weight(1f)
                    .height(44.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                BasicTextField(
                    value = addressText,
                    onValueChange = { addressText = it },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = {
                        sel?.webView?.loadUrl(toUrl(addressText))
                    }),
                    modifier = Modifier.fillMaxWidth()
                )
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

        // Toolbar bawah
        HorizontalDivider()
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically
        ) {
            ToolbarButton("‹", enabled = sel?.canGoBack == true) { sel?.webView?.goBack() }
            ToolbarButton("›", enabled = sel?.webView?.canGoForward() == true) {
                sel?.webView?.goForward()
            }
            ToolbarButton("⌂") { sel?.webView?.loadUrl(Prefs.homepage(ctx)) }
            ToolbarButton("↻") { sel?.webView?.reload() }
            TabCountButton(count = tabs.tabs.size, onClick = onTabs)
            Box {
                ToolbarButton("⋮") { showMenu = true }
                DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                    DropdownMenuItem(
                        text = { Text("Tab baru") },
                        onClick = {
                            showMenu = false
                            tabs.open(Prefs.homepage(ctx))
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Tutup tab ini") },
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
    }
}

@Composable
fun ToolbarButton(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled) {
        Text(label, style = MaterialTheme.typography.titleLarge)
    }
}

@Composable
fun TabCountButton(count: Int, onClick: () -> Unit) {
    Box(
        Modifier
            .size(36.dp)
            .border(2.dp, MaterialTheme.colorScheme.onSurface, RoundedCornerShape(8.dp))
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(count.toString(), style = MaterialTheme.typography.labelLarge)
    }
}

// Tampilan grid kartu tab ala Chrome (2 kolom)
@Composable
fun TabSwitcherScreen(tabs: TabsState, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val rows = tabs.tabs.toList().chunked(2)

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(
                onClick = { tabs.undoClose() },
                enabled = tabs.canUndoClose()
            ) { Text("Buka lagi") }
            Text(
                "${tabs.tabs.size} tab",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onDone) { Text("Selesai") }
        }
        HorizontalDivider()

        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(rows) { pair ->
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    pair.forEach { t ->
                        TabCard(
                            tab = t,
                            selected = t.id == tabs.selectedId,
                            modifier = Modifier.weight(1f),
                            onSelect = {
                                tabs.select(t.id)
                                onDone()
                            },
                            onRemove = { tabs.close(t.id) }
                        )
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }

        HorizontalDivider()
        Row(
            Modifier.fillMaxWidth().padding(8.dp),
            horizontalArrangement = Arrangement.Center
        ) {
            TextButton(onClick = {
                tabs.open(Prefs.homepage(ctx))
                onDone()
            }) { Text("+ Tab baru") }
        }
    }
}

@Composable
fun TabCard(
    tab: BrowserTab,
    selected: Boolean,
    modifier: Modifier,
    onSelect: () -> Unit,
    onRemove: () -> Unit
) {
    Column(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .border(
                if (selected) 2.dp else 0.dp,
                MaterialTheme.colorScheme.primary,
                RoundedCornerShape(12.dp)
            )
            .clickable(onClick = onSelect)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                tab.title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onRemove) { Text("×") }
        }
        // Area preview sederhana (inisial situs)
        Box(
            Modifier
                .fillMaxWidth()
                .height(120.dp)
                .background(MaterialTheme.colorScheme.surface),
            contentAlignment = Alignment.Center
        ) {
            Text(
                tab.title.take(1).uppercase(),
                style = MaterialTheme.typography.displaySmall
            )
        }
        Text(
            tab.url,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(8.dp)
        )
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
