package com.inspira.app.ui

/**
 * Search owns three lossless canonical media crops whose geometry differs from
 * the Home/Saved derivatives for the same logical materials.
 *
 * Keep this contract separate from [CanonicalMediaSurface] so adding Search
 * does not widen the exhaustive Home/Saved layout branches.
 */
internal object SearchCanonicalMediaContract {
    private val search = mapOf(
        "good-design" to CanonicalMediaSlice("search_good_design", 203, 173, true),
        "morning-coffee" to CanonicalMediaSlice("search_morning_coffee", 203, 172, true),
        "workspace" to CanonicalMediaSlice("search_workspace", 203, 226, true),
    )

    fun slice(materialId: String): CanonicalMediaSlice? = search[materialId]
}

/**
 * Resolve Search-specific bytes and geometry when an immutable Search crop
 * exists. Returning null preserves the existing Saved/Home fallback for other
 * real local-library materials that do not have a canonical Search derivative.
 */
internal fun resolveSearchCanonicalMediaBinding(
    materialId: String,
    resourceLookup: (String) -> Int,
): CanonicalMediaBinding? {
    val slice = SearchCanonicalMediaContract.slice(materialId) ?: return null
    val drawableResId = resourceLookup(slice.resourceName).takeIf { it != 0 }
    val exactResourceAvailable = drawableResId != null

    return CanonicalMediaBinding(
        resourceName = slice.resourceName,
        drawableResId = drawableResId,
        aspectRatio = slice.aspectRatio,
        exactResourceAvailable = exactResourceAvailable,
        drawSyntheticMediaTypeBadge = !exactResourceAvailable || !slice.mediaTypeBadgePixelsIncluded,
    )
}
