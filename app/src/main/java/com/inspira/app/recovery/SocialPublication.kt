package com.inspira.app.recovery

import android.content.Context
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.nodes.Document
import java.net.URI
import java.time.Instant

internal enum class SocialSourceIssue(val label: String, val retryable: Boolean = false) {
    Credentials("Проверьте ключ в настройках импорта."),
    Access("У подключения нет доступа к записи."),
    RateLimit("Источник ограничил частоту запросов. Можно повторить позже.", true),
    Temporary("Источник временно недоступен.", true),
    Network("Не удалось подключиться к источнику.", true),
    UnexpectedResponse("Источник вернул ответ неожиданного формата."),
    Empty("Подтверждённая запись не содержит текста или доступных вложений."),
    NotFound("Источник не предоставил указанную запись."),
    FileUnavailable("Источник не отдал один или несколько файлов."),
    FileInvalid("Один или несколько файлов имеют неподдерживаемый формат или не читаются."),
    LocalStorage("Не удалось записать один или несколько файлов на устройство."),
    SourceOnlyVideo("Видео доступно в источнике."),
}

internal data class SocialImportDetails(
    val issues: Set<SocialSourceIssue> = emptySet(),
    val expected: Int? = null,
    val saved: Int? = null,
) {
    fun summary(): String = buildList {
        if (expected != null && saved != null && saved < expected) add("Сохранено вложений: $saved из $expected.")
        else if (saved != null && saved > 0 && issues.isNotEmpty()) add("Ранее сохранённые вложения доступны: $saved.")
        addAll(issues.map(SocialSourceIssue::label))
    }.joinToString(" ")

    fun encode(): JSONObject = JSONObject().put("issues", JSONArray(issues.map(SocialSourceIssue::name)))
        .put("expected", expected).put("saved", saved)
}

internal fun LibraryEntry.socialImportDetails(): SocialImportDetails? {
    val data = json.optJSONObject("recoverySocialImportDetails") ?: return null
    val issues = data.optJSONArray("issues")?.strings().orEmpty()
        .mapNotNull { value -> SocialSourceIssue.entries.firstOrNull { it.name == value } }.toSet()
    return SocialImportDetails(issues, data.optInt("expected", -1).takeIf { it >= 0 },
        data.optInt("saved", -1).takeIf { it >= 0 })
}

internal class ImportStorageException(cause: Exception) : java.io.IOException("Не удалось записать файл на устройство", cause)

internal fun socialTransferIssue(error: Exception): SocialSourceIssue = when (error) {
    is ImportStorageException -> SocialSourceIssue.LocalStorage
    is SourceResponseException -> when (error.status) {
        429 -> SocialSourceIssue.RateLimit
        in 500..599 -> SocialSourceIssue.Temporary
        408 -> SocialSourceIssue.Network
        else -> SocialSourceIssue.FileUnavailable
    }
    is java.io.IOException -> SocialSourceIssue.Network
    else -> SocialSourceIssue.FileInvalid
}

private val vkWallId = Regex("-?[1-9][0-9]{0,18}_[1-9][0-9]{0,18}")

internal fun vkHost(host: String?): Boolean = host?.lowercase() in
    setOf("vk.com", "www.vk.com", "m.vk.com", "vk.ru", "www.vk.ru", "m.vk.ru")

internal fun vkWallPost(url: String): String? {
    val uri = runCatching { URI(url) }.getOrNull() ?: return null
    if (!vkHost(uri.host) || uri.scheme?.lowercase() !in setOf("http", "https") || uri.userInfo != null ||
        uri.port !in setOf(-1, 80, 443)) return null
    val direct = uri.path.orEmpty().trim('/').takeIf { it.startsWith("wall") }?.removePrefix("wall")
    val overlay = uri.query.orEmpty().split('&').firstOrNull { it.startsWith("w=wall") }
        ?.removePrefix("w=wall")?.substringBefore('/')
    return listOfNotNull(direct, overlay).firstOrNull(vkWallId::matches)
}

internal fun vkPostUrl(post: String) = "https://vk.com/wall$post"

internal fun publicVkVideoUrl(url: String): String? {
    val uri = runCatching { URI(url) }.getOrNull() ?: return null
    if ((!vkHost(uri.host) && uri.host?.lowercase() !in setOf("vkvideo.ru", "www.vkvideo.ru")) ||
        uri.scheme?.lowercase() !in setOf("http", "https") || uri.userInfo != null || uri.port !in setOf(-1, 80, 443)) return null
    val path = uri.path.orEmpty().trim('/')
    val route = listOf("video", "clip").firstOrNull(path::startsWith) ?: return null
    val id = path.removePrefix(route).takeIf(vkWallId::matches) ?: return null
    return if (route == "clip") "https://vk.com/clip$id" else "https://vkvideo.ru/video$id"
}

internal fun vkPhotoUrl(url: String): Boolean {
    val uri = publicMediaUri(url) ?: return false
    val host = uri.host.lowercase()
    return listOf("userapi.com", "vkuserphoto.ru", "vk-cdn.net", "vk.me", "vk.com", "vk.ru").any {
        host == it || host.endsWith(".$it")
    }
}

private fun publicMediaUri(url: String): URI? = runCatching { URI(url) }.getOrNull()?.takeIf {
    it.scheme == "https" && it.host != null && it.userInfo == null && it.port in listOf(-1, 443)
}

private fun socialTextBlock(text: String) = JSONObject().put("kind", "PARAGRAPH")
    .put("runs", JSONArray().put(JSONObject().put("text", text)))

internal fun vkPublicPage(doc: Document, requested: String, resolved: String, post: String): ExtractedPage {
    val empty = ExtractedPage("", "", JSONArray(), "", null, requested)
    if (vkWallPost(resolved) != post) return empty
    fun meta(property: String) = doc.selectFirst("meta[property=$property]")?.attr("content").orEmpty().trim()
    val root = doc.getElementById("post$post") ?: doc.selectFirst("[data-post-id=$post]")
    val identity = meta("og:url").ifBlank { doc.selectFirst("link[rel=canonical]")?.absUrl("href").orEmpty() }
    if (root == null && vkWallPost(identity) != post) return empty
    fun generic(value: String) = value.trim().lowercase() in setOf("вконтакте", "vk", "вход", "log in") ||
        value.startsWith("ВКонтакте – универсальное средство", ignoreCase = true)
    val caption = root?.selectFirst(".wall_post_text, .post_text, [data-testid=post_text]")?.wholeText()?.trim().orEmpty()
        .ifBlank { meta("og:description").takeUnless(::generic).orEmpty() }
    val blocks = JSONArray()
    if (caption.isNotBlank()) blocks.put(socialTextBlock(caption))
    val photos = root?.select(".page_post_sized_thumbs img[src], .wall_album img[src]")
        ?.map { it.absUrl("src") }?.filter(::vkPhotoUrl)?.distinct().orEmpty()
    photos.take(24).forEach { blocks.put(imageBlock(it)) }
    val cover = photos.firstOrNull() ?: meta("og:image").takeIf(::vkPhotoUrl)?.takeIf { caption.isNotBlank() }
    return empty.copy(blocks = blocks, readable = caption, cover = cover,
        author = root?.selectFirst(".post_author a, .author")?.text().orEmpty())
}

internal fun vkApiPage(data: JSONObject, url: String, post: String): ExtractedPage? {
    val response = data.opt("response")
    val expanded = response as? JSONObject
    val items = expanded?.optJSONArray("items") ?: response as? JSONArray
    val item = items?.objects()?.firstOrNull {
        "${it.optLong("owner_id")}_${it.optLong("id")}" == post
    } ?: return null
    val text = item.text("text").trim().take(32_000)
    val blocks = JSONArray()
    if (text.isNotBlank()) blocks.put(socialTextBlock(text))
    val sourceAttachments = item.optJSONArray("attachments")
    val shared = sourceAttachments?.objects().orEmpty()
    var omitted = (sourceAttachments?.length() ?: 0) != shared.size || item.has("attachments") && sourceAttachments == null
    for (attachment in shared.take(24)) {
        when (attachment.text("type")) {
            "photo" -> {
                val photo = attachment.optJSONObject("photo")
                if (photo == null) { omitted = true; continue }
                val sizes = photo.optJSONArray("sizes")?.objects().orEmpty()
                    .filterNot { it.text("type") in setOf("o", "p", "q", "r") }
                    .sortedByDescending { it.optInt("width").coerceAtLeast(0).toLong() * it.optInt("height").coerceAtLeast(0) }
                val addresses = (listOf(photo.optJSONObject("orig_photo")?.text("url").orEmpty()) +
                    sizes.map { it.text("url").ifBlank { it.text("src") } }).filter(::vkPhotoUrl).distinct()
                if (addresses.isNotEmpty()) blocks.put(imageBlock(addresses.first(), addresses.drop(1))) else omitted = true
            }
            "video" -> {
                val video = attachment.optJSONObject("video")
                if (video == null) { omitted = true; continue }
                val player = video.text("player").takeIf { address ->
                    publicMediaUri(address)?.host?.lowercase() in setOf("vk.com", "vk.ru", "vkvideo.ru", "www.vkvideo.ru")
                }
                if (player != null) blocks.put(videoBlock("EMBED", player))
                else {
                    val id = "${video.optLong("owner_id")}_${video.optLong("id")}"
                    if (vkWallId.matches(id)) blocks.put(videoBlock("EMBED", "https://vkvideo.ru/video$id")) else omitted = true
                }
            }
            else -> omitted = true
        }
    }
    val sender = item.optLong("from_id")
    val group = sender < 0
    val author = expanded?.optJSONArray(if (group) "groups" else "profiles")?.objects()
        ?.firstOrNull { it.optLong("id") == if (group) -sender else sender }
    val name = if (group) author?.text("name").orEmpty() else
        listOf(author?.text("first_name").orEmpty(), author?.text("last_name").orEmpty()).filter(String::isNotBlank).joinToString(" ")
    val profile = sender.takeIf { author != null && it != 0L && it != Long.MIN_VALUE }?.let {
        "https://vk.com/${if (group) "club${-it}" else "id$it"}"
    }.orEmpty()
    return ExtractedPage("", "", blocks, text, blocks.objects().firstOrNull { it.text("kind") == "IMAGE" }?.text("imageOriginUrl"),
        url, author = name, authorUrl = profile, publishedAt = item.optLong("date").socialDate(),
        sourceNotice = "Часть вложений доступна в VK.".takeIf { omitted || shared.size > 24 }.orEmpty(),
        socialExpectedAttachments = sourceAttachments?.length() ?: 0.takeUnless { item.has("attachments") },
        socialIssues = if (omitted || shared.size > 24) setOf(SocialSourceIssue.FileUnavailable) else emptySet(),
        socialSourceConfirmed = true)
}

private val maxVideoToken = Regex("[A-Za-z0-9_-]{1,256}")

internal fun maxApiPage(data: JSONObject, url: String, path: String, videoDetails: (String) -> JSONObject? = { null }): ExtractedPage? {
    val message = data.optJSONObject("body") ?: return null
    if (message.text("mid") != path.substringAfterLast('/')) return null
    val recipient = data.optJSONObject("recipient") ?: return null
    val chatId = path.substringBeforeLast('/').substringAfterLast('/').toLongOrNull() ?: return null
    if (recipient.opt("chat_id")?.toString()?.toLongOrNull() != chatId) return null
    val text = message.text("text").trim().take(32_000)
    val blocks = JSONArray()
    if (text.isNotBlank()) blocks.put(socialTextBlock(text))
    val sourceAttachments = message.optJSONArray("attachments")
    val attachments = sourceAttachments?.objects().orEmpty()
    var omitted = (sourceAttachments?.length() ?: 0) != attachments.size || message.has("attachments") && sourceAttachments == null
    for (attachment in attachments.take(24)) {
        val payload = attachment.optJSONObject("payload")
        if (payload == null) {
            omitted = true
            continue
        }
        val address = payload.text("url").takeIf { publicMediaUri(it) != null }
        when {
            attachment.text("type") == "image" && address != null -> blocks.put(imageBlock(address))
            attachment.text("type") == "video" -> {
                val token = payload.text("token").takeIf(maxVideoToken::matches)
                val details = token?.let(videoDetails)?.optJSONObject("urls")
                val mp4 = listOf(1080, 720, 480, 360, 240, 144).mapNotNull { size ->
                    details?.text("mp4_$size")?.takeIf { publicMediaUri(it) != null }
                } + listOfNotNull(address?.takeIf(::isDirectVideoUrl))
                if (mp4.isEmpty()) omitted = true
                else blocks.put(videoBlock("VIDEO", mp4.first()).put("alternateVideoUrls", JSONArray(mp4.drop(1))))
            }
            else -> omitted = true
        }
    }
    val sender = data.optJSONObject("sender")
    val author = sender?.text("name").orEmpty().ifBlank {
        listOf(sender?.text("first_name").orEmpty(), sender?.text("last_name").orEmpty()).filter(String::isNotBlank).joinToString(" ")
    }
    return ExtractedPage("", "", blocks, text, blocks.objects().firstOrNull { it.text("kind") == "IMAGE" }?.text("imageOriginUrl"),
        url, author = author, publishedAt = (data.optLong("timestamp") / 1_000).socialDate(),
        sourceNotice = "Часть вложений доступна в MAX.".takeIf { omitted || attachments.size > 24 }.orEmpty(),
        socialExpectedAttachments = sourceAttachments?.length() ?: 0.takeUnless { message.has("attachments") },
        socialIssues = if (omitted || attachments.size > 24) setOf(SocialSourceIssue.FileUnavailable) else emptySet(),
        socialSourceConfirmed = true)
}

private fun Long.socialDate() = takeIf { it > 0 }?.let {
    runCatching { Instant.ofEpochSecond(it).toString() }.getOrDefault("")
}.orEmpty()

internal const val VkSourceUnavailable =
    "VK не отдал содержимое записи. Откройте её в VK или подключите VK API в настройках импорта."
internal const val MaxSourceUnavailable =
    "Текст и вложения сообщения доступны в MAX. Откройте сообщение и поделитесь текстом или файлом."

internal suspend fun importSocialPublication(context: Context, store: LibraryStore, entry: LibraryEntry, revision: Long): Boolean {
    val vkPost = vkWallPost(entry.url)
    val maxPath = maxMessagePath(entry.url)
    val provider = if (vkPost != null) SocialImportProvider.VK else SocialImportProvider.MAX
    val credentials = SocialImportConnections(context, store.projectId)
    var credentialIssue: SocialSourceIssue? = null
    val key = try {
        credentials.read(provider)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        credentialIssue = SocialSourceIssue.Credentials
        null
    }
    val imageOrigin: (String) -> Boolean = if (vkPost != null) ::vkPhotoUrl else { address -> publicMediaUri(address) != null }
    return importSocialPublicationFromSources(store, entry, revision, key, credentialIssue,
        readApi = PublicHttp::socialJson, readPublic = { url, allow -> PublicHttp.fetch(url, 4L * 1024 * 1024, allow) },
        downloadVideo = { address -> downloadPublicVideo(address, store, allowUrl = imageOrigin) },
        downloadImage = { address, role -> downloadImage(address, store, role, allowUrl = imageOrigin) })
}

internal suspend fun importSocialPublicationFromSources(
    store: LibraryStore, entry: LibraryEntry, revision: Long, key: String?, credentialIssue: SocialSourceIssue? = null,
    readApi: (String, String) -> JSONObject,
    readPublic: (String, (String) -> Boolean) -> Triple<ByteArray, String, String>,
    downloadVideo: (String) -> JSONObject,
    downloadImage: (String, String) -> JSONObject,
): Boolean {
    val vkPost = vkWallPost(entry.url)
    val maxPath = maxMessagePath(entry.url)
    val provider = if (vkPost != null) SocialImportProvider.VK else SocialImportProvider.MAX
    val issues = linkedSetOf<SocialSourceIssue>()
    val videoIssues = linkedSetOf<SocialSourceIssue>()
    credentialIssue?.let(issues::add)
    val api = if (key == null) null else try {
        if (vkPost != null) {
            val response = readApi("https://api.vk.com/method/wall.getById?posts=$vkPost&extended=1&v=5.199", "Bearer $key")
            val error = response.optJSONObject("error")
            val envelope = response.opt("response")
            if (error != null) {
                issues += when (error.optInt("error_code")) {
                    5, 27, 28 -> SocialSourceIssue.Credentials
                    6, 9, 29 -> SocialSourceIssue.RateLimit
                    10 -> SocialSourceIssue.Temporary
                    7, 15, 18, 30, 200, 203 -> SocialSourceIssue.Access
                    else -> SocialSourceIssue.NotFound
                }
                null
            } else if (envelope !is JSONArray && (envelope !is JSONObject || envelope.optJSONArray("items") == null)) {
                issues += SocialSourceIssue.UnexpectedResponse
                null
            } else vkApiPage(response, entry.url, vkPost)
        } else {
            val path = requireNotNull(maxPath)
            val response = readApi("https://platform-api2.max.ru/messages/${path.substringAfterLast('/')}", key)
            if (response.optJSONObject("body") == null || response.optJSONObject("recipient") == null) {
                issues += SocialSourceIssue.UnexpectedResponse
                null
            } else {
                val videos = mutableMapOf<String, JSONObject?>()
                maxApiPage(response, entry.url, path) { token ->
                    if (token in videos) videos[token]
                    else if (videos.size >= 3) null else {
                        val details = try {
                            readApi("https://platform-api2.max.ru/videos/$token", key)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            videoIssues += socialSourceFailure(error, provider)
                            null
                        }
                        videos[token] = details
                        details
                    }
                }
            }
        }.also { if (it == null && issues.isEmpty()) issues += SocialSourceIssue.NotFound }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        issues += socialSourceFailure(error, provider)
        null
    }
    val page = api ?: try {
        val original = entry.url.takeIf { URI(it).scheme == "https" } ?: canonicalUrl(entry.url)
        val (bytes, mime, resolved) = readPublic(original) { candidate ->
            if (vkPost != null) vkWallPost(candidate) == vkPost else maxMessagePath(candidate) == maxPath
        }
        val parsed = extractPageBytes(bytes, mime, resolved, entry.url)
        parsed.takeIf { it.cover != null || it.blocks.length() > 0 }?.let {
            val count = it.blocks.objects().count { block -> block.text("kind") in setOf("IMAGE", "VIDEO", "EMBED") }
            it.copy(socialExpectedAttachments = count, socialFallbackIssues = issues.toSet())
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        issues += socialSourceFailure(error, provider)
        null
    }
    if (page == null || (page.cover == null && page.blocks.length() == 0)) {
        val previous = entry.socialImportDetails()
        val reported = page?.socialExpectedAttachments
        val expected = listOfNotNull(reported, previous?.expected).maxOrNull()
        val priorFiles = entry.content.filter { it.text("mimeType").substringBefore('/') in setOf("video", "image") }
        val verified = priorFiles.count { store.verifiedImportAsset(it) }
        val saved = if (expected == null) verified.takeIf { it > 0 } else verified.coerceAtMost(expected)
        val details = SocialImportDetails(
            issues + page?.socialIssues.orEmpty() + videoIssues + if (page != null && reported == 0) setOf(SocialSourceIssue.Empty) else emptySet(),
            expected, saved,
        )
        val reason = details.summary().ifBlank { if (vkPost != null) VkSourceUnavailable else MaxSourceUnavailable }
        val wrote = store.editImport(entry.id, revision) { record ->
            record.put("state", "PARTIAL").put("error", reason).put("recoverySocialImportDetails", details.encode())
        }
        return wrote && details.issues.any(SocialSourceIssue::retryable)
    }
    val enriched = page.copy(socialIssues = page.socialIssues +
        if (SocialSourceIssue.FileUnavailable in page.socialIssues) videoIssues else emptySet())
    val needsRetry = applyImportedPage(store, entry, byteArrayOf(), "application/json", page.resolved, revision = revision, extracted = enriched,
        downloadVideo = { address -> entry.localImportAsset(address, store) ?: downloadVideo(address) }
    ) { address, role ->
        entry.localImportAsset(address, store)?.takeIf { it.text("role") == role } ?: downloadImage(address, role)
    }
    return needsRetry
}

private fun socialSourceFailure(error: Exception, provider: SocialImportProvider): SocialSourceIssue = when (error) {
    is SourceResponseException -> when (error.status) {
        401 -> SocialSourceIssue.Credentials
        403 -> SocialSourceIssue.Access
        404, 410 -> if (provider == SocialImportProvider.MAX) SocialSourceIssue.Access else SocialSourceIssue.NotFound
        408 -> SocialSourceIssue.Network
        429 -> SocialSourceIssue.RateLimit
        in 500..599 -> SocialSourceIssue.Temporary
        else -> SocialSourceIssue.NotFound
    }
    is java.io.IOException -> SocialSourceIssue.Network
    else -> SocialSourceIssue.UnexpectedResponse
}
