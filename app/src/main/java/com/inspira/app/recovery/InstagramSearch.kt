package com.inspira.app.recovery

import java.net.URI
import java.net.URLEncoder

internal enum class InstagramSearchKind { KEYWORDS, HASHTAG, PUBLIC_INDEX, PUBLICATION }
internal data class InstagramSearchAction(val kind: InstagramSearchKind, val url: String, val term: String)

/** Destinations only: no network requests, indexing or implied Instagram search results. */
internal fun instagramSearchActions(raw: String): List<InstagramSearchAction> {
    val value = raw.trim().replace(Regex("\\s+"), " ").take(256)
    if (value.isBlank()) return emptyList()
    // Never forward a pasted URL, credential or private URI as an external search phrase.
    val uri = runCatching { URI(value) }.getOrNull()
    if (uri?.scheme != null || value.contains("://")) {
        if (uri == null || uri.scheme !in setOf("https", "http") || uri.userInfo != null ||
            uri.port !in setOf(-1, 80, 443)) return emptyList()
        val identity = instagramPostIdentity(value) ?: return emptyList()
        return listOf(InstagramSearchAction(InstagramSearchKind.PUBLICATION,
            "https://www.instagram.com/${identity.first}/${identity.second}/", value))
    }
    val term = value.removePrefix("#").trim()
    if (term.isBlank() || term.all { it == '#' }) return emptyList()
    fun encoded(text: String) = URLEncoder.encode(text, "UTF-8").replace("+", "%20")
    val keywords = InstagramSearchAction(InstagramSearchKind.KEYWORDS,
        "https://www.instagram.com/explore/search/keyword/?q=${encoded(term)}", term)
    val hashtag = term.takeIf { it.matches(Regex("[\\p{L}\\p{M}\\p{N}_]+")) }?.let {
        InstagramSearchAction(InstagramSearchKind.HASHTAG,
            "https://www.instagram.com/explore/tags/${encoded(it)}/", it)
    }
    val phrase = term.replace('"', ' ').replace(Regex("\\s+"), " ").trim()
    val indexed = InstagramSearchAction(InstagramSearchKind.PUBLIC_INDEX,
        "https://www.google.com/search?q=${encoded("(site:instagram.com/p/ OR site:instagram.com/reel/) \"$phrase\"")}", phrase)
    return (if (value.startsWith('#')) listOfNotNull(hashtag, keywords) else listOfNotNull(keywords, hashtag)) + indexed
}
