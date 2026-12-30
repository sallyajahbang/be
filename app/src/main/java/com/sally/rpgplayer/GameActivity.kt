package com.sally.rpgplayer

import android.app.Activity
import android.os.Bundle
import android.view.*
import android.webkit.*
import android.widget.*
import java.io.File

class GameActivity : Activity() {
  private lateinit var web: WebView
  private lateinit var logView: TextView
  private val errors = mutableListOf<String>()

  private fun report(msg: String) = runOnUiThread {
    if (msg.contains("favicon") || msg.contains("unload is not allowed") || msg in errors) return@runOnUiThread
    errors.add(msg)
    logView.text = errors.takeLast(6).joinToString("\n")
    logView.visibility = View.VISIBLE
  }

  override fun onCreate(b: Bundle?) {
    super.onCreate(b)
    val html = File(intent.getStringExtra("html") ?: return finish())
    val root = html.parentFile!!.canonicalFile
    // one origin per game, so saves (localStorage) never collide
    val host = "g" + Integer.toHexString(root.path.hashCode()) + ".game.local"
    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    @Suppress("DEPRECATION")
    window.decorView.systemUiVisibility = 0x1706 // immersive fullscreen

    web = WebView(this)
    web.settings.apply {
      javaScriptEnabled = true
      domStorageEnabled = true
      mediaPlaybackRequiresUserGesture = false
      // desktop UA makes MV ask for .ogg audio, which PC releases ship
      userAgentString = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) Chrome/120 Safari/537.36"
    }
    logView = TextView(this).apply {
      setTextColor(-1); setBackgroundColor(0xCC000000.toInt()); textSize = 11f
      visibility = View.GONE
      setOnClickListener { visibility = View.GONE }
    }
    web.addJavascriptInterface(Saves(File(root, "save")), "RPGSave")
    web.webChromeClient = object : WebChromeClient() {
      override fun onConsoleMessage(m: ConsoleMessage): Boolean {
        if (m.messageLevel() == ConsoleMessage.MessageLevel.ERROR)
          report(m.message() + " @ " + m.sourceId().substringAfterLast('/') + ":" + m.lineNumber())
        return true
      }
    }
    web.webViewClient = object : WebViewClient() {
      // desktop UA turns MV/MZ stretch off, so force it on once the engine is ready
      override fun onPageFinished(v: WebView, url: String) = v.evaluateJavascript(
        "(function(){var t=setInterval(function(){var g=window.Graphics;" +
        "if(!g||!g._canvas)return;clearInterval(t);g._stretchEnabled=true;" +
        "g._updateAllElements();document.body.style.background='#000'},200)})()", null)
      override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? {
        if (r.url.host != host) return null
        val f = find(root, r.url.path.orEmpty())
          ?: run {
            report("File tidak ada: " + r.url.path)
            return WebResourceResponse("text/plain", null, 404, "Not Found", emptyMap(), "".byteInputStream())
          }
        val ext = f.extension.lowercase()
        val mime = when (ext) {
          "js" -> "application/javascript"
          "json" -> "application/json"
          "wasm" -> "application/wasm"
          else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
        }
        if (f.name.equals(html.name, true) && f.parentFile == root) {
          val page = f.readText().replace("</body>", HOOK + "</body>")
          return WebResourceResponse("text/html", "utf-8", page.byteInputStream())
        }
        return WebResourceResponse(mime, null, f.inputStream())
      }
    }

    val ui = FrameLayout(this)
    ui.addView(web)
    val d = resources.displayMetrics.density
    fun key(label: String, code: Int, gravity: Int, x: Int, y: Int) {
      val btn = ImageButton(this).apply {
        setImageResource(when (code) { 90 -> R.drawable.ic_check; 27 -> R.drawable.ic_close; 16 -> R.drawable.ic_dash; else -> R.drawable.ic_up })
        rotation = when (code) { 39 -> 90f; 40 -> 180f; 37 -> 270f; else -> 0f }
        scaleType = ImageView.ScaleType.FIT_CENTER
        val p = (14 * d).toInt(); setPadding(p, p, p, p)
        background = android.graphics.drawable.GradientDrawable().apply {
          shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(0xFFE91E63.toInt())
        }
        contentDescription = label; alpha = 0.55f; isFocusable = false
      }
      btn.setOnTouchListener { _, e ->
        when (e.actionMasked) {
          MotionEvent.ACTION_DOWN -> send("keydown", code)
          MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> send("keyup", code)
        }
        true
      }
      val lp = FrameLayout.LayoutParams((56 * d).toInt(), (56 * d).toInt(), gravity or Gravity.BOTTOM)
      lp.setMargins((x * d).toInt(), 0, (x * d).toInt(), (y * d).toInt())
      ui.addView(btn, lp)
    }
    key("◀", 37, Gravity.LEFT, 16, 72); key("▶", 39, Gravity.LEFT, 128, 72)
    key("▲", 38, Gravity.LEFT, 72, 128); key("▼", 40, Gravity.LEFT, 72, 16)
    key("OK", 90, Gravity.RIGHT, 24, 72); key("X", 27, Gravity.RIGHT, 88, 16)
    key("⇧", 16, Gravity.RIGHT, 88, 128)
    ui.addView(logView, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
    setContentView(ui)
    web.requestFocus()
    web.loadUrl("https://$host/" + android.net.Uri.encode(html.name))
  }

  private fun send(type: String, code: Int) = web.evaluateJavascript(
    "(function(){var e=new KeyboardEvent('$type',{bubbles:true});" +
    "Object.defineProperty(e,'keyCode',{get:function(){return $code}});document.dispatchEvent(e)})()", null)

  // Windows games often mismatch filename case, so match case-insensitively
  private fun find(root: File, path: String): File? {
    var f = root
    for (part in path.split('/').filter { it.isNotEmpty() }) {
      if (part == "..") return null
      val exact = File(f, part)
      f = if (exact.exists()) exact else f.listFiles()?.firstOrNull { it.name.equals(part, true) } ?: return null
    }
    return f.takeIf { it.isFile }
  }

  override fun onPause() { super.onPause(); web.onPause() }
  override fun onResume() { super.onResume(); web.onResume() }
  override fun onDestroy() { web.destroy(); super.onDestroy() }
}
