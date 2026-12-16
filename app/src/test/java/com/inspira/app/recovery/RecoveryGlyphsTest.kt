package com.inspira.app.recovery

import android.graphics.drawable.VectorDrawable
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RecoveryGlyphsTest {
    @Test fun navigationLayoutsAndFormatsHaveDistinctActiveVectors() {
        val formats = materialFormats.map(filterChoiceIcons::getValue)
        val app = ApplicationProvider.getApplicationContext<android.content.Context>()
        for (group in listOf(listOf("home", "folder", "search", "star"),
            listOf("feed", "list", "grid2", "grid3", "filter"), formats)) {
            for (active in listOf(false, true)) {
                val icons = group.map { glyphResource(it, active) }
                assertEquals(group.size, icons.distinct().size)
                for (id in icons) assertTrue(app.getDrawable(id) is VectorDrawable)
            }
            group.forEach { assertNotEquals(it, glyphResource(it), glyphResource(it, active = true)) }
        }
    }

    @Test fun playerActionsAndVideoMetadataDoNotFallBackToTheOverflowMenu() {
        val controls = listOf("play", "pause", "volume", "mute", "seek-back", "seek-forward",
            "fullscreen", "fullscreen-exit", "speed", "loop", "frame", "wallpaper", "reset", "video", "more")
        assertEquals(controls.size, controls.map { glyphResource(it) }.distinct().size)
    }
}
