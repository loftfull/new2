package com.inspira.app

import com.inspira.app.ui.LegacyPhase1GlyphContract
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards deterministic icon ownership for the measured Tags/Search/Material
 * Detail source. Font glyph stand-ins are allowed only in the historical
 * migration registry; production measured shells must use Canvas primitives.
 *
 * Visual acceptance still requires a real Roborazzi ACTUAL + canonical
 * REFERENCE + diff/UI-tree metrics.
 */
class Phase1AuxiliaryGlyphContractTest {
    private val auditedLegacyGlyphs = listOf(
        "×",
        "⌄",
        "≡+",
        "⋮",
        "●",
        "◎",
        "▣",
        "◉",
        "›",
        "▧",
        "▤",
        "◇",
        "⌯",
        "♥",
        "◷",
    )

    @Test
    fun everyAuditedLegacyGlyphHasDeterministicReplacement() {
        auditedLegacyGlyphs.forEach { glyph ->
            assertNotNull(
                "No deterministic replacement registered for audited legacy glyph '$glyph'",
                LegacyPhase1GlyphContract.replacementFor(glyph),
            )
        }
    }

    @Test
    fun everyRegisteredReplacementNamesAnImplementedCanvasPrimitive() {
        val glyphSource = listOf("DeterministicGlyphs.kt", "Phase1AuxiliaryGlyphs.kt")
            .mapNotNull(::locateOrNull)
            .joinToString("\n") { it.readText() }

        LegacyPhase1GlyphContract.replacements.values.toSet().forEach { primitive ->
            assertTrue(
                "Registered deterministic primitive '$primitive' is missing from deterministic glyph sources",
                glyphSource.contains("fun $primitive("),
            )
        }
    }

    @Test
    fun measuredPhase1ShellsContainNoAuditedFontGlyphStandIns() {
        val screenSource = locate("CanonicalPhase1RemainingScreens.kt").readText()

        auditedLegacyGlyphs.forEach { glyph ->
            assertFalse(
                "Legacy font glyph '$glyph' returned to measured Phase-1 source; use ${LegacyPhase1GlyphContract.replacementFor(glyph)}",
                screenSource.contains(glyph),
            )
        }
    }

    private fun locate(name: String): File = requireNotNull(locateOrNull(name)) {
        "Unable to locate $name for source-level glyph contract"
    }

    private fun locateOrNull(name: String): File? {
        val candidates = listOf(
            File("src/main/java/com/inspira/app/ui/$name"),
            File("app/src/main/java/com/inspira/app/ui/$name"),
        )
        return candidates.firstOrNull(File::isFile)
    }
}
