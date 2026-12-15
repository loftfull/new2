package com.inspira.app

import com.inspira.app.domain.MaterialKind
import com.inspira.app.ui.MediaBadgeGlyphKind
import com.inspira.app.ui.SavedFilterGlyphKind
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Prevents protected Saved/Home controls from falling back to font-dependent Unicode glyphs.
 * Rendering remains governed by the canonical visual-diff gate.
 */
class DeterministicGlyphsTest {
    @Test
    fun savedFilterLabelsResolveToDeterministicCanvasKinds() {
        assertEquals(SavedFilterGlyphKind.PHOTO, SavedFilterGlyphKind.fromLabel("Фото"))
        assertEquals(SavedFilterGlyphKind.VIDEO, SavedFilterGlyphKind.fromLabel("Видео"))
        assertEquals(SavedFilterGlyphKind.CAROUSEL, SavedFilterGlyphKind.fromLabel("Карусели"))
        assertEquals(SavedFilterGlyphKind.COMMENT, SavedFilterGlyphKind.fromLabel("С комментариями"))
    }

    @Test
    fun mediaKindsResolveWithoutUnicodeStandIns() {
        assertEquals(MediaBadgeGlyphKind.VIDEO, MediaBadgeGlyphKind.fromMaterialKind(MaterialKind.VIDEO))
        assertEquals(MediaBadgeGlyphKind.IMAGE, MediaBadgeGlyphKind.fromMaterialKind(MaterialKind.IMAGE))
    }

    @Test
    fun productionHomeAndSavedControlsDoNotRegressToProtectedUnicodeStandIns() {
        val candidates = listOf(
            File("src/main/java/com/inspira/app/ui/InspiraApp.kt"),
            File("app/src/main/java/com/inspira/app/ui/InspiraApp.kt"),
        )
        val sourceFile = candidates.firstOrNull(File::isFile)
        assertTrue("Unable to locate InspiraApp.kt for source-level glyph guard", sourceFile != null)
        val source = requireNotNull(sourceFile).readText()

        listOf("▣", "▶", "▤", "◯", "◎", "×", "⌄", "♥", "⋮", "◉").forEach { glyph ->
            assertFalse("Protected font glyph '$glyph' returned to InspiraApp.kt", source.contains(glyph))
        }
    }
}
