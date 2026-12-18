package com.inspira.app.recovery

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

internal enum class CatalogMediaPresentation(val ratio: Float) {
    Portrait(2f / 3f),
    Mosaic(3f / 4f),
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

internal fun LibraryEntry.isPortraitCatalogVideo(): Boolean {
    if (isReel() || youtubeVideoId(url) != null && url.contains("/shorts/")) return true
    return format == "Видео" && content.firstOrNull { it.text("mimeType").startsWith("video/") }
        ?.let(::assetAspectRatio)?.let { it < 1f } == true
}

internal fun LibraryEntry.hasCatalogVisualPreview(store: LibraryStore): Boolean =
    localCover(store)?.let(store::localFile)?.let { it.length() > 0 } == true ||
        format == "Видео" && content.any {
            it.text("mimeType").startsWith("video/") && store.usableVideoFile(it) != null
        }
