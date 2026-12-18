package com.inspira.app.recovery

import org.json.JSONObject
import java.io.File

internal const val AutomaticCatalogColumns = 0

internal enum class CatalogLayout(val label: String, val icon: String, val columns: Int) {
    Feed("Лента", "feed", 1),
    Rows("В строку", "list", 1),
    TwoColumns("2 столбца", "grid2", 2),
    ThreeColumns("3 столбца", "grid3", 3),
    Automatic("Автоматически", "stack", AutomaticCatalogColumns);

    companion object {
        fun selected(columns: Int, feed: Boolean): CatalogLayout =
            if (feed) Feed else entries.firstOrNull { it != Feed && it.columns == columns } ?: Automatic
    }
}

/** Six grid units allow three equal tiles or a trailing pair of equal tiles without reordering. */
internal fun automaticCatalogSpans(ids: List<String>, portraitIds: Set<String>, columns: Int): Map<String, Int> {
    if (columns <= 1) return emptyMap()
    val spans = HashMap<String, Int>()
    var start = 0
    while (start < ids.size) {
        if (ids[start] !in portraitIds) {
            spans[ids[start++]] = 6
            continue
        }
        var end = start + 1
        while (end < ids.size && ids[end] in portraitIds) end++
        val remainder = (end - start) % columns
        for (index in start until end) {
            spans[ids[index]] = if (remainder != 0 && index >= end - remainder) 6 / remainder else 6 / columns
        }
        start = end
    }
    return spans
}

internal data class CatalogCoverKey(val image: String?, val video: String?, val preferVideo: Boolean)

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
    val ratioKey get() = CatalogCoverKey(imageFile?.name, videoFile?.name, preferVideo)

    val isPortrait get() = hasPreview && (knownRatio?.let { it < 1f } ?: portraitVideoHint)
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
    val cover = carouselCover?.takeUnless { it.text("mimeType").startsWith("video/") } ?: selectedCover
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
    return CatalogCoverMedia(cover, imageFile, video, videoFile, (isVideo || coverVideo != null) && videoFile != null, verticalVideo)
}
