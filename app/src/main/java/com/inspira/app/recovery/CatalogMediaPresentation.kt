package com.inspira.app.recovery

import org.json.JSONObject
import java.io.File

/** References remain ordinary stored materials, even when their entry point is in Notes. */
internal fun LibraryEntry.isNotesLink(): Boolean {
    if (url.isBlank() || collectionOnly || savedInNotes || needsImport) return false
    val knownSource = maxMessagePath(url) != null || sourceBrand(catalogSourceKey(), url) == SourceBrand.VK
    if (!knownSource || sharedCaption.isNotBlank()) return false
    if (attachments.any { it.text("role") != "ICON" && !isMaxServiceCover(it) }) return false
    if (web?.optJSONArray("readerBlocks")?.objects().orEmpty().any { block ->
            block.readerBlockText().isNotBlank() || block.text("kind") in setOf("IMAGE", "VIDEO", "AUDIO", "EMBED")
        }) return false
    val original = json.text("originalText").trim()
    if (original.isNotBlank() && original != url.trim()) return false
    return sourceReaderBody.isBlank() && web?.text("readableText").isNullOrBlank() &&
        json.optJSONObject("publication")?.text("caption").isNullOrBlank()
}

internal const val AutomaticCatalogColumns = 0

internal enum class CatalogLayout(val label: String, val icon: String, val columns: Int) {
    Automatic("Авторежим", "stack", AutomaticCatalogColumns),
    Feed("Лента", "feed", 1),
    TwoColumns("2 в ряд", "grid2", 2),
    ThreeColumns("3 в ряд", "grid3", 3),
    Rows("В строку", "list", 1),
    Project("Проект", "folder", -1);

    companion object {
        fun selected(columns: Int, feed: Boolean): CatalogLayout =
            if (feed) Feed else entries.firstOrNull { it != Feed && it.columns == columns } ?: Automatic
    }
}

internal const val CatalogSpan = 6
internal const val CatalogWideRatio = 16f / 9f
internal const val CatalogReelRatio = 9f / 16f
internal const val CatalogAutomaticPhotoRatio = 2f * CatalogReelRatio

internal data class CatalogPlacement(
    val entry: LibraryEntry,
    val span: Int,
    val coverRatio: Float,
    val matchReelHeight: Boolean = false,
)

internal fun catalogPlacements(
    entries: List<LibraryEntry>,
    layout: CatalogLayout,
    largeText: Boolean,
): List<CatalogPlacement> {
    if (layout == CatalogLayout.Automatic) {
        val formats = entries.map(LibraryEntry::filterFormat)
        fun fullWidth(index: Int): CatalogPlacement {
            val format = formats[index]
            val matchReelHeight = format == "Фото" || format == "Карусель" || format == "Reels"
            return CatalogPlacement(entries[index], CatalogSpan,
                if (matchReelHeight) CatalogAutomaticPhotoRatio else 3f / 2f, matchReelHeight = matchReelHeight)
        }
        if (largeText) return entries.indices.map(::fullWidth)
        val reels = formats.indices.filter { formats[it] == "Reels" }
        val pending = if (reels.size % 2 == 1) reels.maxBy { entries[it].savedAt } else null
        val secondInPair = reels.filterNot { it == pending }.chunked(2)
            .associate { (first, second) -> first to second }
        val pairedSeconds = secondInPair.values.toHashSet()
        return buildList(entries.size) {
            entries.indices.forEach { index ->
                if (index != pending && index !in pairedSeconds) {
                    val second = secondInPair[index]
                    if (second == null) add(fullWidth(index))
                    else {
                        add(CatalogPlacement(entries[index], CatalogSpan / 2, CatalogReelRatio))
                        add(CatalogPlacement(entries[second], CatalogSpan / 2, CatalogReelRatio))
                    }
                }
            }
            if (pending != null) add(fullWidth(pending))
        }
    }

    val ratio = when (layout) {
        CatalogLayout.Rows -> 1f
        CatalogLayout.TwoColumns -> if (largeText) CatalogWideRatio else 2f / 3f
        CatalogLayout.ThreeColumns -> if (largeText) CatalogWideRatio else 3f / 4f
        else -> CatalogWideRatio
    }
    val columns = if (largeText || layout.columns !in 2..3) 1 else layout.columns
    return entries.map { CatalogPlacement(it, CatalogSpan / columns, ratio) }
}

internal fun LibraryEntry.isOfficialYouTubePlayback(): Boolean =
    youtubeVideoId(url) != null && error == "YouTube воспроизводит ролик в источнике."

internal fun LibraryEntry.catalogProjectReason(): String? {
    if (collectionOnly) return null
    if (savedInNotes) {
        val hasTitle = json.text("title").isNotBlank()
        return "Пустая заметка".takeIf { !hasTitle && sourceReaderBody.isBlank() && note.isBlank() &&
            attachments.isEmpty() && noteMaterialIds.isEmpty() }
    }
    if (isNotesLink()) return "Только ссылка"
    if (needsImport) return if (state == "QUEUED") "Ожидает загрузки" else "Получаем содержимое"
    if (isOfficialYouTubePlayback()) return null
    if (state == "CANCELLED") return "Загрузка отменена".takeIf { attachments.isEmpty() && sourceReaderBody.isBlank() }
    if (state !in setOf("FAILED", "ERROR", "PARTIAL")) return null
    val hasContent = sourceReaderBody.isNotBlank() || readerBlocks.any { it.readerBlockText().isNotBlank() } ||
        attachments.any { it.text("role") != "ICON" && !isMaxServiceCover(it) }
    return "Содержимое недоступно".takeUnless { hasContent }
}

internal data class CatalogCoverCheck(val entry: LibraryEntry, val reason: String?)
internal data class ProjectOriginals(val expected: Int, val available: Int, val missingVideo: Boolean = false) {
    val reason get() = when {
        missingVideo -> "Видео не загружено"
        available < expected -> "Загружено оригиналов: $available из $expected"
        else -> null
    }
}

/** A local poster or a caption alone cannot complete the import of a known media publication. */
internal fun LibraryEntry.projectOriginals(store: LibraryStore): ProjectOriginals? {
    if (collectionOnly || savedInNotes || needsImport || hiddenMedia.isNotEmpty() || url.isBlank()) return null
    val failed = state in setOf("FAILED", "ERROR", "PARTIAL", "CANCELLED")
    if (!failed && state != "READY") return null
    if (isOfficialYouTubePlayback()) return null
    val metadata = web
    val instagram = instagramPostIdentity(url) != null
    val pinterestExpected = metadata?.optInt("pinterestExpectedAssets") ?: 0
    val expected = maxOf(
        metadata?.optInt("instagramExpectedAssets")?.takeIf { instagram } ?: 0,
        pinterestExpected,
        metadata?.optInt("xExpectedAssets") ?: 0,
    )
    val expectsVideo = expectsInstagramVideo() || isDirectVideoUrl(url)
    if (!expectsVideo && expected <= 0) return null
    val originals = visualAttachments.filter { it.text("role") in setOf("CONTENT", "ORIGINAL", "") && !isMaxServiceCover(it) }
    val hasVideoEvidence = failed || expected > 0 || originals.any { it.text("mimeType").startsWith("video/") }
    if (expectsVideo && hasVideoEvidence) {
        val hasVideo = originals.any { store.usableVideoFile(it) != null }
        if (!hasVideo || expected <= 1) return ProjectOriginals(1, if (hasVideo) 1 else 0, missingVideo = !hasVideo)
    }
    if (expected <= 0) return null

    val blocks = metadata?.optJSONArray("readerBlocks")?.objects().orEmpty()
        .filter { it.text("kind") == "IMAGE" || pinterestExpected <= 0 && it.text("kind") == "VIDEO" }
    val orderedIds = if (instagram) {
        metadata?.optJSONArray("instagramOriginalIds")?.strings().orEmpty().ifEmpty {
            blocks.map { it.text("attachmentId") }
        }
    } else blocks.map { it.text("attachmentId") }
    val linkedIds = orderedIds.filter(String::isNotBlank)
    // In a publication with known slots, only linked originals can fill those slots.
    // A single-photo import with no order can be recovered using the attached photo.
    val candidates = if (linkedIds.isNotEmpty()) {
        val byId = originals.associateBy { it.text("id") }
        linkedIds.mapNotNull(byId::get)
    } else if (expected == 1) {
        val kind = blocks.singleOrNull()?.text("kind")
        originals.filter { asset -> kind == null || asset.text("mimeType").startsWith(if (kind == "VIDEO") "video/" else "image/") }
    } else emptyList()
    val count = candidates.count { asset ->
        if (asset.text("mimeType").startsWith("video/")) {
            pinterestExpected <= 0 && metadata?.text("instagramKind") != "PHOTO" && store.usableVideoFile(asset) != null
        }
        else if (asset.text("mimeType").startsWith("image/")) store.localFile(asset)?.let { file ->
            if (file.length() == 0L || (asset.has("byteSize") && asset.optLong("byteSize", -1L) != file.length())) false
            else android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }.also {
                android.graphics.BitmapFactory.decodeFile(file.path, it)
            }.let { it.outWidth > 0 && it.outHeight > 0 }
        } == true else false
    }
    return ProjectOriginals(expected, count)
}

internal fun LibraryEntry.catalogCoverIssue(store: LibraryStore): String? {
    if (collectionOnly || savedInNotes || needsImport || hiddenMedia.isNotEmpty() || isOfficialYouTubePlayback()) return null
    projectOriginals(store)?.reason?.let { return it }
    val kind = format
    val isMedia = kind in setOf("Фото", "Видео", "Карусель", "Скан")
    if (!isMedia && (sourceReaderBody.isNotBlank() || readerBlocks.any { it.readerBlockText().isNotBlank() })) return null
    if (!isMedia && localCover(store) == null) return null
    val cover = catalogCoverMedia(store, useCarouselSlide = true)
    val locallyAvailable = cover.videoFile != null || cover.imageFile?.let { file ->
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(file.path, bounds)
        bounds.outWidth > 0 && bounds.outHeight > 0
    } == true
    if (locallyAvailable) return null
    return "Нет доступной обложки"
}

internal data class CatalogCoverMedia(
    val image: JSONObject?,
    val imageFile: File?,
    val video: JSONObject?,
    val videoFile: File?,
    val preferVideo: Boolean,
    val portraitVideoHint: Boolean,
) {
    val hasPreview get() = imageFile != null || videoFile != null
    val knownRatio get() = if (preferVideo || imageFile == null) {
        assetAspectRatio(video) ?: assetAspectRatio(image)
    } else assetAspectRatio(image)
}

internal fun LibraryEntry.catalogCoverMedia(store: LibraryStore, useCarouselSlide: Boolean = false): CatalogCoverMedia {
    val format = format
    val selectedCover = localCover(store)
    val carouselCover = if (format == "Карусель" && useCarouselSlide) {
        val assets = galleryAssets(this, null).filter { asset ->
            if (asset.text("mimeType").startsWith("video/")) store.usableVideoFile(asset) != null
            else store.localFile(asset)?.length()?.let { it > 0 } == true
        }
        assets.firstOrNull { it.text("id") == selectedCover?.text("id") } ?: assets.firstOrNull()
    } else null
    val selectedImage = carouselCover?.takeUnless { it.text("mimeType").startsWith("video/") } ?: selectedCover
    val cover = selectedImage?.takeUnless { it.text("role") == "ICON" }
    val imageFile = cover?.let(store::localFile)?.takeIf { it.length() > 0 }
    val isVideo = format == "Видео"
    val coverVideo = carouselCover?.takeIf { store.usableVideoFile(it) != null }
    val video = when {
        coverVideo != null -> coverVideo
        isReel() -> localInstagramVideo(store)
        isVideo || imageFile == null -> galleryAssets(this, null).firstOrNull { store.usableVideoFile(it) != null }
        else -> null
    }
    val videoFile = video?.let { store.usableVideoFile(it) }
    val verticalVideo = instagramPostIdentity(url)?.first == "reel" ||
        youtubeVideoId(url) != null && url.contains("/shorts/")
    return CatalogCoverMedia(cover, imageFile, video, videoFile, (isVideo || coverVideo != null) && videoFile != null,
        verticalVideo)
}
