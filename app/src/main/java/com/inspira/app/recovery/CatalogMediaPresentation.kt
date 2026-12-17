package com.inspira.app.recovery

internal const val AutomaticCatalogColumns = 0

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
