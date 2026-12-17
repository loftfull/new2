package com.inspira.app.recovery

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.Serializable
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import java.util.UUID

internal const val MaxCarouselPhotos = 50
private const val CarouselOriginKey = "recoveryCarouselOrigin"
private const val CarouselOriginalOriginKey = "recoveryCarouselOriginalOrigin"

internal data class CarouselPhotoSelection(
    val materialId: String,
    val attachmentId: String,
    val sha256: String,
) : Serializable

internal enum class CarouselPhotoSource(val label: String, val itemLabel: String) {
    Photo("Фото", "Фото"),
    Carousel("Карусели", "Карусель"),
    VideoFrame("Кадры видео", "Кадр видео"),
    Article("Статьи", "Статья"),
}

internal data class CarouselPhotoCandidate(
    val selection: CarouselPhotoSelection,
    val entry: LibraryEntry,
    val asset: JSONObject,
    val file: File,
    val source: CarouselPhotoSource,
    val sourcePosition: Int?,
)

internal data class CarouselFileVersion(
    val path: File,
    val size: Long,
    val modifiedAt: FileTime,
    val fileKey: Any?,
)

internal fun carouselFileVersion(file: File, canonicalRoot: File): CarouselFileVersion {
    val path = file.canonicalFile
    check(path.parentFile == canonicalRoot && path.name == file.name) { "Файл находится вне библиотеки" }
    val attributes = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
    check(attributes.isRegularFile && attributes.size() in 1L..VIDEO_LIMIT) { "Одно из выбранных фото больше недоступно" }
    return CarouselFileVersion(path, attributes.size(), attributes.lastModifiedTime(), attributes.fileKey())
}

internal data class CarouselPhotoOrigin(
    val materialId: String,
    val attachmentId: String,
    val sha256: String,
    val title: String,
    val url: String,
) {
    fun json(): JSONObject = JSONObject().put("materialId", materialId).put("attachmentId", attachmentId)
        .put("sha256", sha256).put("title", title).put("url", url)
}

internal val LibraryEntry.isCombinedPhotoCarousel: Boolean
    get() = json.optBoolean("recoveryCombinedPhotoCarousel")

internal fun carouselPhotoOrigin(asset: JSONObject): CarouselPhotoOrigin? =
    asset.optJSONObject(CarouselOriginKey)?.let { origin ->
        val materialId = origin.text("materialId")
        val attachmentId = origin.text("attachmentId")
        val digest = origin.text("sha256")
        val anchorSha = asset.text("recoveryOriginalSha256").takeIf { asset.text("recoveryRenderedVariantId").isNotBlank() }
            ?: asset.text("sha256")
        if (materialId.isBlank() || attachmentId.isBlank() || digest.isBlank() || !digest.equals(anchorSha, true)) null
        else CarouselPhotoOrigin(materialId, attachmentId, digest, origin.text("title"), origin.text("url"))
    }

/** Called only after renderAttachment has validated the edit chain up to this slide. */
internal fun inheritCarouselPhotoOrigin(original: JSONObject, rendered: JSONObject) {
    val origin = carouselPhotoOrigin(original)
    rendered.remove(CarouselOriginKey)
    rendered.remove(CarouselOriginalOriginKey)
    if (origin != null) {
        rendered.put(CarouselOriginKey, origin.json())
        original.optJSONObject(CarouselOriginalOriginKey)?.let {
            rendered.put(CarouselOriginalOriginKey, JSONObject(it.toString()))
        }
    }
}

/**
 * Select individual local images. A saved carousel contributes its slides in gallery order, followed
 * by extra images, frames and manual edits. A video poster is not a slide. A saved frame is.
 * The selection identifies a slide, so distinct entries can share a blob without copying it.
 */
internal fun carouselPhotoCandidates(entries: List<LibraryEntry>, store: LibraryStore): List<CarouselPhotoCandidate> = buildList {
    for (entry in entries.distinctBy(LibraryEntry::id)) {
        val format = entry.format
        val slides = galleryAssets(entry, null)
        val videoOnly = format == "Видео" || (format != "Статья" &&
            slides.any { it.text("mimeType").startsWith("video/") } &&
            slides.none { it.text("mimeType").startsWith("image/") && store.localFile(it)?.length()?.let { bytes -> bytes > 0 } == true })
        var sourcePosition = 0
        for (asset in (slides + entry.visualAttachments).distinctBy { it.text("id") }) {
            if (!asset.text("mimeType").startsWith("image/")) continue
            val role = asset.text("role")
            if (videoOnly && role in setOf("POSTER", "COVER")) continue
            val id = asset.text("id").takeIf(String::isNotBlank) ?: continue
            val file = store.localFile(asset)?.takeIf { it.length() in 1L..VIDEO_LIMIT } ?: continue
            val source = when {
                role == "FRAME" || format == "Видео" -> CarouselPhotoSource.VideoFrame
                format == "Карусель" -> CarouselPhotoSource.Carousel
                format == "Статья" -> CarouselPhotoSource.Article
                else -> CarouselPhotoSource.Photo
            }
            val position = if (source == CarouselPhotoSource.Carousel) ++sourcePosition else null
            add(CarouselPhotoCandidate(CarouselPhotoSelection(entry.id, id, asset.text("sha256")), entry, asset, file, source, position))
        }
    }
}

internal fun combinedCarouselRecord(
    title: String,
    topic: String?,
    sectionName: String?,
    attachments: List<JSONObject>,
): LibraryEntry {
    val id = UUID.randomUUID().toString()
    val savedTitle = title.trim().take(140).trimEnd { it.isHighSurrogate() }.ifBlank { "Карусель · ${attachments.size} фото" }
    val savedTopic = topic?.trim()?.take(100)?.ifBlank { "Без темы" }
    val record = JSONObject().put("id", id).put("title", savedTitle).put("sourceUrl", "").put("note", "")
        .put("originalText", "").put("topic", savedTopic ?: "Без темы").put("recoveryTopicEdited", savedTopic != null)
        .put("attachments", JSONArray(attachments)).put("tags", JSONArray()).put("state", "READY")
        .put("savedAt", System.currentTimeMillis()).put("recoveryCombinedPhotoCarousel", true)
    applyTopicSection(record, savedTopic, sectionName)
    return LibraryEntry(record)
}

internal fun combinedCarouselAttachment(candidate: CarouselPhotoCandidate, stored: JSONObject): JSONObject {
    val (selection, source, selectedAsset, file) = candidate
    val attachmentId = stored.text("id")
    val sha = file.name
    val partOrigin = source.json.optJSONObject("recoveryPartOrigin")
    val selectedOrigin = carouselPhotoOrigin(selectedAsset)
    val inputPartOrigin = partOrigin?.takeIf {
        it.text("attachmentId").isNotBlank() && it.text("materialId").isNotBlank() && it.text("sha256").equals(sha, true)
    }
    val upstream = selectedAsset.optJSONObject(CarouselOriginalOriginKey)?.takeIf { selectedOrigin != null }
        ?: selectedOrigin?.json()
        ?: inputPartOrigin?.let { CarouselPhotoOrigin(it.text("materialId"), it.text("attachmentId"), sha,
            source.readerTitle, it.text("url")).json() }
    val sourceUrl = source.url.ifBlank { upstream?.text("url").orEmpty() }.ifBlank { selectedOrigin?.url.orEmpty() }
        .ifBlank { partOrigin?.text("url").orEmpty() }
    val origin = CarouselPhotoOrigin(selection.materialId, attachmentId, sha, source.readerTitle.take(240), sourceUrl)
    val mime = stored.text("mimeType")
    val subtype = mime.removePrefix("image/").substringBefore('+').takeIf { it.matches(Regex("[a-zA-Z0-9]{1,12}")) }.orEmpty()
    val suffix = if (subtype == "jpeg") "jpg" else subtype
    val archiveName = sha + suffix.takeIf(String::isNotBlank)?.let { ".$it" }.orEmpty()
    return JSONObject().put("id", UUID.randomUUID().toString()).put("role", "CONTENT")
        .put("sha256", sha).put("fileName", archiveName).put("mimeType", mime).put("byteSize", file.length())
        .put("displayName", stored.text("displayName").take(240).ifBlank { "Фото" }).put(CarouselOriginKey, origin.json()).apply {
            stored.optInt("width").takeIf { it > 0 }?.let { put("width", it) }
            stored.optInt("height").takeIf { it > 0 }?.let { put("height", it) }
            upstream?.let { put(CarouselOriginalOriginKey, JSONObject(it.toString())) }
        }
}

/** Reconnect only when both versions contain verified-identifiable source media. Otherwise keep historical provenance. */
internal fun remapCarouselPhotoOrigins(
    carousel: LibraryEntry,
    archivedById: Map<String, LibraryEntry>,
    materialMap: Map<String, String>,
    stored: (String) -> LibraryEntry?,
): Boolean {
    if (!carousel.isCombinedPhotoCarousel) return false
    var changed = false
    val targets = mutableMapOf<String, LibraryEntry?>()
    for (asset in carousel.attachments) {
        val origin = carouselPhotoOrigin(asset) ?: continue
        val archived = archivedById[origin.materialId] ?: continue
        val targetId = materialMap[origin.materialId] ?: continue
        if (targetId == origin.materialId || archived.url.isBlank()) continue
        val target = targets.getOrPut(targetId) { stored(targetId) } ?: continue
        if (target.url.isBlank() || !runCatching { canonicalUrl(target.url) == canonicalUrl(archived.url) &&
                canonicalUrl(origin.url) == canonicalUrl(archived.url) }.getOrDefault(false)) continue
        if (archived.attachments.count { it.text("id") == origin.attachmentId && it.text("sha256").equals(origin.sha256, true) } != 1) continue
        val sameDigest = target.attachments.filter { it.text("sha256").equals(origin.sha256, true) }
        val exact = sameDigest.filter { it.text("id") == origin.attachmentId }
        val matched = if (exact.isEmpty()) sameDigest.singleOrNull() else exact.singleOrNull()
        val attachmentId = matched?.text("id")?.takeIf(String::isNotBlank) ?: continue
        if (!asset.has(CarouselOriginalOriginKey)) asset.put(CarouselOriginalOriginKey, origin.json())
        asset.put(CarouselOriginKey, origin.copy(materialId = targetId, attachmentId = attachmentId).json())
        changed = true
    }
    return changed
}
