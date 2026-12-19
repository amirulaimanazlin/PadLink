package com.padlink.app.net

import java.net.URLEncoder

/**
 * Turns what was typed in the browser remote's address box into an http(s) address:
 * "example.com" → "https://example.com", "cheap flights" → a web search. Null if empty.
 */
fun webAddressFor(typed: String): String? {
    val text = typed.trim()
    if (text.isEmpty()) return null
    val lower = text.lowercase()
    if (lower.startsWith("http://") || lower.startsWith("https://")) return text
    val looksLikeAddress = ' ' !in text && '.' in text && !text.startsWith('.') && !text.endsWith('.') &&
        ':' !in text.substringBefore('/') // "javascript:…", "file:…" become searches
    return if (looksLikeAddress) "https://$text"
    else "https://www.google.com/search?q=" + URLEncoder.encode(text, "UTF-8")
}
