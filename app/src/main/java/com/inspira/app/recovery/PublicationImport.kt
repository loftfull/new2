package com.inspira.app.recovery

import android.content.Context
import android.graphics.BitmapFactory
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.WorkManager
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.ExistingWorkPolicy
import androidx.work.Constraints
import androidx.work.NetworkType
import androidx.work.BackoffPolicy
import androidx.work.workDataOf
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.URI
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.ExecutionException

internal class SourceResponseException(val status: Int) : IOException("Источник вернул HTTP $status")

internal fun publicAddress(ip: InetAddress): Boolean {
    val b=ip.address.map { it.toInt() and 255 }
    if(ip.isAnyLocalAddress || ip.isLoopbackAddress || ip.isLinkLocalAddress || ip.isSiteLocalAddress || ip.isMulticastAddress) return false
    if(b.size==4 && (b[0]==0 || b[0]>=224 || (b[0]==100 && b[1] in 64..127) || (b[0]==198 && b[1] in 18..19))) return false
    if(b.size==16 && (b[0] and 0xfe)==0xfc) return false
    return true
}
internal class InstagramNetworkWindow(private val clock: () -> Long = System::nanoTime) {
    val metadataDeadline = clock() + TimeUnit.SECONDS.toNanos(65)
    private var transferDeadline: Long? = null

    // Large carousels need time for each response body. Retries keep their own bounded attempt.
    fun mediaDeadline(expectedAssets: Int): Long = transferDeadline ?: (
        clock() + TimeUnit.SECONDS.toNanos(55L + expectedAssets.coerceIn(1, 24) * 9L)
    ).also { transferDeadline = it }

    fun <T> metadata(action: () -> T): T = PublicHttp.withDeadline(transferDeadline ?: metadataDeadline, action)
    fun <T> media(action: () -> T): T = PublicHttp.withDeadline(mediaDeadline(1), action)
}

internal object PublicHttp {
    private val deadlineNanos = ThreadLocal<Long>()

    // Import readers are synchronous, including the complete response body.
    fun <T> withDeadline(deadline: Long, action: () -> T): T {
        val previous = deadlineNanos.get()
        deadlineNanos.set(if (previous == null) deadline else minOf(previous, deadline))
        try {
            return action()
        } finally {
            if (previous == null) deadlineNanos.remove() else deadlineNanos.set(previous)
        }
    }

    private val client=OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .dns(object:Dns { override fun lookup(hostname:String):List<InetAddress> = Dns.SYSTEM.lookup(hostname).also { require(it.isNotEmpty() && it.all(::publicAddress)) { "Локальные адреса недоступны для импорта" } } })
        .connectTimeout(15,TimeUnit.SECONDS).readTimeout(30,TimeUnit.SECONDS).callTimeout(45,TimeUnit.SECONDS).build()
    fun fetch(start: String, limit: Long, allowUrl: (String) -> Boolean = { true }): Triple<ByteArray, String, String> =
        read(start, limit, allowUrl) { input, mime, url ->
            val output = java.io.ByteArrayOutputStream()
            input.use { copyBounded(it, output, limit) }
            Triple(output.toByteArray(), mime, url)
        }

    fun socialJson(url: String, authorization: String): JSONObject {
        val uri = URI(url)
        require(uri.scheme == "https" && uri.userInfo == null && uri.port == -1 &&
            (uri.host == "api.vk.com" && uri.path == "/method/wall.getById" ||
                uri.host == "platform-api2.max.ru" &&
                    (uri.path.startsWith("/messages/") || uri.path.startsWith("/videos/"))))
        val request = Request.Builder().url(url).header("Authorization", authorization).build()
        val call = client.newCall(request)
        call.timeout().timeout(12, TimeUnit.SECONDS)
        return call.execute().use { response ->
            if (!response.isSuccessful) throw SourceResponseException(response.code)
            val output = java.io.ByteArrayOutputStream()
            val body = response.body ?: throw IOException("Пустой ответ источника")
            body.byteStream().use { copyBounded(it, output, 2L * 1024 * 1024) }
            JSONObject(output.toString(Charsets.UTF_8.name()))
        }
    }

    fun <T> read(start: String, limit: Long, allowUrl: (String) -> Boolean = { true },
        consume: (java.io.InputStream, String, String) -> T): T {
        var url=start
        repeat(6) {
            require(allowUrl(url)) { "Медиа находится вне источника публикации" }
            val u=URI(url);require(u.scheme=="https" && u.userInfo==null && u.port in setOf(-1,443)) { "Автозагрузка поддерживает публичный HTTPS" }
            val host = u.host.orEmpty()
            require(host.any(Char::isLetter) && !host.contains(':') && '.' in host) {
                "Автозагрузка требует доменное имя источника"
            }
            val request=Request.Builder().url(url).header("User-Agent","Mozilla/5.0 (Android; KnowledgeHub personal reader)").build()
            val call = client.newCall(request)
            deadlineNanos.get()?.let { deadline ->
                val remaining = deadline - System.nanoTime()
                if (remaining <= 0) throw InstagramWindowExpired()
                call.timeout().timeout(minOf(remaining, TimeUnit.SECONDS.toNanos(45)), TimeUnit.NANOSECONDS)
            }
            call.execute().use { r ->
                if(r.code in setOf(301,302,303,307,308)) { url=u.resolve(r.header("Location") ?: error("Пустое перенаправление")).toString();return@repeat }
                if(!r.isSuccessful) throw SourceResponseException(r.code)
                val body=r.body ?: throw IOException("Пустой ответ")
                require(body.contentLength()<=limit) { "Материал превышает лимит загрузки" }
                return consume(body.byteStream(), r.header("Content-Type").orEmpty(), url)
            }
        };throw IOException("Слишком много перенаправлений")
    }
}
internal class InstagramWindowExpired : java.net.SocketTimeoutException("Истекло время попытки загрузки Instagram")
internal data class ExtractedPage(
    val title: String,
    val description: String,
    val blocks: JSONArray,
    val readable: String,
    val cover: String?,
    val resolved: String,
    val section: String = "",
    val tags: List<String> = emptyList(),
    val instagramKind: String = "",
    val instagramExpectedAssets: Int = 0,
    val author: String = "",
    val publishedAt: String = "",
    val pinterestExpectedAssets: Int = 0,
    val coverAlternates: List<String> = emptyList(),
    val iconCandidates: List<String> = emptyList(),
    val xExpectedAssets: Int = 0,
    val instagramPermalinkRoute: String = "",
    val durationMs: Long? = null,
    val authorUrl: String = "",
    val sourceNotice: String = "",
    val socialExpectedAttachments: Int? = null,
    val socialIssues: Set<SocialSourceIssue> = emptySet(),
    val socialSourceConfirmed: Boolean = false,
    val socialFallbackIssues: Set<SocialSourceIssue> = emptySet(),
)
internal const val INSTAGRAM_ACCESS_REQUIRED =
    "Instagram ограничил доступ. Откройте исходную ссылку в Instagram или прикрепите доступные файлы."
internal const val INSTAGRAM_CONTENT_UNAVAILABLE =
    "Instagram не предоставил содержимое. Откройте исходную ссылку или прикрепите доступные файлы."

internal fun sourceOpeningUrl(raw: String): String? {
    val url = raw.trim()
    val uri = runCatching { URI(url) }.getOrNull() ?: return null
    if (uri.scheme?.lowercase() !in setOf("http", "https") || uri.host.isNullOrBlank() || uri.userInfo != null) return null
    return url
}

internal fun instagramPublicRequestUrl(raw: String): String? {
    if (instagramPostIdentity(raw) == null) return null
    val url = sourceOpeningUrl(raw) ?: return null
    val uri = URI(url)
    val queryNames = uri.rawQuery.orEmpty().split('&').map { it.substringBefore('=') }
    return if (uri.scheme.equals("https", ignoreCase = true) && queryNames.any { it in setOf("jplx", "cnvx") }) {
        url.substringBefore('#')
    } else canonicalUrl(url)
}

internal fun unsupportedInstagramLink(url: String): Boolean =
    sourceName(url) == "Instagram" && instagramPostIdentity(url) == null

internal const val INSTAGRAM_LINK_ONLY =
    "Ссылка Instagram сохранена. Для загрузки медиа добавьте ссылку на отдельную публикацию или Reel."

internal fun saveUnsupportedInstagramLink(store: LibraryStore, entry: LibraryEntry, revision: Long? = null): Boolean {
    if (!unsupportedInstagramLink(entry.url)) return false
    store.editImport(entry.id, revision) { it.put("state", "PARTIAL").put("error", INSTAGRAM_LINK_ONLY) }
    return true
}

private fun ExtractedPage.withInstagramEmbed(media: InstagramPublicMedia?): ExtractedPage {
    if (media == null ||
        (instagramKind == "CAROUSEL" && media.kind != "CAROUSEL")) return this
    if (media.assets.isEmpty()) return copy(
        title = title.ifBlank { media.author }, description = description.ifBlank { media.caption }, author = author.ifBlank { media.author },
        authorUrl = authorUrl.ifBlank { media.authorUrl },
        instagramKind = instagramKind.ifBlank { media.kind },
        instagramExpectedAssets = maxOf(instagramExpectedAssets, media.count),
    )
    if (blocks.length() >= media.assets.size &&
        !(media.kind == "VIDEO" && blocks.objects().none { it.text("kind") == "VIDEO" })) {
        return copy(title = title.ifBlank { media.author }, description = description.ifBlank { media.caption },
            author = author.ifBlank { media.author }, authorUrl = authorUrl.ifBlank { media.authorUrl })
    }
    val originals = JSONArray(media.assets.map { asset ->
        if (asset.kind == "VIDEO") videoBlock("VIDEO", asset.url).put("alternateVideoUrls", JSONArray(asset.alternates))
        else imageBlock(asset.url, asset.alternates)
    })
    return copy(title = title.ifBlank { media.author }, description = description.ifBlank { media.caption }, author = author.ifBlank { media.author },
        authorUrl = authorUrl.ifBlank { media.authorUrl },
        blocks = originals, instagramKind = media.kind,
        instagramExpectedAssets = maxOf(instagramExpectedAssets, media.count))
}

internal fun extractPageBytes(bytes:ByteArray,contentType:String,url:String,requestedUrl: String = url):ExtractedPage {
    val declared=Regex("""charset\s*=\s*["']?([^;"'\s]+)""",RegexOption.IGNORE_CASE).find(contentType)?.groupValues?.get(1)
    if(declared!=null)require(java.nio.charset.Charset.isSupported(declared)){"Кодировка источника не поддерживается"}
    val decoded=bytes.inputStream().use{Jsoup.parse(it,declared,url)}
    return extractPage(decoded.outerHtml(), url, requestedUrl)
}
internal fun extractPage(html:String,url:String,requestedUrl: String = url):ExtractedPage {
    val doc=Jsoup.parse(html,url)
    vkWallPost(requestedUrl)?.let { return vkPublicPage(doc, requestedUrl, url, it) }
    val maxMessage = maxMessagePath(requestedUrl)
    if (maxMessage != null && (maxMessagePath(url) != maxMessage || isMaxMessageShell(doc))) {
        return ExtractedPage("", "", JSONArray(), "", null, requestedUrl)
    }
    fun meta(vararg selectors: String): String = selectors.firstNotNullOfOrNull { selector ->
        doc.selectFirst(selector)?.attr("content")?.trim()?.takeIf(String::isNotBlank)
    }.orEmpty()
    val openGraphTitle = meta("meta[property=og:title]")
    val description = meta("meta[property=og:description]", "meta[name=description]", "meta[name=twitter:description]")
    val publisherCoverUrls = articleCoverUrls(doc, null, url)
    val cover = publisherCoverUrls.firstOrNull() ?: when (URI(url).host.orEmpty().removePrefix("www.")) {
        "wroom.ru" -> doc.selectFirst(".image-news img")?.let { articleImageUrl(it, it) }
        "t.me" -> Regex("""url\(['"]?(https://[^)'"]+)""")
            .find(doc.selectFirst(".tgme_widget_message_video_thumb")?.attr("style").orEmpty())
            ?.groupValues?.get(1)
        else -> null
    }
    if (sourceName(requestedUrl) == "Instagram") {
        val identity = instagramPostIdentity(requestedUrl)
        val accessNotice = instagramAccessNotice(doc, url)
        if (accessNotice.isNotBlank()) return ExtractedPage("", "", JSONArray(), "", null, url, sourceNotice = accessNotice)
        val publicPost = meta("meta[property=og:url]").ifBlank { doc.selectFirst("link[rel=canonical]")?.absUrl("href").orEmpty() }
        if (identity == null || (publicPost.isNotBlank() && identity.second != instagramPostIdentity(publicPost)?.second)) {
            return ExtractedPage("", "", JSONArray(), "", null, url)
        }
        if (instagramPostIdentity(url)?.second != identity.second) {
            return ExtractedPage("", "", JSONArray(), "", null, url)
        }
        val originals = instagramPublicMedia(doc, identity.second)
        if (publicPost.isBlank() && originals == null) return ExtractedPage("", "", JSONArray(), "", null, url)
        val (title, titleCaption) = splitInstagramHeading(
            openGraphTitle.ifBlank { meta("meta[name=twitter:title]", "meta[property=twitter:title]") }
                .takeUnless { it.lowercase() in setOf("instagram", "log in", "log in to instagram", "вход в instagram") }.orEmpty(),
        )
        val publicVideo = meta("meta[property=og:video:secure_url]", "meta[property=og:video:url]", "meta[property=og:video]")
        val blocks = JSONArray()
        for (asset in originals?.assets.orEmpty()) {
            blocks.put(if (asset.kind == "VIDEO") videoBlock("VIDEO", asset.url).put("alternateVideoUrls", JSONArray(asset.alternates))
                else imageBlock(asset.url, asset.alternates))
        }
        if (blocks.length() == 0 && isInstagramMediaUrl(publicVideo) && isDirectVideoUrl(publicVideo) &&
            (originals == null || originals.kind == "VIDEO")) {
            blocks.put(videoBlock("VIDEO", publicVideo))
        }
        val caption = originals?.caption.orEmpty().ifBlank { instagramCaption(description) }.ifBlank { titleCaption.orEmpty() }
        val instagramCovers = publisherCoverUrls.filter(::isInstagramMediaUrl)
        val openGraphType = meta("meta[property=og:type]").lowercase()
        val videoHint = blocks.objects().any { it.text("kind") == "VIDEO" } ||
            openGraphType == "video" || openGraphType.startsWith("video.") ||
            meta("meta[name=medium]").equals("video", ignoreCase = true)
        val instagramKind = originals?.kind.orEmpty().ifBlank { if (videoHint) "VIDEO" else "" }
        val author = originals?.author.orEmpty().ifBlank { title }
        val authorUrl = originals?.authorUrl.orEmpty().ifBlank {
            listOf(meta("meta[property=article:author]"), meta("meta[name=twitter:creator]")).firstNotNullOfOrNull { value ->
                normalizeAuthorProfile(value, "Instagram") ?: value.takeIf { it.startsWith('@') }?.let(::instagramProfileForHandle)
            }.orEmpty()
        }
        return ExtractedPage(title.ifBlank { author }, caption, blocks, "",
            instagramCovers.firstOrNull(), url,
            instagramKind = instagramKind, author = author,
            instagramExpectedAssets = originals?.count ?: if (instagramKind == "VIDEO") 1 else blocks.length(),
            coverAlternates = instagramCovers.drop(1),
            instagramPermalinkRoute = instagramPostIdentity(publicPost)?.first.orEmpty(), authorUrl = authorUrl)
    }
    pinterestCarousel(doc, url)?.let { return it }
    val structured = articleStructuredData(doc, url)
    val title = openGraphTitle.ifBlank { doc.selectFirst("h1")?.text().orEmpty() }
        .ifBlank { structured?.text("headline").orEmpty() }.ifBlank { doc.title() }
    val site = URI(url).host.orEmpty().removePrefix("www.")
    val publisherChoices = articleCoverUrls(doc, structured?.opt("image"), url,
        preferStructured = site == "practicum.yandex.ru")
    val siteRoot = when (site) {
        "ixbt.com" -> doc.selectFirst("article .topic-content")
        "autopanorama.ru" -> doc.selectFirst("article.single")
        "lifehacker.ru" -> doc.selectFirst("article#article")
        "5koleso.ru" -> doc.selectFirst(".news-page")?.also { it.select(".info.avatar, .desktop_banners").remove() }
        "wroom.ru" -> doc.selectFirst(".text-block, .news_text, .news-text, #news_text, .article-text, [itemprop=articleBody]")
            ?.also { it.select(".news-next, .news-next-major, .news-next-col, .ad-interpool, .advertisement").remove() }
        "vc.ru" -> doc.selectFirst(".content > .content__body > article.content__blocks")
        else -> null
    }
    val roots = webArticleRoots(doc, site, siteRoot ?: doc.selectFirst(".tgme_widget_message_text"))
    var blocks=JSONArray()
    fun runs(element:Element):JSONArray {
        val out=JSONArray()
        fun walk(node:Node,bold:Boolean=false,italic:Boolean=false,code:Boolean=false,href:String?=null) {
            if(node is TextNode) { val text=if(code)node.wholeText else node.text();if(text.isNotEmpty())out.put(JSONObject().put("text",text).put("bold",bold).put("italic",italic).put("code",code).put("href",href));return }
            if(node !is Element)return
            val tag=node.tagName();if(tag=="br"){out.put(JSONObject().put("text","\n"));return}
            val link=if(tag=="a")node.absUrl("href").takeIf { it.startsWith("https://") || it.startsWith("http://") } else href
            for(c in node.childNodes())walk(c,bold||tag in setOf("b","strong"),italic||tag in setOf("i","em"),code||tag in setOf("code","pre"),link)
            if(node!==element&&tag in setOf("p","div"))out.put(JSONObject().put("text","\n"))
        };walk(element);return out
    }
    fun block(kind: String, e: Element, level: Int = 0, marker: String? = null) {
        if (e.text().isBlank()) return
        val result = JSONObject().put("kind", kind).put("level", level).put("marker", marker).put("runs", runs(e))
        if (kind == "HEADING") {
            val anchor = e.id().ifBlank { e.parents().firstOrNull { it.tagName() == "section" }?.id().orEmpty() }
            if (anchor.isNotBlank()) result.put("anchor", anchor)
        }
        blocks.put(result)
    }
    val mediaTags = setOf("img", "picture", "video", "iframe")
    fun image(e: Element, caption: String = ""): Boolean {
        val img = if (e.tagName() == "img") e else e.selectFirst("img") ?: return false
        val candidates = articleImageUrls(e, img)
        val src = candidates.firstOrNull() ?: return false
        blocks.put(imageBlock(src, candidates.drop(1))
            .put("caption", caption.ifBlank { img.attr("alt") }).put("runs", JSONArray()))
        return true
    }
    fun visit(e:Element) {
        if (site == "vc.ru" && e.hasClass("andropov-osnova-embed")) {
            val linkedUrl = e.selectFirst("a.content__link[href]")?.absUrl("href").orEmpty()
            val label = e.selectFirst(".content-title")?.text().orEmpty().ifBlank {
                e.selectFirst("article p")?.text().orEmpty().take(160)
            }
            if (linkedUrl.startsWith("https://")) {
                blocks.put(JSONObject().put("kind", "LINK").put("linkUrl", linkedUrl).put("label", label))
                return
            }
        }
        if (site == "practicum.yandex.ru" && e.hasClass("article-prompt")) {
            block("QUOTE", e)
            return
        }
        when(e.tagName()) {
            "h1","h2","h3","h4","h5","h6"->block("HEADING",e,e.tagName().last().digitToInt())
            "p" -> {
                val inline = Element("p").also { it.setBaseUri(url) }
                for (child in e.childNodes()) {
                    if (child is Element && child.tagName() in mediaTags) {
                        block("PARAGRAPH", inline)
                        inline.empty()
                        visit(child)
                    } else if (child is Element && child.tagName() == "a" && child.text().isBlank() &&
                        child.children().size == 1 && child.children().firstOrNull()?.tagName() in mediaTags) {
                        block("PARAGRAPH", inline)
                        inline.empty()
                        child.children().firstOrNull()?.let { visit(it) }
                    } else inline.appendChild(child.clone())
                }
                block("PARAGRAPH", inline)
            }
            "li"-> {
                val plain=e.clone();plain.select("ul,ol").remove();block("LIST_ITEM",plain,marker=if(e.parent()?.tagName()=="ol") "${e.elementSiblingIndex()+1}." else "•")
                plain.select("picture, img:not(picture img), video, iframe").forEach { visit(it) }
                e.children().filter { it.tagName() in setOf("ul","ol") }.forEach { visit(it) }
            }
            "blockquote"->{block("QUOTE",e);e.select("picture, img:not(picture img), video, iframe").forEach { visit(it) }}
            "pre"->block("CODE",e)
            "table"->e.select("tr").forEach { row->blocks.put(JSONObject().put("kind","TABLE_ROW").put("runs",JSONArray().put(JSONObject().put("text",row.children().joinToString(" | ") { it.text() })))) }
            "img", "picture" -> image(e)
            "figure" -> {
                val caption = e.selectFirst("figcaption")?.text().orEmpty()
                val embedded = e.selectFirst(".andropov-osnova-embed")
                if (site == "vc.ru" && embedded != null) {
                    visit(embedded)
                    return
                }
                val visuals = e.select("picture, img:not(picture img), video, iframe")
                if (visuals.isEmpty()) visitChildrenAsText(e, ::visit) { block("PARAGRAPH", it) }
                var captionAttached = false
                visuals.forEach { visual ->
                    if (visual.tagName() in setOf("img", "picture")) {
                        if (image(visual, caption.takeUnless { captionAttached }.orEmpty())) captionAttached = true
                    }
                    else visit(visual)
                }
                if (visuals.isNotEmpty() && !captionAttached) {
                    e.selectFirst("figcaption")?.let { block("PARAGRAPH", it) }
                }
            }
            "video", "iframe" -> {
                val sources = (listOf(e.absUrl("src")) + e.select("source[src]").map { it.absUrl("src") })
                    .filter { it.startsWith("https://") }
                val src = sources.firstOrNull { e.tagName() == "video" && isDirectVideoUrl(it) }
                    ?: sources.firstOrNull().orEmpty()
                val host = runCatching { URI(src).host }.getOrNull()
                val videoHost = host in setOf("www.youtube.com", "youtube.com", "www.youtube-nocookie.com", "youtu.be",
                    "vk.com", "vk.ru", "vkvideo.ru", "rutube.ru", "player.vimeo.com")
                if (src.startsWith("https://") && (e.tagName() == "video" || videoHost)) {
                    val kind = if (e.tagName() == "video" && isDirectVideoUrl(src)) "VIDEO" else "EMBED"
                    blocks.put(videoBlock(kind, src))
                }
            }
            else->{
                visitChildrenAsText(e, ::visit) { block("PARAGRAPH", it) }
            }
        }
    }
    roots.forEach { visit(it) }
    if (!blocks.hasArticleBody()) {
        val body = structured?.text("articleBody").orEmpty()
        val paragraphs = if ('<' in body && Regex("<(?:p|div|h[1-6]|ul|ol|blockquote)\\b", RegexOption.IGNORE_CASE).containsMatchIn(body)) {
            Jsoup.parseBodyFragment(body, url).body().also {
                it.select("script, style, form, iframe, object, embed, .advertisement, [data-ad-slot]").remove()
            }.let { visit(it); emptyList() }
        } else body.split(Regex("\\r?\\n(?:[ \\t]*\\r?\\n)+"))
        for (paragraph in paragraphs.map(String::trim).filter(String::isNotBlank)) {
            block("PARAGRAPH", Element("p").text(paragraph))
        }
    }
    if (!blocks.hasArticleBody()) readabilityArticleRoot(doc, url, requestedUrl)?.let { root ->
        val nativeBlocks = blocks
        blocks = JSONArray()
        visit(root)
        val first = blocks.optJSONObject(0)
        if (first != null && first.text("kind") in setOf("HEADING", "PARAGRAPH") &&
            sameReaderText(first.readerBlockText(), title)) blocks.remove(0)
        if (blocks.hasArticleBody()) {
            val urls = blocks.objects().mapNotNull(::readerResourceUrl).toHashSet()
            nativeBlocks.objects().filter { readerResourceUrl(it)?.let(urls::add) == true }.forEach(blocks::put)
        } else blocks = nativeBlocks
    }
    if (sourceName(requestedUrl) == "Telegram") {
        val message = doc.selectFirst(".tgme_widget_message")
        val seenMedia = hashSetOf<String>()
        message?.select("a.tgme_widget_message_photo_wrap, .tgme_widget_message_grouped_media .tgme_widget_message_photo_wrap, video")
            ?.forEach { element ->
                if (element.tagName() == "video") {
                    val src = element.absUrl("src").ifBlank { element.selectFirst("source")?.absUrl("src").orEmpty() }
                    if (src.startsWith("https://") && seenMedia.add(src) && blocks.objects().none { it.text("embedOriginUrl") == src }) {
                        blocks.put(videoBlock(if (isDirectVideoUrl(src)) "VIDEO" else "EMBED", src))
                    }
                } else {
                    val src = telegramImageUrl(element)
                    if (src != null && seenMedia.add(src)) blocks.put(imageBlock(src))
                }
            }
        message?.selectFirst("a.tgme_widget_message_link_preview[href]")?.let { preview ->
            val target = preview.absUrl("href")
            if (target.startsWith("https://")) blocks.put(JSONObject().put("kind", "LINK").put("linkUrl", target)
                .put("label", preview.selectFirst(".link_preview_title")?.text().orEmpty()))
        }
    }
    val text=blocks.objects().map { it.optJSONArray("runs")?.objects().orEmpty().joinToString("") { r->r.text("text") } }.filter{it.isNotBlank()}.joinToString("\n\n")
    val sourceTags = doc.select("meta[property=article:tag]").eachAttr("content")
    val coverChoices = if (site == "vc.ru") {
        val bodyImages = blocks.objects().firstOrNull { it.text("kind") == "IMAGE" }?.let {
            listOf(it.text("imageOriginUrl")) + it.optJSONArray("alternateImageUrls")?.strings().orEmpty()
        }.orEmpty()
        // Keep a failed inline download attached only to renditions of that same editorial photo.
        // A generic Open Graph banner is not a substitute for the photo inside the offline reader.
        bodyImages.filter { it.isNotBlank() && !isVcSocialCover(it) }.distinct()
            .ifEmpty { publisherChoices.filterNot(::isVcSocialCover) }
    } else publisherChoices.ifEmpty { listOfNotNull(cover) }
    val articleCover = coverChoices.firstOrNull()
    return ExtractedPage(title, description.ifBlank { structured?.text("description").orEmpty() }, blocks, text, articleCover, url,
        meta("meta[property=article:section]").ifBlank { structuredArticleSection(structured?.opt("articleSection")) }
            .ifBlank { if (site == "practicum.yandex.ru") doc.selectFirst(".article-meta")?.text()?.substringBefore('•')?.trim().orEmpty() else "" },
        sourceTags,
        author = authorMetadata(doc, structured),
        publishedAt = meta("meta[property=article:published_time]").ifBlank { structured?.text("datePublished").orEmpty() },
        coverAlternates = coverChoices.drop(1), iconCandidates = sameOriginIconCandidates(doc, url),
        authorUrl = authorProfileFromPost(requestedUrl, sourceName(requestedUrl)) ?: articleAuthorProfile(doc, structured).orEmpty())
}
private fun JSONArray.hasArticleBody() = objects().any { block ->
    block.text("kind") in setOf("PARAGRAPH", "LIST_ITEM", "QUOTE", "CODE", "TABLE_ROW") &&
        block.readerBlockText().isNotBlank()
}

private fun readerResourceUrl(block: JSONObject): String? =
    block.text("imageOriginUrl").ifBlank { block.text("embedOriginUrl") }.ifBlank { block.text("linkUrl") }
        .takeIf(String::isNotBlank)

private fun visitChildrenAsText(element: Element, visit: (Element) -> Unit, paragraph: (Element) -> Unit) {
    val inline = Element("p").also { it.setBaseUri(element.baseUri()) }
    fun flush() {
        paragraph(inline)
        inline.empty()
    }
    for (child in element.childNodes()) {
        if (child is Element && (child.isBlock || child.tagName() in setOf("img", "picture", "video", "iframe"))) {
            flush()
            visit(child)
        } else inline.appendChild(child.clone())
    }
    flush()
}
internal fun imageBlock(url: String, alternates: List<String> = emptyList()) = JSONObject()
    .put("kind", "IMAGE").put("imageOriginUrl", url)
    .put("alternateImageUrls", JSONArray(alternates.filter(String::isNotBlank).distinct()))
internal fun videoBlock(kind: String, url: String) = JSONObject().put("kind", kind)
    .put("embedOriginUrl", url).put("runs", JSONArray())
internal fun downloadImage(url:String,store:LibraryStore,role:String, instagram: Boolean = false,
    allowUrl: (String) -> Boolean = { true }):JSONObject {
    val (bytes,mime,resolved)=PublicHttp.fetch(url,8L*1024*1024) { (!instagram || isInstagramMediaUrl(it)) && allowUrl(it) }
    val mediaType = mime.substringBefore(';').trim().lowercase()
    if (mediaType == "text/html" || mediaType == "application/xhtml+xml") throw DirectAttachmentHtml(bytes, mime, resolved)
    require(mediaType in setOf("image/jpeg","image/png","image/webp","image/gif")) { "Формат изображения не поддерживается" }
    val bounds=BitmapFactory.Options().apply { inJustDecodeBounds=true };BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
    require(bounds.outWidth>0 && bounds.outHeight>0 && bounds.outWidth.toLong()*bounds.outHeight<=100_000_000L)
    val temp=File(store.mediaRoot,".download-${UUID.randomUUID()}")
    try {
        val file = try {
            java.io.FileOutputStream(temp).use { it.write(bytes);it.fd.sync() }
            installVerifiedMediaDownload(temp, store.mediaRoot)
        } catch (error: IOException) {
            throw ImportStorageException(error)
        }
        val digest = file.name
        return JSONObject().put("id",UUID.randomUUID().toString()).put("fileName","$digest.${when(mediaType){"image/png"->"png";"image/webp"->"webp";"image/gif"->"gif";else->"jpg"}}")
            .put("mimeType",mediaType).put("byteSize",bytes.size).put("sha256",digest).put("role",role).put("originUrl",url).put("width",bounds.outWidth).put("height",bounds.outHeight)
    } finally { temp.delete() }
}
/** Keep originals and bind reader references to the actual retained attachment IDs. */
internal fun mergePublication(target:JSONObject,web:JSONObject,assets:JSONArray):Boolean {
    LibraryEntry(target).snapshotAttachmentId?.let { target.put("recoverySnapshotAttachmentId", it) }
    val all=target.optJSONArray("attachments")?:JSONArray();val aliases=mutableMapOf<String,String>()
    for(asset in assets.objects()) {
        val existing=all.objects().find{it.text("sha256")==asset.text("sha256")}
        if (existing != null) {
            aliases[asset.text("id")] = existing.text("id")
            // A freshly validated video may repair stale descriptors of these exact same bytes.
            // Preserve attachment identity, source/user fields and every OCR/derived binding.
            if (asset.text("sha256").matches(Regex("[a-fA-F0-9]{64}")) &&
                asset.text("mimeType") in setOf("video/mp4", "video/webm") && asset.optLong("byteSize") > 0) {
                existing.put("mimeType", asset.text("mimeType")).put("byteSize", asset.optLong("byteSize"))
                for (field in listOf("width", "height", "durationMs")) {
                    if (asset.optLong(field) > 0) existing.put(field, asset.get(field))
                }
            }
            if ((web.text("instagramKind").isNotBlank() || web.optInt("pinterestExpectedAssets") > 0 ||
                    xPostId(web.text("resolvedUrl")) != null ||
                    vkWallPost(web.text("resolvedUrl")) != null || maxMessagePath(web.text("resolvedUrl")) != null ||
                    telegramLinkHost(runCatching { URI(web.text("resolvedUrl")).host }.getOrNull())) && asset.text("role") == "CONTENT" &&
                existing.text("role") in setOf("POSTER", "COVER") &&
                existing.text("id") != target.text("recoverySnapshotAttachmentId")) {
                existing.put("role", "CONTENT")
            }
        } else all.put(asset)
    }
    web.optJSONArray("readerBlocks")?.objects()?.forEach{b->aliases[b.text("attachmentId")]?.let{b.put("attachmentId",it)}}
    aliases[web.text("articleCoverId")]?.let { web.put("articleCoverId", it) }
    web.optJSONArray("instagramOriginalIds")?.strings()?.let { ids ->
        web.put("instagramOriginalIds", JSONArray(ids.map { aliases[it] ?: it }))
    }
    target.put("attachments",all)
    val original=target.optJSONObject("webPublication")
    if (original == null) {
        target.put("webPublication", web)
        return false
    }
    if (web.optBoolean("xImported")) {
        if (original.optBoolean("xImported") && original.text("readableText").isNotBlank() &&
            web.text("readableText").isNotBlank() && original.text("readableText") != web.text("readableText")) {
            val versions = target.optJSONArray("webPublicationVersions") ?: JSONArray()
            if (versions.objects().none { it.text("readableText") == original.text("readableText") }) versions.put(original)
            target.put("webPublicationVersions", versions)
        }
        if (original.optBoolean("xImported") && web.text("readableText").isBlank() && original.text("readableText").isNotBlank()) {
            for (key in listOf("title", "readableText", "description")) web.put(key, original.text(key))
            val paragraphs = original.optJSONArray("readerBlocks")?.objects().orEmpty().filter { it.readerBlockText().isNotBlank() }
            web.put("readerBlocks", JSONArray(paragraphs + web.optJSONArray("readerBlocks")?.objects().orEmpty()))
        }
        target.put("webPublication", web)
        return false
    }
    val previousPinCount = original.optInt("pinterestExpectedAssets")
    val incomingPinCount = web.optInt("pinterestExpectedAssets")
    if (previousPinCount > 0 || incomingPinCount > 0) {
        if (incomingPinCount > 0) {
            val incoming = web.optJSONArray("readerBlocks")?.objects().orEmpty()
            val old = original.optJSONArray("readerBlocks")?.objects().orEmpty()
            val oldByUrl = old.filter { it.text("attachmentId").isNotBlank() }.associateBy { it.text("imageOriginUrl") }
            incoming.filter { it.text("attachmentId").isBlank() }.forEach { slide ->
                oldByUrl[slide.text("imageOriginUrl")]?.let { slide.put("attachmentId", it.text("attachmentId")) }
            }
            if (incoming.count { it.text("attachmentId").isNotBlank() } >= old.count { it.text("attachmentId").isNotBlank() }) {
                target.put("webPublication", web)
            }
        }
        return false
    }
    if (original.text("readableText").isBlank()) {
        val combined = JSONObject(original.toString())
        val oldCaption = original.text("description")
        val newCaption = web.text("description")
        val preserveCaption = LibraryEntry(target).source == "Instagram" &&
            instagramCaption(oldCaption).isNotBlank() && newCaption.isNotBlank() && !sameReaderText(oldCaption, newCaption)
        if (preserveCaption) {
            val versions = target.optJSONArray("webPublicationVersions") ?: JSONArray()
            if (versions.objects().none { sameReaderText(it.text("readableText"), newCaption) }) {
                versions.put(JSONObject(web.toString()).put("readableText", newCaption))
                target.put("webPublicationVersions", versions)
            }
        }
        for (field in web.keys()) {
            if (field != "readerBlocks" && !(preserveCaption && field in setOf("description", "pageSha256")) &&
                (web.opt(field) !is String || web.text(field).isNotBlank())) {
                combined.put(field, web.get(field))
            }
        }
        val existing = original.optJSONArray("readerBlocks")?.objects().orEmpty()
        val incoming = web.optJSONArray("readerBlocks")?.objects().orEmpty()
        val preferred = if (web.text("readableText").isBlank() && existing.isNotEmpty()) existing else incoming
        val supplemental = if (preferred === existing) incoming else existing
        combined.put("readerBlocks", JSONArray(mergeReaderMedia(preferred, supplemental)))
        target.put("webPublication", combined)
        return false
    }
    val sameText = original.text("readableText") == web.text("readableText")
    val social = vkWallPost(web.text("resolvedUrl")) != null || maxMessagePath(web.text("resolvedUrl")) != null
    if (sameText || social) {
        val existing = original.optJSONArray("readerBlocks")?.objects().orEmpty()
        val incoming = web.optJSONArray("readerBlocks")?.objects().orEmpty()
        if (LibraryEntry(target).source == "Instagram") {
            original.put("readerBlocks", JSONArray(mergeReaderMedia(existing.ifEmpty { incoming }, incoming)))
        } else {
            val ordered = if (social && !sameText) existing.filter { it.text("kind") !in setOf("IMAGE", "VIDEO", "EMBED") } +
                incoming.filter { it.text("kind") in setOf("IMAGE", "VIDEO", "EMBED") } else incoming
            original.put("readerBlocks", JSONArray(mergeReaderMedia(ordered.ifEmpty { existing }, existing)))
            if (web.text("author").isNotBlank() && !sameReaderText(original.text("author"), web.text("author")) &&
                web.text("authorUrl").isBlank()) original.remove("authorUrl")
            for (key in listOf("author", "authorUrl", "publishedAt", "articleCoverId", "resolvedUrl")) {
                if (web.text(key).isNotBlank()) original.put(key, web.text(key))
            }
        }
        if (sameText) return false
    }
    if (LibraryEntry(target).source == "VC" && web.text("articleCoverId").isNotBlank()) {
        original.put("articleCoverId", web.text("articleCoverId"))
    }
    if (web.text("readableText").isBlank()) return false
    val versions=target.optJSONArray("webPublicationVersions")?:JSONArray()
    if(versions.objects().none{it.text("readableText")==web.text("readableText")})versions.put(web)
    target.put("webPublicationVersions",versions);return true
}
private fun mergeReaderMedia(preferred: List<JSONObject>, supplemental: List<JSONObject>): List<JSONObject> {
    fun source(block: JSONObject) = block.text("imageOriginUrl")
        .ifBlank { block.text("embedOriginUrl") }.ifBlank { block.text("videoOriginUrl") }
    val blocks = preferred.toMutableList()
    for (incoming in supplemental.filter { it.text("kind") in setOf("IMAGE", "VIDEO", "EMBED") }) {
        val id = incoming.text("attachmentId")
        val url = source(incoming)
        val existing = blocks.firstOrNull {
            it.text("kind") == incoming.text("kind") && ((id.isNotBlank() && id == it.text("attachmentId")) ||
                (url.isNotBlank() && url == source(it)))
        }
        if (existing == null) blocks += incoming
        else if (existing.text("attachmentId").isBlank() && id.isNotBlank()) existing.put("attachmentId", id)
    }
    return blocks
}
private val instagramDownloadSlots = kotlinx.coroutines.sync.Semaphore(4)

class PublicationImportWorker(context:Context,parameters:WorkerParameters):CoroutineWorker(context,parameters) {
    override suspend fun doWork():Result=withContext(Dispatchers.IO) {
        val id = inputData.getString("id") ?: return@withContext Result.failure()
        val projectId = inputData.getString("libraryProject").orEmpty()
        if (!validLibraryProjectId(projectId)) return@withContext Result.failure()
        val store = LibraryStore.get(applicationContext, projectId)
        val revision = inputData.getLong("revision", 0)
        val pending = store.find(id) ?: return@withContext Result.success()
        val instagramSlot = pending.source == "Instagram"
        if (instagramSlot) instagramDownloadSlots.acquire()
        try {
            val entry = store.claimImport(id, revision) ?: return@withContext Result.success()
            val youtube = youtubeVideoId(entry.url)
            val xPost = xPostId(entry.url)
            val vkPost = vkWallPost(entry.url)
            val maxPath = maxMessagePath(entry.url)
            val directFile = directPublicFileKind(entry.url)
            var retryMedia = false
            when {
                youtube != null -> {
                    val local = entry.content.any { store.usableVideoFile(it, verifySha256 = true) != null }
                    if (local) store.editImport(id, revision) { it.put("state", "READY").remove("error") }
                    else {
                        val original = fetchPublicYouTubeVideo(youtube, store)
                        if (original != null) importDirectAttachment(store, entry, original, revision)
                        else importYouTubePreview(store, entry, youtube, revision)
                    }
                }
                isDirectVideoUrl(entry.url) -> {
                    importDirectAttachment(store, entry, downloadPublicVideo(entry.url, store), revision)
                }
                xPost != null -> {
                    val result = fetchXPost(xPost) { retryMedia = retryMedia || retryableImportFailure(it) }
                    if (result == null) {
                        val verified = store.verifiedOriginals(entry.attachments)
                        store.editImport(id, revision) { record ->
                            val saved = LibraryEntry(record)
                            if (saved.hasCompleteXMedia(verified)) record.put("state", "READY").remove("error")
                            else {
                                saved.web?.put("xImportComplete", false)
                                record.put("state", "PARTIAL")
                                    .put("error", "X не предоставил публичные данные поста. Ссылка сохранена.")
                            }
                        }
                    } else {
                        val retryDownload = applyImportedPage(store, entry, result.bytes, "application/json",
                            result.page.resolved, revision = revision, extracted = result.page, downloadVideo = { mediaUrl ->
                                entry.localImportAsset(mediaUrl, store) ?: downloadPublicVideo(mediaUrl, store, allowUrl = ::xVideoUrl)
                            }) { imageUrl, role ->
                            entry.localImportAsset(imageUrl, store)?.takeIf { it.text("role") == role }
                                ?: downloadImage(imageUrl, store, role, allowUrl = ::xPhotoUrl)
                        }
                        retryMedia = retryMedia || retryDownload
                    }
                }
                vkPost != null || maxPath != null -> {
                    retryMedia = importSocialPublication(applicationContext, store, entry, revision)
                }
                directFile != null && pending.source != "Instagram" -> {
                    val imageOrPdf = try {
                        when (directFile) {
                            PublicFileKind.Image -> downloadImage(entry.url, store, "CONTENT")
                            PublicFileKind.Pdf -> downloadPublicPdf(entry.url, store)
                        }
                    } catch (page: DirectAttachmentHtml) {
                        retryMedia = applyImportedPage(store, entry, page.content, page.mime, page.resolved,
                            revision = revision, downloadVideo = { mediaUrl ->
                                entry.localImportAsset(mediaUrl, store) ?: downloadPublicVideo(mediaUrl, store)
                            }) { imageUrl, role ->
                            entry.localImportAsset(imageUrl, store)?.takeIf { it.text("role") == role }
                                ?: downloadImage(imageUrl, store, role)
                        }
                        null
                    }
                    if (imageOrPdf != null) importDirectAttachment(store, entry, imageOrPdf, revision)
                }
                else -> {
                    val instagramIdentity = instagramPostIdentity(entry.url)
                    if (saveUnsupportedInstagramLink(store, entry, revision)) return@withContext Result.success()
                    val instagram = instagramIdentity != null
                    val url = if (instagram) canonicalUrl(entry.url) else {
                        val destination = webDestination(entry.url)
                        val telegramEmbed = publicTelegramEmbedUrl(destination)
                        if (telegramLinkHost(URI(destination).host) && telegramEmbed == null) {
                            store.editImport(id, revision) {
                                it.put("state", "PARTIAL").put("error", "Ссылка сохранена. Откройте сообщение в Telegram.")
                            }
                            return@withContext Result.success()
                        }
                        telegramEmbed ?: destination
                    }
                    val limit = 4L * 1024 * 1024
                    var accessNotice = ""
                    val instagramWindow = InstagramNetworkWindow().takeIf { instagram }
                    fun <T> metadata(action: () -> T): T = if (instagramWindow != null) instagramWindow.metadata(action) else action()
                    fun <T> transfer(action: () -> T): T = if (instagramWindow != null) instagramWindow.media(action) else action()
                    var (bytes, mime, resolved) = if (instagram) {
                        try {
                            metadata {
                                PublicHttp.withDeadline(System.nanoTime() + TimeUnit.SECONDS.toNanos(18)) {
                                    val original = instagramPublicRequestUrl(entry.url) ?: url
                                    val expected = requireNotNull(instagramIdentity).second
                                    fun load(address: String) = PublicHttp.fetch(address, limit) {
                                        instagramPostIdentity(it)?.second == expected || isInstagramAccessUrl(it)
                                    }
                                    try { load(original) } catch (error: SourceResponseException) {
                                        if (original != url && error.status in setOf(404, 410)) load(url) else throw error
                                    }
                                }
                            }
                        } catch (error: IOException) {
                            if (error is SourceResponseException && error.status !in setOf(401, 403, 404, 410, 429) &&
                                error.status !in 500..599) throw error
                            retryMedia = retryableImportFailure(error)
                            if (error is SourceResponseException && error.status in setOf(401, 403)) {
                                accessNotice = INSTAGRAM_ACCESS_REQUIRED
                            }
                            Triple(byteArrayOf(), "text/html", url)
                        }
                    } else PublicHttp.fetch(url, limit)
                    val pinId = pinterestPinId(resolved)
                    if (pinId != null && extractPageBytes(bytes, mime, resolved, entry.url).pinterestExpectedAssets == 0) {
                        val canonical = "https://www.pinterest.com/pin/$pinId/"
                        val alternative = runCatching { PublicHttp.fetch(canonical, limit) }
                            .getOrNull()?.takeIf { pinterestPinId(it.third) == pinId }
                        if (alternative != null && extractPageBytes(alternative.first, alternative.second,
                                alternative.third, entry.url).pinterestExpectedAssets > 0) {
                            bytes = alternative.first
                            mime = alternative.second
                            resolved = alternative.third
                        }
                    }
                    val attemptedPrimaryRetry = retryMedia
                    val response = if (!instagram) null else if (accessNotice.isNotEmpty()) {
                        ExtractedPage("", "", JSONArray(), "", null, resolved, sourceNotice = accessNotice)
                    } else extractPageBytes(bytes, mime, resolved, entry.url)
                    retryMedia = applyImportedPage(store, entry, bytes, mime, resolved, revision = revision, extracted = response,
                        cacheSourceIcons = { icons -> if (!instagram) SourceIconCache(applicationContext).cacheForImportedUrl(entry.url, declaredIcons = icons) },
                        startInstagramTransfer = instagramWindow?.let { window -> { count -> window.mediaDeadline(count); Unit } },
                        downloadVideo = { mediaUrl ->
                        entry.localImportAsset(mediaUrl, store) ?: transfer { downloadPublicVideo(mediaUrl, store, instagram) }
                    }, getInstagramEmbed = if (instagram) ({ metadata { fetchInstagramEmbed(url, "embed/") } }) else null,
                        getCaptionedEmbed = if (instagram) ({ metadata { fetchInstagramEmbed(url, "embed/captioned/") } }) else null,
                        getAlternateVideoEmbed = instagramIdentity?.takeIf { it.first == "p" }?.let { (_, shortcode) ->
                            { metadata { fetchInstagramEmbed("https://www.instagram.com/reel/$shortcode/", "embed/") } }
                        }) { imageUrl, role ->
                        entry.localImportAsset(imageUrl, store)?.takeIf { it.text("role") == role }
                            ?: transfer { downloadImage(imageUrl, store, role, instagram) }
                    }
                    val saved = store.find(id)
                    retryMedia = (retryMedia || attemptedPrimaryRetry && saved?.state == "PARTIAL") &&
                        saved?.error?.contains(INSTAGRAM_ACCESS_REQUIRED) != true
                }
            }
            // The user already requested this origin's import. Catalog rendering itself never contacts it.
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (!instagramSlot) SourceIconCache(applicationContext).cacheForImportedUrl(entry.url)
            if (retryMedia && runAttemptCount < 2) {
                val pending = store.requeueImport(id, revision)
                if (pending) return@withContext Result.retry()
            }
            if (instagramSlot) scheduleInstagramEnrichment(applicationContext, store, id, revision)
            Result.success()
        } catch(e:Exception) {
            if(e is kotlinx.coroutines.CancellationException)throw e
            val retry = retryableImportFailure(e) && runAttemptCount < 2
            val saved = store.editImport(id, revision) {
                it.put("state", if (retry) "QUEUED" else "PARTIAL")
                    .put("error", e.message?.take(220) ?: "Обработка недоступна. Ссылка сохранена.")
            }
            if (retry && saved) Result.retry() else Result.success()
        } finally {
            if (instagramSlot) instagramDownloadSlots.release()
        }
    }
}

internal suspend fun refineInstagramFromLocalSpeech(context: Context, store: LibraryStore, id: String, revision: Long) {
    val language = automaticReelSpeechLanguage(context, store.projectId) ?: return
    val current = store.find(id) ?: return
    if (current.state != "READY" || current.topic != "Без темы" || current.json.optBoolean("recoveryTopicEdited") ||
        current.hasReaderBodyOverride || current.importRevision != revision) return
    val video = current.content.firstOrNull { it.text("mimeType").startsWith("video/") } ?: return
    if (current.videoTranscripts(video.text("id")).isNotEmpty()) return
    val file = store.usableVideoFile(video, verifySha256 = true) ?: return
    val speech = try {
        transcribeLocalVideo(context, file, language, maxDurationMs = 45_000L)
    } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
        return
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        return
    } catch (_: LinkageError) {
        return
    }
    if (automaticReelSpeechLanguage(context, store.projectId) != language) return
    store.refineInstagramTopic(id, revision, listOf(current.description, current.sharedCaption),
        current.activeSearchScans().take(4), complete = false, media = setOf(video.text("id") to video.text("sha256")),
        audioEvidence = speech.evidenceExcerpt())
}

internal fun fetchInstagramEmbed(canonicalPost: String, suffix: String): InstagramPublicMedia? {
    val url = canonicalPost + suffix
    val path = URI(url).path
    val shortcode = instagramPostIdentity(canonicalPost)?.second ?: return null
    val (body, contentType, resolved) = try {
        PublicHttp.fetch(url, 4L * 1024 * 1024) { address ->
            val target = URI(address)
            isInstagramAccessUrl(address) || target.host == "www.instagram.com" && (target.path == path ||
                (target.path.endsWith("/$suffix") && shortcode ==
                    instagramPostIdentity(address.substringBefore('?').removeSuffix(suffix))?.second))
        }
    } catch (e: SourceResponseException) {
        if (e.status !in setOf(401, 403)) throw e
        return restrictedInstagramMedia()
    }
    if (isInstagramAccessUrl(resolved)) return restrictedInstagramMedia()
    return if (contentType.contains("html", ignoreCase = true)) {
        instagramEmbedMedia(body.toString(Charsets.UTF_8), resolved, canonicalPost)
    } else null
}

internal fun LibraryEntry.localImportAsset(url: String, store: LibraryStore): JSONObject? =
    attachments.firstOrNull {
        if (it.text("role") !in setOf("", "CONTENT", "ORIGINAL", "POSTER") || hidesMedia(it)) return@firstOrNull false
        val saved = it.text("originUrl")
        saved.isNotBlank() && mediaIdentity(saved) == mediaIdentity(url) && store.verifiedImportAsset(it)
    }

internal fun LibraryStore.verifiedImportAsset(asset: JSONObject): Boolean {
    val file = when (asset.text("mimeType").substringBefore('/')) {
        "video" -> usableVideoFile(asset)
        "image" -> localFile(asset)
        else -> null
    } ?: return false
    return file.length() > 0 && (!asset.has("byteSize") || asset.optLong("byteSize", -1) == file.length()) &&
        runCatching { hash(file).equals(asset.text("sha256"), true) }.getOrDefault(false)
}

// Compute digests in the worker, outside the store monitor. Bind verification to both the attachment
// and its immutable content, so it cannot validate another file after a concurrent edit.
private data class VerifiedImportAsset(val id: String, val digest: String)
private fun JSONObject.importKey() = VerifiedImportAsset(text("id"), text("sha256").lowercase())

private fun LibraryStore.verifiedOriginals(assets: List<JSONObject>): Set<VerifiedImportAsset> =
    assets.asSequence().filter { it.text("role") in setOf("CONTENT", "ORIGINAL", "") }
        .filter { verifiedImportAsset(it) }.map { it.importKey() }.toSet()

private fun LibraryEntry.verifiedIds(verified: Set<VerifiedImportAsset>): Set<String> =
    attachments.filter { it.importKey() in verified }.mapTo(hashSetOf()) { it.text("id") }

private fun LibraryEntry.hasCompleteXMedia(verified: Set<VerifiedImportAsset>): Boolean {
    val previous = web ?: return false
    if (!previous.optBoolean("xImportComplete")) return false
    val expected = previous.optInt("xExpectedAssets")
    val media = previous.optJSONArray("readerBlocks")?.objects().orEmpty().filter { it.text("kind") in setOf("IMAGE", "VIDEO") }
    val ids = verifiedIds(verified)
    return media.size >= expected && media.all { it.text("attachmentId") in ids }
}

internal fun retryableImportFailure(error: Exception): Boolean = error is IOException &&
    (error !is SourceResponseException || error.status in 500..599 || error.status == 429)

private fun importDirectAttachment(store: LibraryStore, entry: LibraryEntry, asset: JSONObject, revision: Long) {
    store.editImport(entry.id, revision) { record ->
        val existing = record.optJSONArray("attachments") ?: JSONArray()
        val duplicate = existing.objects().firstOrNull { it.text("sha256") == asset.text("sha256") }
        if (duplicate == null) existing.put(asset)
        else {
            if (duplicate.text("role") in setOf("POSTER", "COVER")) duplicate.put("role", "CONTENT")
            for (key in listOf("mimeType", "byteSize", "width", "height", "durationMs")) {
                asset.opt(key)?.let { duplicate.put(key, it) }
            }
        }
        if (record.text("recoveryTitleOrigin") == "fallback") {
            val name = URI(entry.url).path.orEmpty().substringAfterLast('/').trim()
            if (name.isNotBlank()) record.put("title", name)
        }
        record.put("attachments", existing).put("state", "READY").remove("error")
    }
}

private fun importYouTubePreview(store: LibraryStore, entry: LibraryEntry, videoId: String, revision: Long) {
    val assets = JSONArray()
    val watch = "https://www.youtube.com/watch?v=$videoId"
    val metadata = runCatching {
        val (bytes, _, _) = PublicHttp.fetch("https://www.youtube.com/oembed?url=$watch&format=json", 64 * 1024L)
        JSONObject(bytes.toString(Charsets.UTF_8))
    }.getOrNull()
    val title = metadata?.text("title").orEmpty()
    try {
        assets.put(downloadImage("https://i.ytimg.com/vi/$videoId/hqdefault.jpg", store, "POSTER"))
    } catch (_: IOException) {
        // The watch action still works when the thumbnail is unavailable.
    } catch (_: IllegalArgumentException) {
        // Keep the link if the thumbnail response is not a valid image.
    }
    val web = JSONObject().put("requestedUrl", entry.url).put("resolvedUrl", entry.url)
        .put("title", title).put("readerBlocks", JSONArray().put(videoBlock("EMBED", watch)))
    metadata?.let { data ->
        web.put("author", data.text("author_name"))
        normalizeAuthorProfile(data.text("author_url"), "YouTube")?.let { web.put("authorUrl", it) }
    }
    store.editImport(entry.id, revision) { record ->
        if (record.text("recoveryTitleOrigin") == "fallback" && title.isNotBlank()) record.put("title", title)
        if (!LibraryEntry(record).hasReaderBodyOverride) record.applyAutomaticOrganization(
            organizeLink(entry.url, title = title, sharedCaption = LibraryEntry(record).sharedCaption))
        mergePublication(record, web, assets)
        record.put("state", "PARTIAL").put("error", "YouTube воспроизводит ролик в источнике.")
    }
}

internal fun <T> firstDownload(urls: List<String>, fetch: (String) -> T): T =
    firstDownload(urls, ::retryableImportFailure, fetch)

private fun <T> firstDownload(urls: List<String>, retryable: (Exception) -> Boolean, fetch: (String) -> T): T {
    var failure: Exception? = null
    for (url in urls.filter(String::isNotBlank).distinct()) {
        try {
            return fetch(url)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            if (failure == null || e is ImportStorageException ||
                (failure !is ImportStorageException && retryable(e))) failure = e
        }
    }
    throw failure ?: IOException("Медиа недоступно")
}

private fun missingPinterestSlides(record: JSONObject, verified: Set<VerifiedImportAsset>, incomingCount: Int = 0): String? {
    val saved = LibraryEntry(record)
    val web = saved.web
    val expected = maxOf(web?.optInt("pinterestExpectedAssets") ?: 0, incomingCount)
    if (expected <= 0) return null
    val localIds = saved.attachments.asSequence().filter {
        it.text("mimeType").startsWith("image/") && it.importKey() in verified
    }.map { it.text("id") }.filter(String::isNotBlank).toSet()
    val count = web?.optJSONArray("readerBlocks")?.objects().orEmpty().count { slide ->
        slide.text("kind") == "IMAGE" && slide.text("attachmentId") in localIds
    }
    return if (count < expected) "Сохранено слайдов: $count из $expected." else null
}

internal suspend fun applyImportedPage(
    store: LibraryStore,
    entry: LibraryEntry,
    bytes: ByteArray,
    mime: String,
    resolved: String,
    downloadVideo: ((url: String) -> JSONObject)? = null,
    getInstagramEmbed: (() -> InstagramPublicMedia?)? = null,
    getCaptionedEmbed: (() -> InstagramPublicMedia?)? = null,
    getAlternateVideoEmbed: (() -> InstagramPublicMedia?)? = null,
    revision: Long? = null,
    cacheSourceIcons: ((List<String>) -> Unit)? = null,
    extracted: ExtractedPage? = null,
    instagramVisualText: (suspend (List<Pair<File, JSONObject>>) -> List<String>)? = null,
    startInstagramTransfer: ((Int) -> Unit)? = null,
    download: (url: String, role: String) -> JSONObject,
): Boolean {
    val id = entry.id
    require(extracted != null || mime.contains("html", ignoreCase = true)) { "Это файл: добавьте его через системное меню «Поделиться»" }
    val instagram = entry.source == "Instagram"
    val telegram = telegramLinkHost(URI(resolved).host)
    val xPost = extracted != null && xPostId(resolved) != null
    val social = vkWallPost(entry.url) != null || maxMessagePath(entry.url) != null
    val extractedPage = extracted ?: extractPageBytes(bytes, mime, resolved, entry.url)
    val photoAlias = instagramPostIdentity(entry.url)?.first == "reel" &&
        extractedPage.instagramKind != "VIDEO" && !entry.expectsInstagramVideo(allowRouteHint = false) &&
        entry.content.none { it.text("mimeType").startsWith("video/") }
    val verifiedPrimaryPhoto = photoAlias && extractedPage.instagramPermalinkRoute == "p" &&
        extractedPage.instagramKind == "PHOTO" && extractedPage.blocks.length() == 1
    val expectsVideo = instagram && entry.expectsInstagramVideo() && !verifiedPrimaryPhoto
    val primary = if (expectsVideo && extractedPage.instagramKind == "PHOTO") {
        extractedPage.copy(
            cover = extractedPage.cover ?: extractedPage.blocks.optJSONObject(0)?.text("imageOriginUrl")?.takeIf(String::isNotBlank),
            blocks = JSONArray(), instagramKind = "", instagramExpectedAssets = 1,
        )
    } else extractedPage
    if (!instagram && sourceIconOrigin(entry.url) == sourceIconOrigin(resolved) && primary.iconCandidates.isNotEmpty()) {
        try { cacheSourceIcons?.invoke(primary.iconCandidates) }
        catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        catch (_: Exception) { /* Source artwork cannot turn a saved publication into an import failure. */ }
    }
    var retryMedia = false
    val transferFailures = linkedSetOf<String>()
    val socialIssues = extractedPage.socialIssues.toMutableSet()
    val retryTransfer: (Exception) -> Boolean =
        if (social) { error -> socialTransferIssue(error).retryable } else ::retryableImportFailure
    fun recordMediaFailure(stage: String, error: Exception) {
        if (social) {
            val issue = socialTransferIssue(error)
            socialIssues += issue
            retryMedia = retryMedia || issue.retryable
        } else retryMedia = retryMedia || retryableImportFailure(error)
        if (!instagram) return
        val reason = if (error is SourceResponseException) "HTTP ${error.status}" else error.javaClass.simpleName
        transferFailures += "$stage/$reason"
    }
    val alternateVideo = getAlternateVideoEmbed?.takeUnless { primary.instagramKind == "CAROUSEL" }
    val videoEmbed = alternateVideo?.let { load ->
        { load()?.takeIf { it.restricted || it.kind == "VIDEO" && it.assets.any { asset -> asset.kind == "VIDEO" } } }
    }
    val embeds = listOfNotNull(getInstagramEmbed, getCaptionedEmbed, videoEmbed).map { load ->
        lazy { runCatching { load() } }
    }
    var restrictedInstagramEmbed = false
    fun embedMedia() = embeds.asSequence().mapNotNull { source ->
        val media = source.value.getOrElse { error ->
            if (error is kotlinx.coroutines.CancellationException) throw error
            if (error is Exception) recordMediaFailure("embed", error)
            null
        }
        media
    }.takeWhile { media ->
        if (media.restricted) restrictedInstagramEmbed = true
        !media.restricted
    }
    var knownVideo = expectsVideo || primary.instagramKind == "VIDEO"
    val page = if (instagram && primary.sourceNotice != INSTAGRAM_ACCESS_REQUIRED &&
        (primary.blocks.length() == 0 || primary.blocks.length() < primary.instagramExpectedAssets ||
            knownVideo && primary.blocks.objects().none { it.text("kind") == "VIDEO" })) {
        var result = primary
        for (media in embedMedia()) {
            if (knownVideo && media.kind != "VIDEO" && media.assets.none { it.kind == "VIDEO" }) {
                // A reel-shaped address may point at a photo. Require Instagram's matching
                // post permalink and keep the video expectation of previously verified videos.
                val confirmedPhoto = media.kind == "PHOTO" && media.permalinkRoute == "p" &&
                    photoAlias && media.assets.isNotEmpty()
                if (!confirmedPhoto) continue
                knownVideo = false
                result = extractedPage
            }
            result = result.withInstagramEmbed(media)
            if (result.blocks.length() > 0 && result.blocks.length() >= result.instagramExpectedAssets) break
        }
        result
    } else primary
    val hasBody = page.blocks.hasArticleBody()
    val hasMetadata = page.description.isNotBlank() || page.cover != null || (instagram && page.title.isNotBlank())
    val hasVideo = page.blocks.objects().any { it.text("kind") in setOf("VIDEO", "EMBED") }
    val hasPhoto = page.blocks.objects().any { it.text("kind") == "IMAGE" }
    val vcArticle = sourceName(resolved) == "VC"
    val canPersist = xPost || hasBody || hasMetadata || hasVideo || hasPhoto || page.pinterestExpectedAssets > 0
    val failures = linkedSetOf<String>()
    if (!social && page.sourceNotice.isNotBlank()) failures += page.sourceNotice
    if ((entry.web?.optInt("pinterestExpectedAssets") ?: 0) > 0 && page.pinterestExpectedAssets == 0) {
        val verified = store.verifiedOriginals(entry.attachments)
        store.editImport(id, revision) { record ->
            val failure = missingPinterestSlides(record, verified)
            record.put("state", if (failure == null) "READY" else "PARTIAL")
            if (failure == null) record.remove("error") else record.put("error", failure)
        }
        return false
    }
    if (!instagram && !xPost && page.pinterestExpectedAssets == 0 && !hasBody && !hasVideo && !hasPhoto) {
        if (social) socialIssues += SocialSourceIssue.Empty
        else failures += "Текст для чтения офлайн не найден. Ссылка сохранена."
    }
    if (!canPersist) {
        val reason = when {
            instagram && (restrictedInstagramEmbed || page.sourceNotice == INSTAGRAM_ACCESS_REQUIRED) -> INSTAGRAM_ACCESS_REQUIRED
            instagram -> INSTAGRAM_CONTENT_UNAVAILABLE
            maxMessagePath(entry.url) != null -> "Текст и вложения сообщения доступны в MAX. Ссылка сохранена."
            else -> failures.joinToString(". ")
        }
        val verified = if (instagram) store.verifiedOriginals(entry.attachments) else emptySet()
        store.editImport(id, revision) {
            val saved = LibraryEntry(it)
            val verifiedAttachments = saved.attachments.filter { asset -> asset.importKey() in verified }
            val videoAvailable = verifiedAttachments.any { asset -> asset.text("mimeType").startsWith("video/") }
            val expected = saved.web?.optInt("instagramExpectedAssets") ?: 0
            val ids = verifiedAttachments.mapTo(hashSetOf()) { asset -> asset.text("id") }
            val savedOrder = saved.instagramMediaOrder()
            val retained = savedOrder.count { id -> id in ids }
            val complete = (expected > 0 && retained >= expected && (!knownVideo || videoAvailable)) ||
                (knownVideo && videoAvailable && savedOrder.isEmpty() && expected <= 1)
            it.put("state", if (complete) "READY" else "PARTIAL")
            when {
                complete -> it.remove("error")
                retained > 0 && expected > retained -> {
                    val details = "Сохранено медиа: $retained из $expected."
                    it.put("error", if (reason == INSTAGRAM_ACCESS_REQUIRED) "$details $reason" else details)
                }
                else -> it.put("error", reason)
            }
        }
        return !restrictedInstagramEmbed && page.sourceNotice != INSTAGRAM_ACCESS_REQUIRED &&
            retryMedia && store.find(id)?.state == "PARTIAL"
    }

    val classificationUrl = if (instagram) entry.url else resolved
    val organization = organizeLink(classificationUrl, page.title, page.description, page.section, page.tags,
        articleText = page.readable, sharedCaption = entry.sharedCaption)
    val web = JSONObject().put("requestedUrl", entry.url).put("resolvedUrl", resolved)
        .put("title", page.title).put("description", page.description)
        .put("readableText", if (hasBody) page.readable else "").put("readerBlocks", page.blocks)
        .put("fetchedAt", System.currentTimeMillis())
    if (bytes.isNotEmpty()) {
        web.put("pageSha256", java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) })
    }
    if (page.author.isNotBlank()) web.put("author", page.author)
    if (page.authorUrl.isNotBlank()) web.put("authorUrl", page.authorUrl)
    if (page.publishedAt.isNotBlank()) web.put("publishedAt", page.publishedAt)
    if (xPost) web.put("xImported", true)
    if (instagram && page.instagramKind.isNotBlank()) {
        web.put("instagramKind", page.instagramKind).put("instagramExpectedAssets", page.instagramExpectedAssets)
    }
    val staged = store.editImport(id, revision) { record ->
        if (record.text("recoveryTitleOrigin") == "fallback" && page.title.isNotBlank()) {
            val display = importPreviewTitle(page.title, page.author, page.description.ifBlank { page.readable }, entry.source)
            if (instagram) record.put("recoverySourceHeading", page.title)
            record.put("title", display).remove("recoveryTitleFromCaption")
        }
        if (!LibraryEntry(record).hasReaderBodyOverride) {
            record.applyAutomaticOrganization(if (instagram) organization.copy(topic = null, confidence = 0) else organization)
        }
        if (record.optJSONObject("webPublication") == null) {
            // Text stays available if background photo download is interrupted.
            mergePublication(record, JSONObject(web.toString()), JSONArray())
        }
    }
    if (!staged) return false
    val assets = JSONArray()
    if (instagram) startInstagramTransfer?.invoke(page.instagramExpectedAssets)
    val byUrl = mutableMapOf<String, JSONObject>()
    fun checkpoint(asset: JSONObject): Boolean = store.editImport(id, revision) { record ->
        val previous = LibraryEntry(record).web
        val currentKind = previous?.text("instagramKind").orEmpty().ifBlank { page.instagramKind }
        val progress = JSONObject().put("instagramKind", currentKind)
            .put("readableText", previous?.text("readableText").orEmpty())
            .put("readerBlocks", JSONArray(page.blocks.toString()))
        mergePublication(record, progress, JSONArray().put(asset))
    }
    val videos = page.blocks.objects().filter { it.text("kind") == "VIDEO" }
    suspend fun downloadVideos(): Boolean {
        for (block in videos.take(when { instagram -> 24; telegram -> 10; xPost -> 4; else -> 3 })) {
            try {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                val address = block.text("embedOriginUrl")
                val candidates = listOf(address) + block.optJSONArray("alternateVideoUrls")?.strings().orEmpty()
                val asset = downloadVideo?.let { fetch ->
                    try {
                        firstDownload(candidates, retryTransfer, fetch)
                    } catch (failure: Exception) {
                        if (failure is kotlinx.coroutines.CancellationException) throw failure
                        if (!instagram) throw failure
                        val singleVideo = page.instagramKind == "VIDEO" && page.instagramExpectedAssets == 1 && videos.size == 1
                        if (!singleVideo && page.instagramKind != "CAROUSEL") throw failure
                        recordMediaFailure("video", failure)
                        val attempted = candidates.toMutableSet()
                        var usable: JSONObject? = null
                        var lastFailure = failure
                        for (source in embedMedia()) {
                            val alternative = if (singleVideo) source.assets.singleOrNull()?.takeIf { it.kind == "VIDEO" }
                                else matchingInstagramCarouselAsset(source, page.instagramExpectedAssets, "VIDEO", candidates)
                            if (alternative == null) continue
                            val remaining = (listOf(alternative.url) + alternative.alternates).filter(attempted::add)
                            if (remaining.isEmpty()) continue
                            try {
                                usable = firstDownload(remaining, fetch)
                                break
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                if (retryableImportFailure(e)) lastFailure = e
                            }
                        }
                        usable ?: throw lastFailure
                    }
                }
                if (asset != null) {
                    block.put("attachmentId", asset.text("id"))
                    assets.put(asset)
                    if (instagram && revision != null) {
                        // A complete, validated video is playable even while other slides are being fetched.
                        if (!checkpoint(asset)) return false
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (error: Exception) {
                recordMediaFailure("video", error)
            }
        }
        return true
    }
    if (instagram && !downloadVideos()) return false
    val images = web.getJSONArray("readerBlocks").objects().filter { it.text("kind") == "IMAGE" }
    val imageUrls = images.map { it.text("imageOriginUrl") }.toSet()
    val urls = (if (vcArticle) listOfNotNull(page.cover) + imageUrls else imageUrls + listOfNotNull(page.cover)).distinct()
    for (url in urls.take(24)) {
        try {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            val role = if (url == page.cover && (url !in imageUrls || !(instagram || telegram || vcArticle || xPost || social))) "POSTER" else "CONTENT"
            val alternatives = images.firstOrNull { it.text("imageOriginUrl") == url }
                ?.optJSONArray("alternateImageUrls")?.strings().orEmpty() +
                if (url == page.cover) page.coverAlternates else emptyList()
            val candidates = listOf(url) + alternatives
            val asset = try {
                firstDownload(candidates, retryTransfer) { download(it, role) }
            } catch (failure: Exception) {
                if (failure is kotlinx.coroutines.CancellationException) throw failure
                if (!instagram || role != "CONTENT") throw failure
                val singlePhoto = page.instagramKind == "PHOTO" && images.size == 1 && page.instagramExpectedAssets == 1
                if (!singlePhoto && page.instagramKind != "CAROUSEL") throw failure
                recordMediaFailure("image", failure)
                val attempted = candidates.toMutableSet()
                var usable: JSONObject? = null
                var lastFailure = failure
                for (source in embedMedia()) {
                    val image = if (singlePhoto) source.assets.singleOrNull()
                        ?.takeIf { source.kind == "PHOTO" && source.count == 1 && it.kind == "IMAGE" }
                    else matchingInstagramCarouselAsset(source, page.instagramExpectedAssets, "IMAGE", candidates)
                    if (image == null) continue
                    val remaining = (listOf(image.url) + image.alternates).filter(attempted::add)
                    if (remaining.isEmpty()) continue
                    try {
                        usable = firstDownload(remaining) { download(it, role) }
                        break
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (retryableImportFailure(e)) lastFailure = e
                    }
                }
                usable ?: throw lastFailure
            }
            assets.put(asset)
            byUrl[url] = asset
            if (instagram && revision != null && role == "CONTENT") {
                images.filter { it.text("imageOriginUrl") == url }.forEach { it.put("attachmentId", asset.text("id")) }
                if (!checkpoint(asset)) return false
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (error: Exception) {
            recordMediaFailure(if (url in imageUrls) "image" else "poster", error)
            if (!instagram && !xPost && !social && page.pinterestExpectedAssets == 0) failures += "Часть изображений недоступна"
        }
    }
    if (!instagram && !downloadVideos()) return false
    if (!instagram && page.pinterestExpectedAssets == 0 && urls.size > 24) {
        if (social) socialIssues += SocialSourceIssue.FileUnavailable else failures += "Загружены первые 24 изображения"
    }
    if (!instagram) {
        val cover = byUrl[page.cover] ?: if (vcArticle) images.firstNotNullOfOrNull { byUrl[it.text("imageOriginUrl")] } else null
        cover?.let { web.put("articleCoverId", it.text("id")) }
    }
    else page.blocks.objects().firstOrNull { it.text("kind") in setOf("IMAGE", "VIDEO") }
        ?.takeIf { it.text("kind") == "IMAGE" }?.let { firstImage ->
            byUrl[firstImage.text("imageOriginUrl")]?.let { web.put("articleCoverId", it.text("id")) }
        }
    for (block in images) byUrl[block.text("imageOriginUrl")]?.let { block.put("attachmentId", it.text("id")) }
    if (page.pinterestExpectedAssets > 0) web.put("pinterestExpectedAssets", page.pinterestExpectedAssets)
    val originalIds = page.blocks.objects().map { it.text("attachmentId") }.filter(String::isNotBlank)
    if (social && page.blocks.objects().any { it.text("kind") == "EMBED" }) socialIssues += SocialSourceIssue.SourceOnlyVideo
    if (!instagram && !xPost && !social && page.blocks.objects().any { it.text("kind") == "EMBED" || (it.text("kind") == "VIDEO" && it.text("attachmentId").isBlank()) }) {
        failures += "Видео доступно в источнике."
    }
    val verified = when {
        instagram || social || page.pinterestExpectedAssets > 0 ->
            store.verifiedOriginals((assets.objects() + entry.attachments).distinctBy { it.importKey() })
        xPost && originalIds.size < maxOf(page.xExpectedAssets, entry.web?.optInt("xExpectedAssets") ?: 0) ->
            store.verifiedOriginals(entry.attachments)
        else -> emptySet()
    }
    val requiresVideo = knownVideo || page.instagramKind == "VIDEO"
    val hasInstagramOriginals = instagram && verified.isNotEmpty()
    val captions = listOf(page.description.ifBlank { entry.description }, entry.sharedCaption)
    val instagramTopic = if (hasInstagramOriginals) {
        InstagramTopicEvidence.match(captions, emptyList(), store.instagramTopics(), entry.boundTopicSpeech())
    } else null
    val savedCurrent = store.editImport(id, revision) { record ->
        val saved = LibraryEntry(record)
        if (social) {
            val blocks = page.blocks.objects().filter { it.text("kind") in setOf("IMAGE", "VIDEO", "EMBED") }
            val previous = saved.socialImportDetails()
            val expected = if (page.socialIssues.isEmpty() && page.socialSourceConfirmed && page.socialExpectedAttachments != null)
                page.socialExpectedAttachments else maxOf(page.socialExpectedAttachments ?: blocks.size, previous?.expected ?: 0)
            val validIds = saved.verifiedIds(verified) - saved.attachments.filter(saved::hidesMedia).map { it.text("id") }.toSet()
            val oldBlocks = saved.web?.optJSONArray("readerBlocks")?.objects().orEmpty().filter { it.text("attachmentId") in validIds }
            fun mediaKey(block: JSONObject) = block.text("kind") to mediaIdentity(
                block.text("imageOriginUrl").ifBlank { block.text("embedOriginUrl") })
            val fetchedIds = assets.objects().filter { it.importKey() in verified && !saved.hidesMedia(it) }
                .mapTo(hashSetOf()) { it.text("id") }
            val retained = oldBlocks.associateBy(::mediaKey)
            for (block in blocks) if (block.text("attachmentId") !in fetchedIds) {
                val oldId = retained[mediaKey(block)]?.text("attachmentId")
                if (oldId == null) block.remove("attachmentId") else block.put("attachmentId", oldId)
            }
            val verifiedIds = fetchedIds + validIds
            val currentCounts = blocks.filter { it.text("attachmentId") in verifiedIds }.groupingBy(::mediaKey).eachCount()
            val retainedCounts = oldBlocks.groupingBy(::mediaKey).eachCount()
            val count = (currentCounts.keys + retainedCounts.keys).sumOf { key ->
                maxOf(currentCounts[key] ?: 0, retainedCounts[key] ?: 0)
            }.coerceAtMost(expected)
            if (count < expected) socialIssues += page.socialFallbackIssues
            if (count < expected && socialIssues.isEmpty()) socialIssues += SocialSourceIssue.FileUnavailable
            // An incomplete API response must not reorder an already saved gallery.
            if (oldBlocks.isNotEmpty() && (count < expected || blocks.size < oldBlocks.size)) {
                val remaining = retainedCounts.toMutableMap()
                val additional = blocks.filter { block ->
                    val key = mediaKey(block)
                    val copies = remaining[key] ?: 0
                    if (copies > 0) remaining[key] = copies - 1
                    copies == 0
                }
                val incoming = page.blocks.objects()
                web.put("readerBlocks", JSONArray(incoming.filter { it.text("kind") !in setOf("IMAGE", "VIDEO", "EMBED") } +
                    oldBlocks + additional))
            }
            val details = SocialImportDetails(socialIssues, expected, count)
            record.put("recoverySocialImportDetails", details.encode())
            if (count < expected || socialIssues.isNotEmpty()) failures += details.summary()
            retryMedia = retryMedia || socialIssues.any(SocialSourceIssue::retryable)
        }
        if (xPost) {
            val previous = saved.web
            val previousExpected = previous?.optInt("xExpectedAssets") ?: 0
            val expected = maxOf(previousExpected, page.xExpectedAssets)
            val previousComplete = saved.hasCompleteXMedia(verified)
            val coverUseful = page.cover != null && originalIds.isEmpty()
            val incomplete = originalIds.size < expected
            if (incomplete && previousComplete && previousExpected >= page.xExpectedAssets) {
                record.put("state", "READY").remove("error")
                return@editImport
            }
            if (incomplete && previous?.optBoolean("xImported") == true) {
                val validIds = saved.verifiedIds(verified)
                val previousFiles = previous.optJSONArray("readerBlocks")?.objects().orEmpty()
                    .filter { it.text("attachmentId") in validIds }
                    .associateBy { it.text("imageOriginUrl").ifBlank { it.text("embedOriginUrl") } }
                val blocks = page.blocks.objects().filter { it.text("kind") in setOf("IMAGE", "VIDEO") }
                if (blocks.isNotEmpty()) {
                    for (block in blocks.filter { it.text("attachmentId").isBlank() }) {
                        val address = block.text("imageOriginUrl").ifBlank { block.text("embedOriginUrl") }
                        val oldId = previousFiles[address]?.text("attachmentId") ?: continue
                        block.put("attachmentId", oldId)
                    }
                } else if (previousFiles.isNotEmpty()) {
                    previousFiles.values.forEach { page.blocks.put(it) }
                }
            }
            val savedCount = page.blocks.objects().count { it.text("attachmentId").isNotBlank() }
            val missing = savedCount < expected
            web.put("xExpectedAssets", expected).put("xImportComplete", !missing)
            if (missing) failures += if (savedCount > 0) "X: сохранено вложений $savedCount из $expected."
                else if (coverUseful || page.readable.isNotBlank()) "X не предоставил оригиналы вложений. Доступная часть поста сохранена."
                else "X не предоставил файлы поста. Ссылка сохранена."
        }
        if (instagram) {
            val oldOrder = saved.web?.optJSONArray("instagramOriginalIds")?.strings().orEmpty()
            val durableContent = saved.attachments.filter { it.importKey() in verified }
            val validIds = durableContent.map { it.text("id") }.toSet()
            val verifiedExisting = oldOrder.count { it in validIds }
            val oldCount = saved.web?.optInt("instagramExpectedAssets") ?: 0
            val incoming = page.blocks.objects()
            if (page.instagramKind == "CAROUSEL" && incoming.size == page.instagramExpectedAssets &&
                oldCount <= page.instagramExpectedAssets) {
                val oldByUrl = saved.web?.optJSONArray("readerBlocks")?.objects().orEmpty()
                    .filter { it.text("attachmentId") in validIds }
                    .associateBy { it.text("kind") to it.instagramMediaAddress() }
                for (slide in incoming.filter { it.text("attachmentId").isBlank() }) {
                    val address = slide.instagramMediaAddress().takeIf(String::isNotBlank) ?: continue
                    oldByUrl[slide.text("kind") to address]?.let { slide.put("attachmentId", it.text("attachmentId")) }
                }
            }
            val incomingIds = incoming.map { it.text("attachmentId") }.filter(String::isNotBlank)
            if (page.instagramKind.isNotBlank()) {
                web.put("instagramKind", page.instagramKind).put("instagramExpectedAssets", page.instagramExpectedAssets)
                web.put("instagramVideoVerified", page.instagramKind == "VIDEO")
                if (incomingIds.isNotEmpty()) web.put("instagramOriginalIds", JSONArray(incomingIds))
            }
            val legacyCount = saved.json.optJSONObject("publication")?.optInt("contentCount") ?: 0
            val legacyKind = saved.json.optJSONObject("publication")?.text("kind").orEmpty()
            val legacyContent = durableContent.filter { isInstagramMediaUrl(it.text("originUrl")) }
            val durableLegacy = legacyCount > 0 && legacyContent.size >= legacyCount &&
                (legacyKind != "VIDEO" || legacyContent.any {
                    it.text("mimeType").startsWith("video/")
                })
            val durableVideo = durableContent.any { it.text("mimeType").startsWith("video/") }
            // A fallback embed can expose only the first slide of a known carousel.
            // Its self-reported count must not shrink the gallery or mask a missing local slide.
            val weakerResponse = oldCount > page.instagramExpectedAssets
            val complete = !weakerResponse && incomingIds.isNotEmpty() && incomingIds.size == page.instagramExpectedAssets &&
                (!requiresVideo || assets.objects().any { it.text("mimeType").startsWith("video/") && it.importKey() in verified })
            val retained = oldCount > 0 && verifiedExisting >= oldCount && oldCount >= page.instagramExpectedAssets
            if (weakerResponse || (retained && !complete)) {
                web.remove("articleCoverId")
                web.remove("instagramOriginalIds")
                web.remove("instagramExpectedAssets")
                web.remove("instagramKind")
                web.remove("instagramVideoVerified")
            }
            if (!complete && !(retained && (!requiresVideo || durableVideo)) && !(durableLegacy && (!requiresVideo || durableVideo)) &&
                !(requiresVideo && durableVideo && page.instagramExpectedAssets <= 1 && oldCount <= 1)) {
                val count = maxOf(incomingIds.size, verifiedExisting)
                val expected = maxOf(page.instagramExpectedAssets, oldCount)
                val hasPoster = byUrl[page.cover]?.text("role") == "POSTER" ||
                    saved.localCover(store)?.text("role") == "POSTER"
                if (restrictedInstagramEmbed) failures += INSTAGRAM_ACCESS_REQUIRED
                failures += when {
                    count > 0 && expected > count -> "Сохранено медиа: $count из $expected."
                    restrictedInstagramEmbed -> INSTAGRAM_ACCESS_REQUIRED
                    requiresVideo && hasPoster -> "Сохранена обложка. Видео недоступно для загрузки из Instagram."
                    requiresVideo -> "Видео недоступно для загрузки из Instagram."
                    hasPoster -> "Сохранена обложка. Instagram не предоставил файл публикации."
                    else -> "Instagram не предоставил оригиналы для загрузки."
                }
            }
        }
        mergePublication(record, web, assets)
        if (instagram && !LibraryEntry(record).hasReaderBodyOverride) {
            val preservedDecision = record.optBoolean("recoveryInstagramTopic")
            record.applyInstagramTopic(instagramTopic, verifiedContent = hasInstagramOriginals &&
                failures.isEmpty() && !preservedDecision)
        }
        if (page.pinterestExpectedAssets > 0) missingPinterestSlides(record, verified, page.pinterestExpectedAssets)?.let(failures::add)
        record.put("state", if (failures.isEmpty()) "READY" else "PARTIAL")
        if (failures.isEmpty()) record.remove("error") else record.put("error", failures.joinToString(". "))
    }
    if (savedCurrent && instagramVisualText != null && hasInstagramOriginals &&
        store.instagramTopics().isNotEmpty() && !entry.json.optBoolean("recoveryTopicEdited") && !entry.hasReaderBodyOverride) {
        val current = store.find(id)
        if (current != null && !current.json.optBoolean("recoveryTopicEdited") && !current.hasReaderBodyOverride) {
            val ids = current.web?.optJSONArray("instagramOriginalIds")?.strings().orEmpty().toSet()
            val instagramFiles = galleryAssets(current, null)
                .filter { it.importKey() in verified && (ids.isEmpty() || it.text("id") in ids) }
                .mapNotNull { asset -> store.localFile(asset)?.let { it to asset } }
            if (instagramFiles.isNotEmpty()) {
                val visualText = instagramVisualText(instagramFiles)
                store.refineInstagramTopic(id, revision, captions, visualText, complete = failures.isEmpty(),
                    media = instagramFiles.mapTo(hashSetOf()) { (_, asset) -> asset.text("id") to asset.text("sha256") })
            }
        }
    }
    if (revision != null && transferFailures.isNotEmpty()) {
        android.util.Log.i("PublicationImport", "Instagram transfer: ${store.find(id)?.state}, expected=${page.instagramExpectedAssets}, failures=$transferFailures")
    }
    return savedCurrent && retryMedia && !restrictedInstagramEmbed && store.find(id)?.state == "PARTIAL"
}

internal fun matchingInstagramCarouselAsset(
    source: InstagramPublicMedia, expected: Int, kind: String, candidates: List<String>,
): InstagramAsset? {
    if (source.restricted || source.kind != "CAROUSEL" || expected < 2 || source.count != expected) return null
    val paths = candidates.filter(::isInstagramMediaUrl).mapTo(hashSetOf(), ::mediaIdentity)
    return source.assets.singleOrNull { slide ->
        slide.kind == kind && (listOf(slide.url) + slide.alternates).any {
            isInstagramMediaUrl(it) && mediaIdentity(it) in paths
        }
    }
}

private fun JSONObject.instagramMediaAddress(): String = mediaIdentity(text("imageOriginUrl").ifBlank { text("embedOriginUrl") })
internal fun importWorkName(id: String, revision: Long, projectId: String = ""): String {
    val prefix = if (projectId.isEmpty()) "publication" else "publication-project-$projectId"
    return if (revision == 0L) "$prefix-$id" else "$prefix-$id-$revision"
}

internal fun cancelScheduledImport(context: Context, id: String, revision: Long, projectId: String = "") {
    try {
        WorkManager.getInstance(context).cancelUniqueWork(importWorkName(id, revision, projectId))
    } catch (e: IllegalStateException) {
        android.util.Log.e("PublicationImport", "Could not stop background work; its result will be discarded", e)
    }
}

internal fun scheduleImport(context: Context, id: String, revision: Long, projectId: String = "") {
    val network = if (ImportPreferences(context, projectId).read().unmeteredOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
    val work = OneTimeWorkRequestBuilder<PublicationImportWorker>()
        .setInputData(workDataOf("id" to id, "revision" to revision, "libraryProject" to projectId))
        .setConstraints(Constraints.Builder().setRequiredNetworkType(network).build())
        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build()
    val workName = importWorkName(id, revision, projectId)
    try {
        val result = WorkManager.getInstance(context).enqueueUniqueWork(workName, ExistingWorkPolicy.KEEP, work).result
        result.addListener({
            try {
                result.get()
            } catch (e: ExecutionException) {
                android.util.Log.e("PublicationImport", "Background import not scheduled; material remains in queue", e.cause)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }, ContextCompat.getMainExecutor(context))
    } catch (e: IllegalStateException) {
        android.util.Log.e("PublicationImport", "Could not enqueue background import; local material remains saved", e)
    }
}
