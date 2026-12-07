package com.sally.feather

import android.content.Context
import android.graphics.Bitmap
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.ByteArrayInputStream

enum class HitKind { LINK, IMAGE }

// Target hasil tekan lama: tautan atau gambar.
data class HitTarget(val kind: HitKind, val url: String)

class BrowserTab(
    val id: Long,
    ctx: Context,
    startUrl: String,
    private val onPageDone: (String, String) -> Unit,
    private val onDownload: (String, String?, String?, String?) -> Unit,
    private val onLongPress: (HitTarget) -> Unit,
) {
    var url by mutableStateOf(startUrl)
    var title by mutableStateOf("Tab baru")
    var progress by mutableIntStateOf(100)
    var canGoBack by mutableStateOf(false)

    val webView: WebView = WebView(ctx).apply {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true

        webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                val host = request?.url?.host.orEmpty()
                return if (Blocker.isBlocked(host)) {
                    WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                } else null
            }

            override fun onPageStarted(view: WebView?, pageUrl: String?, favicon: Bitmap?) {
                pageUrl?.let { this@BrowserTab.url = it }
            }

            override fun onPageFinished(view: WebView?, pageUrl: String?) {
                this@BrowserTab.canGoBack = view?.canGoBack() == true
                pageUrl?.let { this@BrowserTab.url = it }
                val pageTitle = view?.title?.takeIf { it.isNotBlank() } ?: this@BrowserTab.url
                this@BrowserTab.title = pageTitle
                onPageDone(this@BrowserTab.url, pageTitle)
            }
        }

        webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                this@BrowserTab.progress = newProgress
            }

            override fun onReceivedTitle(view: WebView?, newTitle: String?) {
                newTitle?.takeIf { it.isNotBlank() }?.let { this@BrowserTab.title = it }
            }
        }

        setDownloadListener { downloadUrl, userAgent, contentDisposition, mimeType, _ ->
            onDownload(downloadUrl, userAgent, contentDisposition, mimeType)
        }

        // Tekan lama pada tautan/gambar: tampilkan menu kontekstual.
        // Teks biasa dibiarkan (return false) agar seleksi teks native bekerja.
        isLongClickable = true
        setOnLongClickListener {
            val hit = hitTestResult
            val extra = hit.extra
            val target = when (hit.type) {
                WebView.HitTestResult.SRC_ANCHOR_TYPE -> extra?.let { HitTarget(HitKind.LINK, it) }
                WebView.HitTestResult.IMAGE_TYPE,
                WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> extra?.let { HitTarget(HitKind.IMAGE, it) }
                else -> null
            }
            if (target != null) {
                onLongPress(target)
                true
            } else {
                false
            }
        }

        loadUrl(startUrl)
    }

    fun destroy() {
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.stopLoading()
        webView.destroy()
    }
}

class TabsState(private val ctx: Context) {
    val tabs = mutableStateListOf<BrowserTab>()
    var selectedId by mutableLongStateOf(-1L)
    var longPress by mutableStateOf<HitTarget?>(null)

    private val closedUrls = ArrayDeque<String>()
    private var nextId = 1L

    init {
        open(Prefs.homepage(ctx))
    }

    fun selected(): BrowserTab? = tabs.firstOrNull { it.id == selectedId }

    fun select(id: Long) {
        selectedId = id
    }

    fun open(url: String): BrowserTab {
        val tab = BrowserTab(
            id = nextId++,
            ctx = ctx,
            startUrl = url,
            onPageDone = { pageUrl, pageTitle -> HistoryStore.add(ctx, pageUrl, pageTitle) },
            onDownload = { dUrl, ua, cd, mime -> Downloads.enqueue(ctx, dUrl, ua, cd, mime) },
            onLongPress = { target -> longPress = target }
        )
        tabs.add(tab)
        selectedId = tab.id
        return tab
    }

    fun close(id: Long) {
        val idx = tabs.indexOfFirst { it.id == id }
        if (idx < 0) return
        val tab = tabs.removeAt(idx)
        closedUrls.addLast(tab.url)
        if (closedUrls.size > 20) closedUrls.removeFirst()
        tab.destroy()

        if (tabs.isEmpty()) {
            open(Prefs.homepage(ctx))
        } else if (selectedId == id) {
            selectedId = tabs[minOf(idx, tabs.size - 1)].id
        }
    }

    fun canUndoClose(): Boolean = closedUrls.isNotEmpty()

    fun undoClose() {
        closedUrls.removeLastOrNull()?.let { open(it) }
    }
}
