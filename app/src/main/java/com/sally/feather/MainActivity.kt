package com.sally.feather

import android.app.DownloadManager
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.Bundle
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.liquidglass.Backdrop
import com.example.liquidglass.glass

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            FeatherTheme { BrowserApp() }
        }
    }
}

enum class Screen { BROWSER, TABS, HISTORY, DOWNLOADS }

@Composable
fun BrowserApp() {
    val tabs = rememberTabs()
    var screen by remember { mutableStateOf(Screen.BROWSER) }
    val sel = tabs.selected()

    BackHandler(enabled = screen != Screen.BROWSER || sel?.canGoBack == true) {
        if (screen != Screen.BROWSER) screen = Screen.BROWSER else sel?.webView?.goBack()
    }

    AnimatedContent(
        targetState = screen,
        transitionSpec = {
            (fadeIn(tween(220)) + scaleIn(tween(220), initialScale = 0.94f)) togetherWith
                fadeOut(tween(150))
        },
        label = "screen"
    ) { current ->
        when (current) {
            Screen.BROWSER -> BrowserScreen(tabs) { screen = it }
            Screen.TABS -> TabSwitcherScreen(tabs) { screen = Screen.BROWSER }
            Screen.HISTORY -> HistoryScreen(
                onBack = { screen = Screen.BROWSER },
                onOpen = { url ->
                    sel?.webView?.loadUrl(url)
                    screen = Screen.BROWSER
                }
            )
            Screen.DOWNLOADS -> DownloadsScreen { screen = Screen.BROWSER }
        }
    }
}

@Composable
fun rememberTabs(): TabsState {
    val ctx = LocalContext.current
    return remember { TabsState(ctx) }
}

// Halaman web penuh, address bar dan toolbar mengambang di bawah.
@Composable
fun BrowserScreen(tabs: TabsState, go: (Screen) -> Unit) {
    val ctx = LocalContext.current
    val focus = LocalFocusManager.current
    val sel = tabs.selected()
    var showMenu by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var addressText by remember { mutableStateOf("") }
    var lastTarget by remember { mutableStateOf<HitTarget?>(null) }
    val target = tabs.longPress
    if (target != null) lastTarget = target

    LaunchedEffect(sel?.id, sel?.url) { addressText = sel?.url.orEmpty() }

    // Yang ada di belakang kaca: isi WebView yang sedang tampil
    val web = sel?.webView
    val backdrop = remember(web) {
        Backdrop(live = true) { canvas ->
            if (web != null && web.isAttachedToWindow) {
                val loc = IntArray(2)
                web.getLocationInWindow(loc)
                canvas.translate((loc[0] - web.scrollX).toFloat(), (loc[1] - web.scrollY).toFloat())
                web.draw(canvas)
            }
        }
    }

    Box(Modifier.fillMaxSize().safeDrawingPadding()) {
        if (sel != null) {
            key(sel.id) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = {
                        (sel.webView.parent as? ViewGroup)?.removeView(sel.webView)
                        sel.webView
                    }
                )
            }
        }

        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(
                Modifier.fillMaxWidth().height(50.dp).glass(backdrop, 25.dp).padding(horizontal = 24.dp),
                verticalArrangement = Arrangement.Center
            ) {
                BasicTextField(
                    value = addressText,
                    onValueChange = { addressText = it },
                    singleLine = true,
                    textStyle = haloStyle(),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = {
                        sel?.webView?.loadUrl(toUrl(addressText))
                        focus.clearFocus()
                    }),
                    modifier = Modifier.fillMaxWidth()
                )
                val progress = sel?.progress ?: 100
                val shown by animateFloatAsState(progress / 100f, label = "progress")
                AnimatedVisibility(visible = progress < 100) {
                    LinearProgressIndicator(
                        progress = { shown },
                        modifier = Modifier.fillMaxWidth().height(2.dp)
                    )
                }
            }
            Row(
                Modifier.fillMaxWidth().glass(backdrop, 28.dp).padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                IconAction(FIcons.Back, "Mundur", enabled = sel?.canGoBack == true) { sel?.webView?.goBack() }
                IconAction(FIcons.Forward, "Maju", enabled = sel?.webView?.canGoForward() == true) {
                    sel?.webView?.goForward()
                }
                IconAction(FIcons.Home, "Beranda") { sel?.webView?.loadUrl(Prefs.homepage(ctx)) }
                IconAction(FIcons.Reload, "Muat ulang") { sel?.webView?.reload() }
                IconAction(FIcons.Tabs, "Tab (${tabs.tabs.size})") { go(Screen.TABS) }
                IconAction(FIcons.More, "Menu") { showMenu = true }
            }
        }

        Overlay(showMenu, { showMenu = false }) {
            fun pick(action: () -> Unit) { showMenu = false; action() }
            Column(Modifier.width(290.dp).glass(backdrop, 32.dp).padding(vertical = 14.dp)) {
                MenuRow(FIcons.Plus, "Tab baru") { pick { tabs.open(Prefs.homepage(ctx)) } }
                MenuRow(FIcons.Close, "Tutup tab ini") { pick { sel?.let { tabs.close(it.id) } } }
                MenuRow(FIcons.Undo, "Buka lagi tab", enabled = tabs.canUndoClose()) {
                    pick { tabs.undoClose() }
                }
                MenuRow(FIcons.Clock, "Riwayat") { pick { go(Screen.HISTORY) } }
                MenuRow(FIcons.Download, "Download") { pick { go(Screen.DOWNLOADS) } }
                MenuRow(FIcons.Settings, "Pengaturan") { pick { showSettings = true } }
            }
        }

        Overlay(showSettings, { showSettings = false }) {
            SettingsPanel(backdrop) { showSettings = false }
        }

        Overlay(target != null, { tabs.longPress = null }) {
            lastTarget?.let { LongPressPanel(it, tabs, backdrop) { tabs.longPress = null } }
        }
    }
}

// Lapisan menu: muncul membal, hilang memudar, ketuk di luar untuk menutup.
@Composable
fun Overlay(visible: Boolean, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    BackHandler(enabled = visible, onBack = onDismiss)
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(150)) + scaleIn(
            spring(dampingRatio = Spring.DampingRatioMediumBouncy), initialScale = 0.8f
        ),
        exit = fadeOut(tween(150)) + scaleOut(tween(150), targetScale = 0.9f)
    ) {
        val outside = remember { MutableInteractionSource() }
        val inside = remember { MutableInteractionSource() }
        Box(
            Modifier.fillMaxSize().clickable(outside, indication = null, onClick = onDismiss),
            contentAlignment = Alignment.Center
        ) {
            Box(Modifier.clickable(inside, indication = null) {}) { content() }
        }
    }
}

// Latar berwarna untuk layar selain browser, supaya kacanya terlihat.
@Composable
fun GlassScreen(content: @Composable (Backdrop) -> Unit) {
    val metrics = LocalContext.current.resources.displayMetrics
    val backdrop = remember(metrics.widthPixels, metrics.heightPixels) {
        val w = metrics.widthPixels.toFloat()
        val h = metrics.heightPixels.toFloat()
        val base = Paint().apply {
            shader = LinearGradient(
                0f, 0f, w, h,
                intArrayOf(0xFFBFD9FF.toInt(), 0xFFE6CCFF.toInt(), 0xFFFFD9C2.toInt()),
                null, Shader.TileMode.CLAMP
            )
        }
        val dot = Paint(Paint.ANTI_ALIAS_FLAG)
        Backdrop(live = false) { c ->
            c.drawPaint(base)
            dot.color = 0xFF7FB2FF.toInt()
            c.drawCircle(w * 0.15f, h * 0.22f, w * 0.28f, dot)
            dot.color = 0xFFFF9EC4.toInt()
            c.drawCircle(w * 0.9f, h * 0.5f, w * 0.32f, dot)
            dot.color = 0xFFFFC27A.toInt()
            c.drawCircle(w * 0.25f, h * 0.8f, w * 0.3f, dot)
        }
    }
    var origin by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }

    Box(
        Modifier
            .fillMaxSize()
            .onGloballyPositioned { origin = it.positionInWindow() }
            .drawBehind {
                drawIntoCanvas {
                    val c = it.nativeCanvas
                    c.save()
                    c.translate(-origin.x, -origin.y)
                    backdrop.draw(c)
                    c.restore()
                }
            }
            .safeDrawingPadding()
    ) { content(backdrop) }
}

@Composable
fun TopBar(backdrop: Backdrop, title: String, onBack: () -> Unit, action: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(10.dp).glass(backdrop, 28.dp).padding(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconAction(FIcons.Back, "Kembali", onClick = onBack)
        Text(title, style = haloStyle(MaterialTheme.typography.titleMedium), modifier = Modifier.weight(1f))
        action()
    }
}

@Composable
fun TabSwitcherScreen(tabs: TabsState, onDone: () -> Unit) {
    val ctx = LocalContext.current
    GlassScreen { backdrop ->
        Column(Modifier.fillMaxSize()) {
            TopBar(backdrop, "${tabs.tabs.size} tab", onDone) {
                IconAction(FIcons.Undo, "Buka lagi", enabled = tabs.canUndoClose()) { tabs.undoClose() }
                IconAction(FIcons.Plus, "Tab baru") {
                    tabs.open(Prefs.homepage(ctx))
                    onDone()
                }
            }
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(tabs.tabs, key = { it.id }) { tab ->
                    Column(
                        Modifier
                            .animateItem()
                            .bounceClick {
                                tabs.select(tab.id)
                                onDone()
                            }
                            .glass(backdrop, 28.dp)
                            .border(
                                2.dp,
                                if (tab.id == tabs.selectedId) IosBlue else Color.Transparent,
                                RoundedCornerShape(28.dp)
                            )
                            .padding(12.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                tab.title,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = haloStyle(MaterialTheme.typography.titleSmall),
                                modifier = Modifier.weight(1f)
                            )
                            IconAction(FIcons.Close, "Tutup tab") { tabs.close(tab.id) }
                        }
                        Box(Modifier.fillMaxWidth().height(110.dp), contentAlignment = Alignment.Center) {
                            Text(
                                tab.title.take(1).uppercase(),
                                style = haloStyle(MaterialTheme.typography.displaySmall)
                            )
                        }
                        Text(
                            tab.url,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = haloStyle(MaterialTheme.typography.bodySmall)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun HistoryScreen(onBack: () -> Unit, onOpen: (String) -> Unit) {
    val ctx = LocalContext.current
    var history by remember { mutableStateOf(HistoryStore.all(ctx)) }

    GlassScreen { backdrop ->
        Column(Modifier.fillMaxSize()) {
            TopBar(backdrop, "Riwayat", onBack) {
                IconAction(FIcons.Trash, "Hapus riwayat") {
                    HistoryStore.clear(ctx)
                    history = emptyList()
                }
            }
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(history) { entry ->
                    Column(
                        Modifier
                            .animateItem()
                            .fillMaxWidth()
                            .bounceClick { onOpen(entry.url) }
                            .glass(backdrop, 24.dp)
                            .padding(horizontal = 20.dp, vertical = 12.dp)
                    ) {
                        Text(entry.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = haloStyle())
                        Text(
                            entry.url,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = haloStyle(MaterialTheme.typography.bodySmall)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun DownloadsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var downloads by remember { mutableStateOf(Downloads.list(ctx)) }

    GlassScreen { backdrop ->
        Column(Modifier.fillMaxSize()) {
            TopBar(backdrop, "Download", onBack) {
                IconAction(FIcons.Reload, "Segarkan") { downloads = Downloads.list(ctx) }
            }
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(downloads, key = { it.id }) { d ->
                    Row(
                        Modifier
                            .animateItem()
                            .fillMaxWidth()
                            .animateContentSize()
                            .glass(backdrop, 24.dp)
                            .padding(start = 20.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(d.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = haloStyle())
                            val totalText = if (d.total > 0) Downloads.formatSize(d.total) else "?"
                            Text(
                                "${Downloads.statusText(d.status)}  •  " +
                                    "${Downloads.formatSize(d.done)} / $totalText",
                                style = haloStyle(MaterialTheme.typography.bodySmall)
                            )
                            if (d.status == DownloadManager.STATUS_RUNNING && d.total > 0) {
                                LinearProgressIndicator(
                                    progress = { (d.done.toFloat() / d.total).coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                        IconAction(FIcons.Trash, "Hapus") {
                            Downloads.remove(ctx, d.id)
                            downloads = Downloads.list(ctx)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SettingsPanel(backdrop: Backdrop, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var home by remember { mutableStateOf(Prefs.homepage(ctx)) }

    Column(Modifier.width(310.dp).glass(backdrop, 36.dp).padding(vertical = 20.dp)) {
        Column(Modifier.padding(horizontal = 24.dp)) {
            Text("Pengaturan", style = haloStyle(MaterialTheme.typography.titleLarge))
            Spacer(Modifier.height(12.dp))
            Text("Mesin pencari: Google", style = haloStyle(MaterialTheme.typography.bodyMedium))
            Spacer(Modifier.height(12.dp))
            Text("Beranda", style = haloStyle(MaterialTheme.typography.labelMedium))
            BasicTextField(
                value = home,
                onValueChange = { home = it },
                singleLine = true,
                textStyle = haloStyle(),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp)
                    .border(1.dp, IosBlue, RoundedCornerShape(12.dp))
                    .padding(12.dp)
            )
            Spacer(Modifier.height(8.dp))
        }
        MenuRow(FIcons.Download, "Simpan") {
            if (home.isNotBlank()) Prefs.setHomepage(ctx, toUrl(home))
            onDismiss()
        }
        MenuRow(FIcons.Close, "Batal", onClick = onDismiss)
    }
}
