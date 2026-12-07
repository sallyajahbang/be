package com.sally.feather

import java.net.URLEncoder

// "google.com" -> https://google.com, teks biasa -> pencarian Google
fun toUrl(input: String): String {
    val text = input.trim()
    return when {
        text.startsWith("http://") || text.startsWith("https://") -> text
        !text.contains(' ') && text.contains('.') -> "https://$text"
        else -> Prefs.SEARCH_BASE + URLEncoder.encode(text, "UTF-8")
    }
}
