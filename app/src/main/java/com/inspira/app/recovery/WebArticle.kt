package com.inspira.app.recovery

import net.dankito.readability4j.Readability4J
import net.dankito.readability4j.model.ReadabilityOptions
import net.dankito.readability4j.processor.Postprocessor
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URI

private const val ARTICLE_CONTAINERS =
    "[itemprop=articleBody], .article-body, .article-content, .entry-content, .post-content, .story-body, #article-body"
private const val PAGE_CHROME =
    "script, style, nav, footer, form, aside, noscript, [hidden], [aria-hidden=true], " +
        "[role=navigation], [role=banner], [role=complementary], " +
        ".advertisement, .advertisement-container, .ad-slot, .ad-banner, .ad-block, .advertising, " +
        "[data-ad-slot], ins.adsbygoogle, .related-posts, .recommended-posts, .cookie-banner, " +
        ".newsletter-signup, .share-buttons, .comments-section"

private val fallbackExcludedSources = setOf("Instagram", "Telegram", "YouTube", "Файлы")

internal fun readabilityArticleRoot(document: Document, url: String, requestedUrl: String): Element? {
    if (listOf(url, requestedUrl).any { address ->
            val host = URI(address).host.orEmpty().lowercase().removePrefix("www.")
            sourceName(address) in fallbackExcludedSources || host == "pin.it" ||
                host.startsWith("pinterest.") || ".pinterest." in host
        }) return null
    val maxElements = 20_000
    if (document.getAllElements().size > maxElements) return null
    val clean = document.clone()
    clean.select("$PAGE_CHROME, header, dialog, [role=dialog], [role=alertdialog], template, object, embed").remove()
    val content = try {
        Readability4J(url, clean, ReadabilityOptions(maxElemsToParse = maxElements),
            postprocessor = object : Postprocessor() {
                override fun fixRelativeUris(originalDocument: Document, element: Element, articleUri: String) {
                    // Keep URL resolution in Jsoup, including parent paths and non-default ports.
                }
            }).parse().articleContent ?: return null
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        return null
    }
    content.setBaseUri(document.baseUri().ifBlank { url })
    content.select(PAGE_CHROME).remove()
    return content.takeIf { readableWeight(it) >= 240 }
}

internal fun webArticleRoots(document: Document, site: String, preferred: Element?): List<Element> {
    val practicum = document.selectFirst(".lc-page__content").takeIf { site == "practicum.yandex.ru" }
    val roots = if (preferred != null) {
        listOf(preferred)
    } else if (practicum != null) {
        practicum.select(".visibility-actions, .lc-header-lpc__placeholder, .lc-navigation-menu, " +
            ".lc-footer-columns, .lc-share, .lc-button-up, .article-read-also, .lc-picture__thumbnail, " +
            ".article-contributors img, .before-banner, #ai-agents, #ai-for-begginers").remove()
        val sections = practicum.select(".article-block-1, .article-toc-wrap, .article-content, .article-contributors")
        if (practicum.selectFirst(".article-content") != null) sections else listOf(practicum)
    } else {
        document.select(PAGE_CHROME).remove()
        val sections = document.select(ARTICLE_CONTAINERS).filter { section ->
            section.parents().none { it.`is`(ARTICLE_CONTAINERS) } &&
                (section.text().isNotBlank() || section.selectFirst("img, video") != null)
        }
        when {
            sections.isNotEmpty() -> sections
            else -> listOfNotNull(
                document.select("article, [role=main], main").maxByOrNull(::readableWeight)
                    ?: document.select("p, pre, blockquote").asSequence()
                        .filter { it.text().length >= 70 }
                        .take(160)
                        .flatMap { it.parents().asSequence().take(5) }
                        .filter { it.tagName() in setOf("div", "section") && it.childrenSize() >= 2 }
                        .distinct().take(180)
                        .map { it to readableWeight(it) }
                        .filter { (_, weight) -> weight >= 240 }
                        .maxByOrNull { (node, weight) ->
                            val textLength = node.text().length.coerceAtLeast(1)
                            weight.toDouble() * (weight.toDouble() / textLength).coerceAtMost(1.0)
                        }?.first,
            )
        }
    }
    for (root in roots) root.select(PAGE_CHROME).remove()
    return roots
}

private fun readableWeight(element: Element): Int = element.select("p, pre, blockquote").sumOf { paragraph ->
    val textLength = paragraph.text().length
    val links = paragraph.select("a").sumOf { it.text().length }
    (textLength - links).takeIf { it >= 35 } ?: 0
}

internal fun articleStructuredData(document: Document, url: String): JSONObject? {
    val page = runCatching { canonicalUrl(url).trimEnd('/') }.getOrNull() ?: return null
    val articles = mutableListOf<JSONObject>()
    for (script in document.select("script[type=application/ld+json]")) {
        val source = script.data()
        if (source.length > 512 * 1024 || !boundedStructuredData(source)) continue
        val root = runCatching { JSONTokener(source).nextValue() }.getOrNull() ?: continue
        val sets = if (root is JSONArray) root.objects() else listOfNotNull(root as? JSONObject)
        for (data in sets.flatMap { listOf(it) + it.optJSONArray("@graph")?.objects().orEmpty() }) {
            val types = data.optJSONArray("@type")?.strings().orEmpty() + data.text("@type")
            if (types.any {
                    it.substringAfterLast('/').endsWith("Article") ||
                        it.substringAfterLast('/') in setOf("BlogPosting", "LiveBlogPosting", "Report", "TechArticle")
                }) articles += data
        }
    }
    fun JSONObject.address() = text("url").ifBlank {
        optJSONObject("mainEntityOfPage")?.text("@id").orEmpty().ifBlank { text("mainEntityOfPage") }
    }
    val matched = articles.filter {
        val address = it.address()
        address.isNotBlank() && runCatching { canonicalUrl(URI(url).resolve(address).toString()).trimEnd('/') }
            .getOrNull() == page
    }
    return matched.firstOrNull { it.text("articleBody").isNotBlank() } ?: matched.firstOrNull()
        ?: articles.singleOrNull { it.address().isBlank() }.takeIf { articles.size == 1 }
}

private fun boundedStructuredData(source: String): Boolean {
    var depth = 0
    var quoted = false
    var escaped = false
    for (char in source) when {
        escaped -> escaped = false
        quoted && char == '\\' -> escaped = true
        char == '"' -> quoted = !quoted
        !quoted && (char == '[' || char == '{') -> if (++depth > 48) return false
        !quoted && (char == ']' || char == '}') -> if (--depth < 0) return false
    }
    return depth == 0 && !quoted
}

private data class ArticleImageVariant(val url: String, val width: Int = 0, val height: Int = 0) {
    val area: Long get() = width.coerceIn(0, 20_000).toLong() * height.coerceIn(0, 20_000)
}

private val vcSocialCoverPath = Regex("""/v[\d.]+/cover/(?:fb|tw|vk)/c/[^/]+/.*""")

internal fun isVcSocialCover(address: String): Boolean = runCatching {
    val uri = URI(address)
    uri.host.equals("api.vc.ru", ignoreCase = true) && vcSocialCoverPath.matches(uri.path.orEmpty())
}.getOrDefault(false)

private fun structuredImageVariants(value: Any?): List<ArticleImageVariant> = when (value) {
    is String -> listOf(ArticleImageVariant(value))
    is JSONObject -> listOf(value.text("contentUrl"), value.text("url"))
        .filter(String::isNotBlank).distinct().map {
            ArticleImageVariant(it, value.optInt("width"), value.optInt("height"))
        }
    is JSONArray -> (0 until minOf(value.length(), 256)).flatMap { structuredImageVariants(value.opt(it)) }
    else -> emptyList()
}

/** ImageObject.url may identify an HTML page; contentUrl identifies the actual original file. */
internal fun structuredArticleImage(value: Any?): String = structuredImageVariants(value)
    .sortedByDescending { it.area }.firstOrNull()?.url.orEmpty()

/** Only publisher-declared URLs; never strip signed resize/crop parameters or invent a CDN original. */
internal fun articleCoverUrls(document: Document, structuredImage: Any?, baseUrl: String,
    preferStructured: Boolean = false): List<String> {
    val openGraph = mutableListOf<ArticleImageVariant>()
    var currentUrls = emptyList<String>()
    var width = 0
    var height = 0
    fun finishVariant() {
        openGraph += currentUrls.map { ArticleImageVariant(it, width, height) }
    }
    for (meta in document.select("meta[property], meta[name]")) {
        when ((meta.attr("property").ifBlank { meta.attr("name") }).lowercase()) {
            "og:image", "og:image:url" -> {
                finishVariant()
                currentUrls = listOf(meta.attr("content"))
                width = 0
                height = 0
            }
            "og:image:secure_url" -> currentUrls = (listOf(meta.attr("content")) + currentUrls).distinct()
            "og:image:width" -> width = meta.attr("content").toIntOrNull() ?: 0
            "og:image:height" -> height = meta.attr("content").toIntOrNull() ?: 0
        }
    }
    finishVariant()
    val structured = structuredImageVariants(structuredImage)
    val primary = if (preferStructured) structured + openGraph else openGraph + structured
    val twitter = document.select("meta[name=twitter:image], meta[property=twitter:image]")
        .map { ArticleImageVariant(it.attr("content")) }
    return (primary.sortedByDescending { it.area } + twitter)
        .mapNotNull { supportedImageUrl(baseUrl, it.url) }.distinct().take(16)
}

private fun supportedImageUrl(baseUrl: String, value: String): String? = runCatching {
    if (value.isBlank()) return@runCatching null
    val uri = URI(baseUrl).resolve(value.trim())
    uri.toString().takeIf {
        uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null && uri.port in setOf(-1, 443) &&
            uri.path.orEmpty().substringAfterLast('.').lowercase() !in setOf("svg", "avif", "heic", "heif", "jxl")
    }
}.getOrNull()

internal fun structuredArticleSection(value: Any?): String = when (value) {
    is String -> value
    is JSONArray -> value.strings().firstOrNull().orEmpty()
    else -> ""
}

internal fun articleAuthors(value: Any?): String = when (value) {
    is String -> value
    is JSONObject -> value.text("name")
    is JSONArray -> (0 until value.length()).map { articleAuthors(value.opt(it)) }.filter(String::isNotBlank).joinToString(", ")
    else -> ""
}

internal fun authorMetadata(document: Document, structured: JSONObject?): String =
    articleAuthors(structured?.opt("author")).ifBlank {
        document.selectFirst("meta[name=author]")?.attr("content").orEmpty()
    }.take(250)

internal fun articleAuthorProfile(document: Document, structured: JSONObject?): String? {
    val author = when (val value = structured?.opt("author")) {
        is JSONObject -> value
        is JSONArray -> value.optJSONObject(0)
        else -> null
    }
    val source = document.location()
    return sequenceOf(author?.text("url"), document.selectFirst("a[rel=author][href]")?.absUrl("href"))
        .filterNotNull().filter(String::isNotBlank).mapNotNull { candidate ->
            runCatching { URI(source).resolve(candidate).toString() }.getOrNull()
                ?.let { normalizeAuthorProfile(it, sourceName(source)) }
        }.firstOrNull()
}

/** Highest publisher-declared responsive resolution first, with lazy/src fallbacks retained. */
internal fun articleImageUrls(
    element: Element,
    image: Element,
    resolveImageUrl: (String, String) -> String? = ::supportedImageUrl,
): List<String> {
    val srcset = element.select("source").filter {
        it.attr("type").isBlank() || it.attr("type").lowercase() in setOf("image/jpeg", "image/png", "image/webp", "image/gif")
    }.flatMap { listOf(it.attr("data-srcset"), it.attr("srcset")) } +
        listOf(image.attr("data-srcset"), image.attr("srcset"))
    val declaredWidth = image.attr("width").toFloatOrNull()?.takeIf { it > 0 } ?: 1000f
    val variants = srcset.flatMap { value ->
        if (value.startsWith("data:", ignoreCase = true)) emptyList()
        else value.split(',').take(256).mapNotNull { item ->
            val parts = item.trim().split(Regex("\\s+"), limit = 2)
            val descriptor = parts.getOrNull(1).orEmpty()
            val amount = descriptor.dropLast(1).toFloatOrNull()
            val width = when {
                descriptor.endsWith('w') && amount != null && amount > 0 -> amount
                descriptor.endsWith('x') && amount != null && amount > 0 -> amount * declaredWidth
                descriptor.isBlank() -> 1f
                else -> return@mapNotNull null
            }
            resolveImageUrl(image.baseUri(), parts[0])?.let { it to width }
        }
    }
    val originals = listOf("data-original", "data-original-src", "data-orig-file", "data-full", "data-large-file")
        .mapNotNull { resolveImageUrl(image.baseUri(), image.attr(it)) }
    val fallback = listOf("data-src", "data-lazy-src", "src")
        .mapNotNull { resolveImageUrl(image.baseUri(), image.attr(it)) }
    return (originals + variants.sortedByDescending { it.second }.map { it.first } + fallback).distinct().take(16)
}

internal fun articleImageUrl(element: Element, image: Element): String? = articleImageUrls(element, image).firstOrNull()

internal fun telegramImageUrl(element: Element): String? =
    Regex("""url\(\s*['"]?(https://[^'")\s]+)""").find(element.attr("style"))?.groupValues?.get(1)
