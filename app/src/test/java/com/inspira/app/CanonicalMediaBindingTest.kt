package com.inspira.app

import com.inspira.app.ui.CanonicalMediaBinder
import com.inspira.app.ui.CanonicalMediaSurface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Protects the exact-media handoff before drawable bytes are promoted. */
class CanonicalMediaBindingTest {
    @Test
    fun exactCanonicalDrawableUsesMeasuredRatioAndSuppressesEmbeddedBadgeOverlay() {
        val binding = CanonicalMediaBinder.resolve(
            surface = CanonicalMediaSurface.HOME,
            materialId = "workspace",
            resourceLookup = { name -> if (name == "home_workspace") 42 else 0 },
        )

        assertEquals("home_workspace", binding.resourceName)
        assertEquals(42, binding.drawableResId)
        assertEquals(232f / 223f, binding.aspectRatio!!, 0.00001f)
        assertTrue(binding.exactResourceAvailable)
        assertFalse(binding.drawSyntheticMediaTypeBadge)
    }

    @Test
    fun absentDrawableKeepsCanonicalGeometryButAllowsPlaceholderBadge() {
        val binding = CanonicalMediaBinder.resolve(
            surface = CanonicalMediaSurface.SAVED,
            materialId = "pasta",
            resourceLookup = { 0 },
        )

        assertEquals("saved_pasta", binding.resourceName)
        assertNull(binding.drawableResId)
        assertEquals(351f / 212f, binding.aspectRatio!!, 0.00001f)
        assertFalse(binding.exactResourceAvailable)
        assertTrue(binding.drawSyntheticMediaTypeBadge)
    }

    @Test
    fun unknownMaterialFallsBackWithoutInventingCanonicalAsset() {
        val binding = CanonicalMediaBinder.resolve(
            surface = CanonicalMediaSurface.HOME,
            materialId = "unknown",
            resourceLookup = { 99 },
        )

        assertNull(binding.resourceName)
        assertNull(binding.drawableResId)
        assertNull(binding.aspectRatio)
        assertFalse(binding.exactResourceAvailable)
        assertTrue(binding.drawSyntheticMediaTypeBadge)
    }
}
