package com.inspira.app.recovery

import java.net.URI
import java.util.Locale

private val instagramHandle = Regex("[A-Za-z0-9._]{1,30}")
private val xHandle = Regex("[A-Za-z0-9_]{1,15}")
private val telegramHandle = Regex("[A-Za-z][A-Za-z0-9_]{3,31}")
private val youtubeChannel = Regex("(?:channel/UC[A-Za-z0-9_-]{22}|(?:c|user)/[^/]+|@[^/]+)")
private val instagramReserved = setOf("about", "accounts", "developer", "direct", "explore", "p", "reel", "reels", "stories", "tv", "web")
private val xReserved = setOf("home", "i", "intent", "search", "settings", "share")

internal fun instagramProfileForHandle(value: String): String? = value.trim().removePrefix("@").let { handle ->
    handle.takeIf { instagramHandle.matches(it) && it.any(Char::isLetterOrDigit) && it.lowercase(Locale.ROOT) !in instagramReserved }
        ?.let { "https://www.instagram.com/$it/" }
}

/** Only accept public HTTPS links of the actual source platform for known social networks. */
internal fun normalizeAuthorProfile(value: String, source: String): String? {
    val address = runCatching { URI(value.trim()) }.getOrNull() ?: return null
    if (address.scheme != "https" || address.userInfo != null || address.port !in setOf(-1, 443)) return null
    val host = address.host?.lowercase(Locale.ROOT)?.removePrefix("www.") ?: return null
    val path = address.rawPath.orEmpty().trim('/')
    return when (source) {
        "Instagram" -> if (host == "instagram.com" && '/' !in path) instagramProfileForHandle(path) else null
        "YouTube" -> if (host in setOf("youtube.com", "m.youtube.com") && youtubeChannel.matches(path))
            "https://www.youtube.com/$path" else null
        "X" -> if (xHost(host) && xHandle.matches(path) && path.lowercase(Locale.ROOT) !in xReserved)
            "https://x.com/$path" else null
        "Telegram" -> if (telegramLinkHost(host) && telegramHandle.matches(path)) "https://t.me/$path" else null
        else -> if (host.contains('.') && !host.matches(Regex("[0-9.]+")))
            URI("https", null, address.host, -1, address.path, null, null).toASCIIString() else null
    }
}

internal fun authorProfileFromPost(url: String, source: String): String? {
    val address = runCatching { URI(url) }.getOrNull() ?: return null
    val host = address.host.orEmpty()
    val parts = address.path.orEmpty().trim('/').split('/')
    return when (source) {
        "X" -> if (xHost(host) && xPostId(url) != null && parts.getOrNull(1) == "status")
            normalizeAuthorProfile("https://x.com/${parts[0]}", source) else null
        "Telegram" -> if (telegramLinkHost(host) && publicTelegramEmbedUrl(url) != null) {
            val channel = if (parts.firstOrNull() == "s") parts.getOrNull(1) else parts.firstOrNull()
            channel?.let { normalizeAuthorProfile("https://t.me/$it", source) }
        } else null
        else -> null
    }
}

internal fun LibraryEntry.authorProfileUrl(publicationUrl: String = url): String? {
    val platform = sourceName(publicationUrl)
    val profile = sequenceOf(web, json.optJSONObject("publication"), json.optJSONObject("externalPublication"),
        json.optJSONObject("recoveryPreviewMetadata"), json.optJSONObject("recoveryPartOrigin"))
        .mapNotNull { it?.text("authorUrl")?.let { value -> normalizeAuthorProfile(value, platform) } }
        .firstOrNull { it.trimEnd('/') != publicationUrl.substringBefore('?').trimEnd('/') }
    return profile ?: authorProfileFromPost(publicationUrl, platform)
}
