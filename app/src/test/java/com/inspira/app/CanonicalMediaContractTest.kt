package com.inspira.app

import com.inspira.app.ui.CanonicalMediaContract
import com.inspira.app.ui.CanonicalMediaSurface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Test

/**
 * Locks the measured Home/Saved media geometry before drawable wiring.
 * The canonical PNG derivatives already contain the media-type badge pixels,
 * so production Compose must not paint a second badge over them.
 */
class CanonicalMediaContractTest {
    @Test
    fun exactPhase1MediaGeometryAndBadgeOwnershipAreStable() {
        val expected = listOf(
            Expected(CanonicalMediaSurface.HOME, "workspace", "home_workspace", 232, 223),
            Expected(CanonicalMediaSurface.HOME, "good-design", "home_good_design", 232, 223),
            Expected(CanonicalMediaSurface.HOME, "morning", "home_morning", 232, 223),
            Expected(CanonicalMediaSurface.HOME, "mountains", "home_mountains", 232, 220),
            Expected(CanonicalMediaSurface.HOME, "small-steps", "home_small_steps", 232, 220),
            Expected(CanonicalMediaSurface.HOME, "sketches", "home_sketches", 232, 220),
            Expected(CanonicalMediaSurface.SAVED, "workspace", "saved_workspace", 350, 211),
            Expected(CanonicalMediaSurface.SAVED, "good-design", "saved_good_design", 351, 211),
            Expected(CanonicalMediaSurface.SAVED, "morning-coffee", "saved_morning_coffee", 350, 206),
            Expected(CanonicalMediaSurface.SAVED, "mountains", "saved_mountains", 351, 206),
            Expected(CanonicalMediaSurface.SAVED, "sketches", "saved_sketches", 350, 160),
            Expected(CanonicalMediaSurface.SAVED, "pasta", "saved_pasta", 351, 212),
        )

        expected.forEach { item ->
            val slice = CanonicalMediaContract.slice(item.surface, item.materialId)
            assertNotNull("missing ${item.surface}/${item.materialId}", slice)
            slice!!
            assertEquals(item.resourceName, slice.resourceName)
            assertEquals(item.widthPx, slice.widthPx)
            assertEquals(item.heightPx, slice.heightPx)
            assertEquals(item.widthPx.toFloat() / item.heightPx, slice.aspectRatio, 0.0001f)
            assertFalse(
                "canonical derivative owns the badge; Compose overlay must stay disabled for ${item.resourceName}",
                CanonicalMediaContract.shouldDrawMediaTypeBadge(item.surface, item.materialId),
            )
        }
    }

    private data class Expected(
        val surface: CanonicalMediaSurface,
        val materialId: String,
        val resourceName: String,
        val widthPx: Int,
        val heightPx: Int,
    )
}
