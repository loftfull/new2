package com.inspira.app.recovery

import android.content.Intent
import java.net.URI

internal enum class MediaDownloader(val label: String, val packageName: String, val repository: String) {
    INSTADOWNLOAD("InstaDownload", "com.vakarux.instadownload", "Orang-Studio/InstaDownload"),
    SEAL("Seal", "com.junkfood.seal", "JunkFood02/Seal"),
    YTDLNIS("YTDLnis", "com.deniscerri.ytdl", "deniscerri/ytdlnis");

    fun intentFor(url: String): Intent? {
        val mediaUrl = externalMediaUrl(url) ?: return null
        if (this == INSTADOWNLOAD && instagramPostIdentity(mediaUrl) == null) return null
        return Intent(Intent.ACTION_SEND).setType("text/plain").setPackage(packageName)
            .putExtra(Intent.EXTRA_TEXT, mediaUrl)
    }
}

internal fun supportsExternalMedia(url: String): Boolean = externalMediaUrl(url) != null

private fun externalMediaUrl(url: String): String? {
    val uri = runCatching { URI(url) }.getOrNull() ?: return null
    if (uri.scheme?.lowercase() !in setOf("https", "http") || uri.userInfo != null ||
        uri.port !in setOf(-1, 80, 443)) return null
    instagramPostIdentity(url)?.let { (route, code) -> return "https://www.instagram.com/$route/$code/" }
    vkWallPost(url)?.let { return vkPostUrl(it) }
    publicVkVideoUrl(url)?.let { return it }
    return youtubeVideoId(url)?.let { "https://www.youtube.com/watch?v=$it" }
}
