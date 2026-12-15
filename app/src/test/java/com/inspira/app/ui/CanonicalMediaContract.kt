package com.inspira.app.ui

/** Identifies which canonical Phase-1 surface owns a deterministic media crop. */
enum class CanonicalMediaSurface { HOME, SAVED }

/**
 * Runtime-facing geometry contract for a lossless media derivative extracted
 * from the immutable accepted reference. width/height are source pixels in the
 * locked 768x1480 app-owned crop; Compose should preserve this ratio exactly.
 */
data class CanonicalMediaSlice(
    val resourceName: String,
    val widthPx: Int,
    val heightPx: Int,
    val mediaTypeBadgePixelsIncluded: Boolean,
) {
    val aspectRatio: Float get() = widthPx.toFloat() / heightPx
}

/**
 * Single source for Home/Saved card-media identity and geometry.
 *
 * All twelve current derivatives include the accepted media-type badge pixels.
 * Until a future canonical contract explicitly says otherwise, callers must
 * keep their synthetic badge overlay disabled for these slices.
 */
object CanonicalMediaContract {
    private val home = mapOf(
        "workspace" to CanonicalMediaSlice("home_workspace", 232, 223, true),
        "good-design" to CanonicalMediaSlice("home_good_design", 232, 223, true),
        "morning" to CanonicalMediaSlice("home_morning", 232, 223, true),
        "mountains" to CanonicalMediaSlice("home_mountains", 232, 220, true),
        "small-steps" to CanonicalMediaSlice("home_small_steps", 232, 220, true),
        "sketches" to CanonicalMediaSlice("home_sketches", 232, 220, true),
    )

    private val saved = mapOf(
        "workspace" to CanonicalMediaSlice("saved_workspace", 350, 211, true),
        "good-design" to CanonicalMediaSlice("saved_good_design", 351, 211, true),
        "morning-coffee" to CanonicalMediaSlice("saved_morning_coffee", 350, 206, true),
        "mountains" to CanonicalMediaSlice("saved_mountains", 351, 206, true),
        "sketches" to CanonicalMediaSlice("saved_sketches", 350, 160, true),
        "pasta" to CanonicalMediaSlice("saved_pasta", 351, 212, true),
    )

    fun slice(surface: CanonicalMediaSurface, materialId: String): CanonicalMediaSlice? =
        when (surface) {
            CanonicalMediaSurface.HOME -> home[materialId]
            CanonicalMediaSurface.SAVED -> saved[materialId]
        }

    fun shouldDrawMediaTypeBadge(surface: CanonicalMediaSurface, materialId: String): Boolean =
        slice(surface, materialId)?.mediaTypeBadgePixelsIncluded?.not() ?: true
}
