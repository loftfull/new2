package com.inspira.app.recovery

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaBackdropTest {
    @Test fun tintTracksMainMediaHueAndKeepsDarkChromeReadable() {
        val warm = requireNotNull(mediaBackdropFromPixels(IntArray(240) { if (it < 180) 0xFFA94319.toInt() else -1 }))
        val cool = requireNotNull(mediaBackdropFromPixels(IntArray(240) { if (it < 180) 0xFF1943A9.toInt() else -1 }))
        assertTrue(warm.bottom.red > warm.bottom.blue)
        assertTrue(cool.bottom.blue > cool.bottom.red)
        assertNotEquals(warm.bottom, cool.bottom)
        for (backdrop in listOf(warm, cool)) {
            assertEquals(HubPalette.Ink, backdrop.ink)
            assertTrue(backdrop.top.luminance() > backdrop.bottom.luminance())
            assertTrue((backdrop.bottom.luminance() + .05f) / (backdrop.ink.luminance() + .05f) >= 4.5f)
        }
    }

    @Test fun limitedChromaAndTransparentPixelsKeepNeutralBackdrop() {
        assertNull(mediaBackdropFromPixels(IntArray(24) { 0x110000FF }))
        val neutral = requireNotNull(mediaBackdropFromPixels(IntArray(240) {
            when (it) {
                0 -> 0xFF44CC00.toInt()
                in 1..50 -> 0x800066FF.toInt()
                else -> 0xFF444444.toInt()
            }
        }))
        assertEquals(neutral.bottom.red, neutral.bottom.green, .001f)
        assertEquals(neutral.bottom.red, neutral.bottom.blue, .001f)
    }

    @Test fun manualGraphiteKeepsWhiteChrome() {
        val graphite = ViewerBackground.Gray
        assertEquals(Color.White, MediaBackdrop(graphite.top, graphite.bottom).ink)
        assertTrue(graphite.bottom.usesLightMediaInk)
        assertFalse(ViewerBackground.Light.bottom.usesLightMediaInk)
        val cinema = ViewerBackground.Cinema
        assertEquals(Color.White, MediaBackdrop(cinema.top, cinema.bottom).ink)
        assertEquals(cinema.top, cinema.bottom)
        assertTrue(cinema.bottom.luminance() < graphite.bottom.luminance())
    }
}
