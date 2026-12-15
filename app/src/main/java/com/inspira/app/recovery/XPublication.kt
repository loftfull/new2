package com.inspira.app.recovery

import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.parser.Parser
import java.net.URI
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.floor

internal fun xPostId(url: String): String? {
    val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return null
    if (uri.scheme?.lowercase(Locale.ROOT) !in setOf("http", "https") ||
        !xHost(uri.host) || uri.userInfo != null || uri.port !in setOf(-1, 80, 443)) return null
    return xPostPath.matchEntire(uri.rawPath.orEmpty())?.groupValues?.get(1)
}

internal fun xHost(host: String?): Boolean =
    host?.lowercase(Locale.ROOT)?.removePrefix("www.")?.removePrefix("mobile.")?.removePrefix("m.") in
        setOf("x.com", "twitter.com")

private val xPostPath = Regex("""/(?:[A-Za-z0-9_]{1,15}/status(?:es)?|i/web/status)/([1-9][0-9]{0,19})(?:/(?:photo|video)/[1-9][0-9]*)?/?""")

internal fun xCanonicalPost(id: String) = "https://x.com/i/status/$id"

/** The public widget derives its request parameter from the post ID as a base-36 JS number. */
internal fun xWidgetToken(id: String): String {
    val number = id.toDouble() / 1e15 * Math.PI
    val whole = floor(number).toLong()
    var fraction = number - whole
    var tolerance = Math.ulp(number) / 2
    val digits = mutableListOf<Int>()
    while (fraction > tolerance) {
        fraction *= 36
        tolerance *= 36
        digits += fraction.toInt()
        fraction -= digits.last()
        if (fraction > .5 && fraction + tolerance >= 1) {
            while (digits.lastOrNull() == 35) digits.removeAt(digits.lastIndex)
            if (digits.isEmpty()) return (whole + 1).toString(36).replace("0", "")
            digits[digits.lastIndex]++
            break
        }
    }
    return (whole.toString(36) + digits.joinToString("") { it.toString(36) }).replace("0", "")
}

private fun xCdnUrl(url: String, host: String, pathPrefix: String? = null): Boolean =
    runCatching {
        val uri = URI(url)
        uri.scheme == "https" && uri.host == host && uri.userInfo == null && uri.port in setOf(-1, 443) &&
            (pathPrefix == null || uri.rawPath.orEmpty().startsWith(pathPrefix))
    }.getOrDefault(false)

internal fun xPhotoUrl(url: String): Boolean = xCdnUrl(url, "pbs.twimg.com")
internal fun xVideoUrl(url: String): Boolean = xCdnUrl(url, "video.twimg.com") && isDirectVideoUrl(url)

internal data class XPostResponse(val bytes: ByteArray, val page: ExtractedPage)

internal fun fetchXPost(id: String, onFailure: (Exception) -> Unit): XPostResponse? {
    fun fetch(url: String, allow: (String) -> Boolean, parse: (JSONObject) -> ExtractedPage?): XPostResponse? =
        try {
            val (bytes, mime) = PublicHttp.fetch(url, 512L * 1024, allow)
            if (!mime.substringBefore(';').equals("application/json", true)) null
            else parse(JSONObject(bytes.toString(Charsets.UTF_8)))?.let { XPostResponse(bytes, it) }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { onFailure(e); null }

    val widget = "https://cdn.syndication.twimg.com/tweet-result?id=$id&lang=en&token=${xWidgetToken(id)}"
    fetch(widget, { xCdnUrl(it, "cdn.syndication.twimg.com", "/tweet-result") }) { parseXWidget(it, id) }?.let { return it }

    val embed = "https://publish.x.com/oembed?url=${URLEncoder.encode(xCanonicalPost(id), "UTF-8")}&omit_script=true&dnt=true&hide_thread=true"
    return fetch(embed, {
        xCdnUrl(it, "publish.x.com", "/oembed") || xCdnUrl(it, "publish.twitter.com", "/oembed")
    }) { parseXEmbed(it, id) }
}

internal fun parseXWidget(post: JSONObject, id: String): ExtractedPage? {
    if (post.text("id_str") != id || post.optJSONObject("tombstone") != null) return null
    val user = post.optJSONObject("user") ?: return null
    val handle = user.text("screen_name")
    val url = if (handle.matches(Regex("[A-Za-z0-9_]{1,15}"))) "https://x.com/$handle/status/$id" else xCanonicalPost(id)
    val longPost = post.optJSONObject("note_tweet")
    val raw = longPost?.text("text").orEmpty().ifBlank { post.text("full_text").ifBlank { post.text("text") } }
    val entities = longPost?.optJSONObject("entity_set") ?: post.optJSONObject("entities")
    val blocks = JSONArray()
    val text = xTextBlock(raw, entities, blocks)
    val media = post.optJSONArray("mediaDetails")?.objects().orEmpty()
    val photos = post.optJSONArray("photos")?.objects().orEmpty()
    val video = post.optJSONObject("video")
    var expected = 0
    var cover: String? = null
    val seenImages = hashSetOf<String>()
    fun addImage(url: String, alt: String) {
        if (!xPhotoUrl(url) || !seenImages.add(url.substringBefore('?'))) return
        val original = if ('?' !in url) "$url?name=orig" else url
        blocks.put(imageBlock(original, listOf(url).filter { it != original }).put("caption", alt))
        if (cover == null) cover = original
    }
    fun addVideo(variants: List<JSONObject>, poster: String) {
        val mp4 = variants.filter { it.text("content_type").ifBlank { it.text("type") } == "video/mp4" }
            .sortedByDescending { it.optLong("bitrate") }
            .map { it.text("url").ifBlank { it.text("src") } }.filter(::xVideoUrl).distinct()
        if (cover == null) cover = poster.takeIf(::xPhotoUrl)
        if (mp4.isNotEmpty()) blocks.put(videoBlock("VIDEO", mp4.first())
            .put("alternateVideoUrls", JSONArray(mp4.drop(1))))
    }
    if (media.isNotEmpty()) {
        for (item in media.take(4)) {
            val still = item.text("media_url_https")
            when (item.text("type")) {
                "photo" -> { expected++; addImage(still, item.text("ext_alt_text")) }
                "video", "animated_gif" -> {
                    expected++
                    val variants = item.optJSONObject("video_info")?.optJSONArray("variants")?.objects().orEmpty()
                    val alternate = video?.takeIf { it.text("poster").substringBefore('?') == still.substringBefore('?') && still.isNotBlank() }
                    addVideo(variants.ifEmpty { alternate?.optJSONArray("variants")?.objects().orEmpty() }, still)
                }
            }
        }
    } else {
        for (item in photos.take(4)) {
            expected++
            addImage(item.text("url"), item.text("altText"))
        }
        if (video != null) {
            expected++
            addVideo(video.optJSONArray("variants")?.objects().orEmpty(), video.text("poster"))
        }
    }
    if (expected == 0 && entities?.optJSONArray("media")?.length()?.let { it > 0 } == true) expected = 1
    val quote = post.optJSONObject("quoted_tweet")
    val quotedId = quote?.text("id_str")?.takeIf { it.matches(Regex("[1-9][0-9]{0,19}")) }
    if (quotedId != null && quotedId != id) {
        blocks.put(JSONObject().put("kind", "LINK").put("label", "Цитируемая публикация")
            .put("linkUrl", xCanonicalPost(quotedId)))
    }
    if (text.isBlank() && expected == 0 && quotedId == null) return null
    val tags = entities?.optJSONArray("hashtags")?.objects().orEmpty().map { it.text("text") }
    return xPage(url, text, user.text("name").ifBlank { handle }, post.text("created_at"), blocks, cover, expected, tags)
}

private fun xTextBlock(raw: String, entities: JSONObject?, blocks: JSONArray): String {
    val hidden = entities?.optJSONArray("media")?.objects().orEmpty().map { it.text("url") }.toSet()
    val urls = entities?.optJSONArray("urls")?.objects().orEmpty().associateBy { it.text("url") }
    val clean = raw.take(100_000).trim()
    val runs = JSONArray()
    var position = 0
    for (match in Regex("""https://t\.co/[A-Za-z0-9]+""").findAll(clean)) {
        val start = match.range.first
        if (start > position) runs.put(JSONObject().put("text", Parser.unescapeEntities(clean.substring(position, start), false)))
        if (match.value !in hidden) {
            val link = urls[match.value]
            val target = link?.text("expanded_url")?.takeIf(::xReaderLink) ?: match.value
            runs.put(JSONObject().put("text", link?.text("display_url")?.ifBlank { target } ?: target).put("href", target))
        }
        position = match.range.last + 1
    }
    if (position < clean.length) runs.put(JSONObject().put("text", Parser.unescapeEntities(clean.substring(position), false)))
    val block = JSONObject().put("kind", "PARAGRAPH").put("runs", runs)
    val text = block.readerBlockText().trim()
    if (text.isNotBlank()) blocks.put(block)
    return text
}

internal fun parseXEmbed(response: JSONObject, id: String): ExtractedPage? {
    val quote = Jsoup.parseBodyFragment(response.text("html")).selectFirst("blockquote.twitter-tweet") ?: return null
    val permalink = quote.children().lastOrNull { it.tagName() == "a" && it.hasAttr("href") } ?: return null
    val resolved = permalink.attr("href")
    if (xPostId(resolved) != id) return null
    val runs = JSONArray()
    var media = false
    fun visit(node: Node, link: String? = null) {
        when (node) {
            is TextNode -> runs.put(JSONObject().put("text", node.wholeText).put("href", link))
            is Element -> when {
                node.tagName() == "br" -> runs.put(JSONObject().put("text", "\n"))
                node.tagName() == "a" && node.text().matches(Regex("""pic\.(?:twitter|x)\.com/\S+""")) -> { media = true }
                else -> {
                    val href = if (node.tagName() == "a") node.attr("href").takeIf(::xReaderLink) else link
                    node.childNodes().forEach { visit(it, href) }
                }
            }
        }
    }
    val paragraph = quote.selectFirst("p") ?: return null
    visit(paragraph)
    val block = JSONObject().put("kind", "PARAGRAPH").put("runs", runs)
    val text = block.readerBlockText().trim()
    if (text.isBlank() && !media) return null
    val date = permalink.text()
    val published = runCatching {
        java.time.LocalDate.parse(date, java.time.format.DateTimeFormatter.ofPattern("MMMM d, uuuu", Locale.ENGLISH)).toString()
    }.getOrDefault("")
    return xPage(resolved, text, response.text("author_name"), published, JSONArray().put(block), null, if (media) 1 else 0)
}

private fun xReaderLink(url: String): Boolean = runCatching {
    val uri = URI(url)
    uri.scheme in setOf("http", "https") && uri.host != null && uri.userInfo == null
}.getOrDefault(false)

private fun xPage(url: String, text: String, author: String, published: String, blocks: JSONArray,
    cover: String?, expected: Int, tags: List<String> = emptyList()): ExtractedPage {
    val first = text.lineSequence().firstOrNull()?.trim().orEmpty()
    val title = when {
        first.isBlank() -> author.ifBlank { "Публикация X" }
        first.length > 110 -> first.take(110).substringBeforeLast(' ', first.take(110)) + "…"
        first == text && author.isNotBlank() -> author
        else -> first
    }
    return ExtractedPage(title, text, blocks, text, cover, url, tags = tags, author = author,
        publishedAt = published, xExpectedAssets = expected)
}
