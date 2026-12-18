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
