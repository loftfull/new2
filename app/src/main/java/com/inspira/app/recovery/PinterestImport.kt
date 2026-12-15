package com.inspira.app.recovery

import java.net.URI
import java.net.URLDecoder
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.nodes.Document

internal fun pinterestPinId(url: String): String? {
    val uri = runCatching { URI(url) }.getOrNull() ?: return null
    val host = uri.host?.lowercase().orEmpty()
    if (host !in setOf("pinterest.com", "pinterest.ru", "www.pinterest.ru") && !host.endsWith(".pinterest.com")) return null
    return Regex("^/pin/(\\d+)(?:/|$)").find(uri.path.orEmpty())?.groupValues?.get(1)
}

private fun pinterestImage(url: String): Boolean =
    runCatching { URI(url) }.getOrNull()?.let {
        it.scheme == "https" && it.host == "i.pinimg.com" && it.userInfo == null && it.port in setOf(-1, 443)
    } == true

internal fun pinterestCarousel(document: Document, resolved: String): ExtractedPage? {
    val id = pinterestPinId(resolved) ?: return null
    val pin = document.select("script[data-relay-completed-request]").firstNotNullOfOrNull { script ->
        val payload = script.data().trim()
        val prefix = "window.__PWS_RELAY_REGISTER_COMPLETED_REQUEST__(\""
        if (!payload.startsWith(prefix) || !payload.endsWith(");")) return@firstNotNullOfOrNull null
        val metadata = payload.removePrefix(prefix).substringBefore('"')
        val data = runCatching {
            val variables = JSONObject(URLDecoder.decode(metadata, "UTF-8")).optJSONObject("variables")
            if (variables?.text("pinId") != id) return@runCatching null
            JSONObject(payload.substringAfter("\",").trim().removeSuffix(");")).optJSONObject("data")
                ?.optJSONObject("v3GetPinQueryv2")?.optJSONObject("data")
        }.getOrNull()
        data?.takeIf {
            val relayId = android.util.Base64.encodeToString("Pin:$id".toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP)
            (it.text("entityId") == id || it.text("id") == relayId) &&
            it.optJSONObject("carouselData")?.optJSONArray("carouselSlots")?.length()?.let { count -> count > 1 } == true
        }
    } ?: return null
    val slots = pin.getJSONObject("carouselData").getJSONArray("carouselSlots")
    val blocks = JSONArray()
    for (slot in slots.objects().take(24)) {
        val urls = listOf("images_orig", "images_1200x", "images_736x", "images_564x", "images_474x")
            .mapNotNull { slot.optJSONObject(it)?.text("url")?.takeIf(::pinterestImage) }.distinct()
        if (urls.isNotEmpty()) blocks.put(JSONObject().put("kind", "IMAGE").put("imageOriginUrl", urls.first())
            .put("alternateImageUrls", JSONArray(urls.drop(1))))
    }
    return ExtractedPage(pin.text("title").ifBlank { document.selectFirst("meta[property=og:title]")?.attr("content").orEmpty() },
        pin.text("description"), blocks, "", null, resolved, pinterestExpectedAssets = slots.length())
}
