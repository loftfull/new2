package com.inspira.app.ui

import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier

/**
 * Runtime result for one Home/Saved media slot.
 *
 * The canonical geometry is retained even before the exact drawable has been
 * promoted so placeholder rendering cannot silently drift to a generic ratio.
 * A synthetic media-type badge is permitted only when the exact derivative is
 * absent or when a future canonical slice explicitly excludes badge pixels.
 */
data class CanonicalMediaBinding(
    val resourceName: String?,
    val drawableResId: Int?,
    val aspectRatio: Float?,
    val exactResourceAvailable: Boolean,
    val drawSyntheticMediaTypeBadge: Boolean,
)

/** Pure binding seam between the immutable media contract and Android resources. */
object CanonicalMediaBinder {
    fun resolve(
        surface: CanonicalMediaSurface,
        materialId: String,
        resourceLookup: (String) -> Int,
    ): CanonicalMediaBinding {
        val slice = CanonicalMediaContract.slice(surface, materialId)
            ?: return CanonicalMediaBinding(
                resourceName = null,
                drawableResId = null,
                aspectRatio = null,
                exactResourceAvailable = false,
                drawSyntheticMediaTypeBadge = true,
            )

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
}

/**
 * Applies the immutable crop's measured ratio to the occupied media box.
 * Unknown/non-canonical material IDs retain the historical fallback height,
 * but every protected Home/Saved fixture with a contract slice is ratio-driven.
 */
fun Modifier.canonicalMediaGeometry(binding: CanonicalMediaBinding): Modifier {
    val ratio = binding.aspectRatio
    return if (ratio != null) {
        aspectRatio(ratio)
    } else {
        height(InspiraSize.SavedMediaHeight)
    }
}
