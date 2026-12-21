package com.inspira.app.recovery

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.net.URI

internal data class InstagramPublicMedia(
    val author: String,
    val caption: String,
    val kind: String,
    val count: Int,
    val assets: List<InstagramAsset>,
    val permalinkRoute: String = "",
    val restricted: Boolean = false,
    val authorUrl: String = "",
)

internal data class InstagramAsset(val kind: String, val url: String, val alternates: List<String> = emptyList())

private val embedContextJson = Regex(""""contextJSON"\s*:\s*("(?:[^"\\]++|\\.)*+")""")

internal fun restrictedInstagramMedia(permalinkRoute: String = "") =
    InstagramPublicMedia("", "", "", 0, emptyList(), permalinkRoute, restricted = true)

internal fun isInstagramAccessUrl(url: String): Boolean {
    val uri = runCatching { URI(url) }.getOrNull() ?: return false
    return uri.host?.lowercase() in setOf("www.instagram.com", "instagram.com", "m.instagram.com") &&
        uri.userInfo == null && uri.scheme == "https" && uri.port in setOf(-1, 443) &&
        uri.path.orEmpty().let { it == "/accounts/login" || it.startsWith("/accounts/login/") || it.startsWith("/challenge/") }
}

internal fun instagramAccessNotice(document: Document, url: String): String {
    if (isInstagramAccessUrl(url)) return INSTAGRAM_ACCESS_REQUIRED
    if (document.selectFirst("meta[property=og:url], article") != null) return ""
    val notice = document.body().text()
    val explicitRestriction = listOf("This profile is private", "This account is private",
        "Это закрытый профиль", "Это закрытый аккаунт").any { notice.contains(it, ignoreCase = true) }
    return if (explicitRestriction) INSTAGRAM_ACCESS_REQUIRED else ""
}

internal fun instagramEmbedMedia(html: String, url: String, requestedUrl: String): InstagramPublicMedia? {
    val identity = instagramPostIdentity(requestedUrl) ?: return null
    val document = Jsoup.parse(html, url)
    if (instagramAccessNotice(document, url).isNotEmpty()) return restrictedInstagramMedia()
    val embed = document.select(".Embed[data-permalink]").singleOrNull() ?: return null
    val permalink = instagramPostIdentity(embed.absUrl("data-permalink")) ?: return null
    if (permalink.second != identity.second) return null
    val type = embed.attr("data-media-type")
    fun visibleImageFallback(): InstagramPublicMedia? {
        if (type != "GraphImage") return null
        val image = embed.selectFirst("img.EmbeddedMediaImage") ?: return null
        // Instagram may encode a JPEG rendition in a CDN address ending in .heic.
        // The downloader verifies the response format and image bounds.
        val src = image.absUrl("src").takeIf(::isInstagramMediaUrl)
        val candidates = articleImageUrls(image, image) { base, value ->
            value.takeIf(String::isNotBlank)?.let {
                runCatching { URI(base).resolve(it.trim()).toString() }.getOrNull()
            }?.takeIf(::isInstagramMediaUrl)
        }
        // The public embed sometimes pairs its main src with a single 150w thumbnail.
        val declaredWidth = image.attr("srcset").trim().substringAfterLast(' ').removeSuffix("w").toIntOrNull()
        val onlyThumbnail = ',' !in image.attr("srcset") && declaredWidth != null && declaredWidth in 1..150
        val urls = if (onlyThumbnail) (listOfNotNull(src) + candidates).distinct() else candidates
        val original = urls.firstOrNull() ?: return null
        val caption = embed.selectFirst(".Caption")?.clone()?.also {
            it.select(".CaptionUsername, .CaptionComments").remove()
        }?.wholeText()?.trim().orEmpty().take(32_000)
        val author = embed.selectFirst(".UsernameText")?.text().orEmpty().take(200)
        val profile = embed.selectFirst(".Username a[href], a.Username[href], a.HeaderLink[href]")?.absUrl("href")
            ?.let { normalizeAuthorProfile(it, "Instagram") }
        return InstagramPublicMedia(author, caption, "PHOTO", 1,
            listOf(InstagramAsset("IMAGE", original, urls.drop(1).take(8))), permalink.first, authorUrl = profile.orEmpty())
    }
    val context = document.select("script").asSequence()
        .map { it.data() }
        .filter { "PolarisEmbedSimple" in it }
        .flatMap { embedContextJson.findAll(it) }
        .mapNotNull { match ->
            runCatching {
                val json = JSONTokener(match.groupValues[1]).nextValue() as String
                JSONObject(json.takeIf(::boundedInstagramJson) ?: return@runCatching null)
            }.getOrNull()
        }.singleOrNull() ?: return visibleImageFallback()
    val identityData = context.optJSONObject("context") ?: return null
    if (identityData.text("shortcode") != identity.second) return null
    if (identityData.optBoolean("copyright_blocked")) {
        return restrictedInstagramMedia(permalink.first)
    }
    val media = context.optJSONObject("gql_data")?.optJSONObject("shortcode_media") ?: return null
    if (media.text("shortcode") != identity.second || media.text("__typename") != type ||
        media.optJSONObject("owner")?.optBoolean("is_private") == true) return null
    val caption = media.optJSONObject("edge_media_to_caption")?.optJSONArray("edges")
        ?.optJSONObject(0)?.optJSONObject("node")?.text("text").orEmpty().trim().take(32_000)
    val owner = media.optJSONObject("owner")
    val author = owner?.text("full_name").orEmpty().ifBlank { owner?.text("username").orEmpty() }.take(200)
    val result = when (type) {
        "GraphImage" -> embedAsset(media)?.let { InstagramPublicMedia(author, caption, "PHOTO", 1, listOf(it), permalink.first) }
            ?: visibleImageFallback()?.copy(author = author, caption = caption)
        "GraphVideo" -> InstagramPublicMedia(author, caption, "VIDEO", 1, listOfNotNull(embedAsset(media)))
        "GraphSidecar" -> {
            val slides = media.optJSONObject("edge_sidecar_to_children")?.optJSONArray("edges") ?: return null
            InstagramPublicMedia(author, caption, "CAROUSEL", slides.length(),
                slides.objects().take(24).mapNotNull { it.optJSONObject("node")?.let(::embedAsset) }, permalink.first)
        }
        else -> null
    }
    return result?.copy(authorUrl = instagramProfileForHandle(owner?.text("username").orEmpty()) ?: result.authorUrl)
}

private fun embedAsset(media: JSONObject): InstagramAsset? {
    if (media.optBoolean("is_video") || media.text("__typename") == "GraphVideo") {
        return media.text("video_url").takeIf(::isInstagramMediaUrl)?.let { InstagramAsset("VIDEO", it) }
    }
    val urls = instagramImageUrls(media)
    return urls.firstOrNull()?.let { InstagramAsset("IMAGE", it, urls.drop(1).take(8)) }
}

/** Prefer the largest declared original aspect, retaining smaller/CDN fallbacks verbatim. */
private fun instagramImageUrls(media: JSONObject): List<String> {
    val dimensions = media.optJSONObject("dimensions")
    val originalWidth = media.optInt("original_width").takeIf { it > 0 } ?: dimensions?.optInt("width") ?: 0
    val originalHeight = media.optInt("original_height").takeIf { it > 0 } ?: dimensions?.optInt("height") ?: 0
    data class Candidate(val url: String, val width: Int, val height: Int) {
        val area get() = width.coerceIn(0, 20_000).toLong() * height.coerceIn(0, 20_000)
        val originalAspect get() = if (originalWidth <= 0 || originalHeight <= 0) true
            else width > 0 && height > 0 && kotlin.math.abs(width.toDouble() / height / (originalWidth.toDouble() / originalHeight) - 1) <= .03
    }
    val versions = media.optJSONObject("image_versions2")?.optJSONArray("candidates")?.objects().orEmpty().take(256)
        .map { Candidate(it.text("url"), it.optInt("width"), it.optInt("height")) }
    val resources = media.optJSONArray("display_resources")?.objects().orEmpty().take(256)
        .map { Candidate(it.text("src"), it.optInt("config_width"), it.optInt("config_height")) }
    val display = media.text("display_url").takeIf(::isInstagramMediaUrl)?.let {
        Candidate(it, originalWidth, originalHeight)
    }
    return (versions + resources + listOfNotNull(display)).filter { isInstagramMediaUrl(it.url) }
        .sortedWith(compareByDescending<Candidate> { it.originalAspect }.thenByDescending { it.area })
        .map { it.url }.distinct()
}

/** Read structured media already exposed by the public HTML for this shortcode. */
internal fun instagramPublicMedia(document: Document, shortcode: String): InstagramPublicMedia? {
    val matches = mutableListOf<JSONObject>()
    for (script in document.select("script[type=application/json]")) {
        val json = script.data()
        if ("xig_polaris_media" !in json || !boundedInstagramJson(json)) continue
        val root = runCatching { JSONTokener(json).nextValue() }.getOrNull() ?: continue
        val pending = ArrayDeque<Any>()
        pending.add(root)
        var inspected = 0
        while (pending.isNotEmpty() && inspected++ < 10_000) {
            when (val value = pending.removeLast()) {
                is JSONObject -> {
                    value.optJSONObject("xig_polaris_media")?.let { data ->
                        val media = if (data.has("if_not_gated_logged_out"))
                            data.optJSONObject("if_not_gated_logged_out") else data
                        if (media != null && media.text("code") == shortcode &&
                            data.text("code").ifBlank { shortcode } == shortcode &&
                            media.optInt("media_type") in setOf(1, 2, 8) &&
                            data.optJSONObject("user")?.optBoolean("is_private") != true) {
                            matches.add(media)
                        }
                    }
                    value.keys().forEach { key ->
                        val child = value.opt(key)
                        if (child is JSONObject || child is JSONArray) pending.add(child)
                    }
                }
                is JSONArray -> (0 until value.length()).forEach { index ->
                    val child = value.opt(index)
                    if (child is JSONObject || child is JSONArray) pending.add(child)
                }
            }
        }
    }
    val media = matches.distinctBy(JSONObject::toString).singleOrNull() ?: return null
    val owner = media.optJSONObject("user")
    if (owner?.optBoolean("is_private") == true || media.optBoolean("is_private")) return null
    val type = media.optInt("media_type")
    val children = media.optJSONArray("carousel_media")
    val kind = when (type) {
        1 -> "PHOTO"
        2 -> "VIDEO"
        else -> "CAROUSEL"
    }
    val count = if (type == 8) maxOf(children?.length() ?: 0, media.optInt("carousel_media_count"), 2) else 1
    val assets = if (type == 8) children?.objects().orEmpty().take(24).mapNotNull(::instagramAsset)
        else listOfNotNull(instagramAsset(media))
    return InstagramPublicMedia(
        owner?.text("full_name").orEmpty().ifBlank { owner?.text("username").orEmpty() }.take(200),
        media.optJSONObject("caption")?.text("text").orEmpty().trim().take(32_000),
        kind,
        count,
        assets,
        authorUrl = instagramProfileForHandle(owner?.text("username").orEmpty()).orEmpty(),
    )
}

private fun instagramAsset(media: JSONObject): InstagramAsset? {
    if (media.optInt("media_type") == 1) {
        val urls = instagramImageUrls(media)
        return urls.firstOrNull()?.let { InstagramAsset("IMAGE", it, urls.drop(1).take(8)) }
    }
    if (media.optInt("media_type") != 2) return null
    val urls = media.optJSONArray("video_versions")?.objects().orEmpty().take(256)
        .filter { isInstagramMediaUrl(it.text("url")) }
        .sortedByDescending { it.optInt("width").coerceIn(0, 20_000).toLong() * it.optInt("height").coerceIn(0, 20_000) }
        .map { it.text("url") }.distinct()
    return urls.firstOrNull()?.let { InstagramAsset("VIDEO", it, urls.drop(1).take(4)) }
}

internal fun isInstagramMediaUrl(url: String): Boolean {
    val address = runCatching { URI(url) }.getOrNull() ?: return false
    val host = address.host.orEmpty().lowercase()
    return address.scheme == "https" && address.userInfo == null && address.port in setOf(-1, 443) &&
        listOf("cdninstagram.com", "fbcdn.net").any { host == it || host.endsWith(".$it") }
}

private fun boundedInstagramJson(json: String): Boolean {
    var depth = 0
    var quoted = false
    var escaped = false
    for (char in json) {
        when {
            escaped -> escaped = false
            quoted && char == '\\' -> escaped = true
            char == '"' -> quoted = !quoted
            !quoted && (char == '[' || char == '{') -> if (++depth > 64) return false
            !quoted && (char == ']' || char == '}') -> if (--depth < 0) return false
        }
    }
    return depth == 0 && !quoted
}
