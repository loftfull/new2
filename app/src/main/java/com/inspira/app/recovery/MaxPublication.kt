package com.inspira.app.recovery

import org.jsoup.nodes.Document
import org.json.JSONObject
import java.net.URI
import java.util.Locale

private val messagePath = Regex("/c/-?[0-9]{1,20}/[A-Za-z0-9_-]{1,160}/?")

internal fun maxMessagePath(url: String): String? {
    val parsed = runCatching { URI(url.trim()) }.getOrNull() ?: return null
    if (parsed.host?.lowercase(Locale.ROOT) !in setOf("max.ru", "www.max.ru", "web.max.ru") ||
        parsed.scheme?.lowercase(Locale.ROOT) !in setOf("http", "https") ||
        parsed.userInfo != null || parsed.port !in setOf(-1, 80, 443)) return null
    return parsed.rawPath?.takeIf(messagePath::matches)?.trimEnd('/')
}

internal fun isMaxMessageShell(document: Document): Boolean =
    document.selectFirst("h1")?.text()?.replace(' ', ' ')?.trim().equals("Сообщение в MAX", ignoreCase = true) ||
        document.select("a[href]").any { link ->
            val target = runCatching { URI(link.absUrl("href")) }.getOrNull()
            target?.host == "web.max.ru" && target.path.startsWith("/c/")
        }

internal fun LibraryEntry.isMaxServiceCover(asset: JSONObject): Boolean {
    if (maxMessagePath(url) == null) return false
    val origin = runCatching { URI(asset.text("originUrl")) }.getOrNull() ?: return false
    return origin.host.orEmpty().lowercase(Locale.ROOT).removePrefix("www.") in setOf("max.ru", "web.max.ru") &&
        origin.path == "/s/img/og-logo.png"
}
