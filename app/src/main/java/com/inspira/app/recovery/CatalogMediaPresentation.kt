package com.inspira.app.recovery

import org.json.JSONObject
import java.io.File
import kotlin.math.roundToInt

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

internal const val CatalogSpan = 96
internal const val CatalogWideRatio = 16f / 9f
internal const val CatalogShortCoverRatio = CatalogWideRatio

internal data class CatalogPackingInput(
    val id: String,
    val ratio: Float?,
    val substitute: Boolean = false,
)

internal data class CatalogPlacement(
    val id: String,
    val span: Int = CatalogSpan,
    val insetStart: Boolean = false,
    val insetEnd: Boolean = false,
    val centered: Boolean = false,
)

internal fun packCatalogCovers(items: List<CatalogPackingInput>, portraitColumns: Int): List<CatalogPlacement> {
    if (portraitColumns <= 1) return items.map { CatalogPlacement(it.id) }
    val placed = BooleanArray(items.size)
    val placements = ArrayList<CatalogPlacement>(items.size)
    val deferred = ArrayList<CatalogPlacement>()
    val substitutes = ArrayList<CatalogPackingInput>()
    fun appendRow(row: List<CatalogPackingInput>) {
        val total = row.sumOf { (it.ratio ?: 1f).toDouble() }
        var previous = 0
        var accumulated = 0.0
        row.forEachIndexed { index, item ->
            accumulated += item.ratio ?: 1f
            val end = if (index == row.lastIndex) CatalogSpan
                else (CatalogSpan * accumulated / total).roundToInt()
            placements += CatalogPlacement(item.id, end - previous, insetStart = index > 0, insetEnd = index < row.lastIndex)
            previous = end
        }
    }
    fun portraitRatio(item: CatalogPackingInput): Float? = item.ratio?.takeIf { it in .48f..0.999f }
    for ((index, current) in items.withIndex()) {
        if (placed[index]) continue
        val ratio = current.ratio
        when {
            current.substitute -> substitutes += current
            ratio != null && (ratio < .48f || ratio > 3f) -> deferred += CatalogPlacement(current.id)
            portraitRatio(current) != null && ratio != null -> {
                val row = mutableListOf(current)
                // Nearby compatible covers may move ahead of an empty slot. The search stays local.
                val end = minOf(index + 7, items.size)
                val matches = mutableListOf<Int>()
                var minimum: Float = ratio
                var maximum: Float = ratio
                for (candidate in index + 1 until end) {
                    if (matches.size + 1 == portraitColumns) break
                    val item = items[candidate]
                    val other = portraitRatio(item) ?: continue
                    if (placed[candidate] || item.substitute || maxOf(maximum, other) / minOf(minimum, other) > 1.4f) continue
                    matches += candidate
                    minimum = minOf(minimum, other)
                    maximum = maxOf(maximum, other)
                }
                if (matches.isEmpty()) deferred += CatalogPlacement(current.id, centered = true)
                else {
                    row.addAll(matches.map(items::get))
                    matches.forEach { placed[it] = true }
                    appendRow(row)
                }
            }
            else -> placements += CatalogPlacement(current.id)
        }
    }
    for (row in substitutes.chunked(2)) {
        if (row.size == 2) appendRow(row.map { it.copy(ratio = null) })
        else placements += CatalogPlacement(row.single().id, centered = true)
    }
    return placements + deferred
}

internal data class CatalogCoverKey(val image: String?, val video: String?, val preferVideo: Boolean)

internal data class CatalogCoverMedia(
    val image: JSONObject?,
    val imageFile: File?,
    val video: JSONObject?,
    val videoFile: File?,
    val preferVideo: Boolean,
    val portraitVideoHint: Boolean,
    val substitute: Boolean,
) {
    val hasPreview get() = imageFile != null || videoFile != null
    val knownRatio get() = if (preferVideo || imageFile == null) {
        assetAspectRatio(video) ?: assetAspectRatio(image)
    } else assetAspectRatio(image)
    val ratioKey get() = CatalogCoverKey(imageFile?.name, videoFile?.name, preferVideo)

    val planningRatio get() = if (!hasPreview) null else knownRatio ?: if (portraitVideoHint) 2f / 3f else null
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
    val unavailableCover = imageFile == null && videoFile == null && url.isNotBlank() &&
        format !in setOf("Документ", "Скан")
    return CatalogCoverMedia(cover, imageFile, video, videoFile, (isVideo || coverVideo != null) && videoFile != null,
        verticalVideo, unavailableCover)
}
