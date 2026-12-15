package com.inspira.app

import com.inspira.app.data.TagLibraryIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TagLibraryIndexTest {
    @Test
    fun ideasTagIncludesWorkspaceAndSketchesAcrossSurfaces() {
        assertEquals(
            listOf("workspace", "sketches"),
            TagLibraryIndex.materialsFor("#идеи").map { it.id.value },
        )
    }

    @Test
    fun tagLookupAcceptsMissingHashPrefix() {
        assertEquals(
            TagLibraryIndex.materialsFor("#идеи").map { it.id.value },
            TagLibraryIndex.materialsFor("идеи").map { it.id.value },
        )
    }

    @Test
    fun surfaceSpecificTagsRemainSearchable() {
        assertEquals(
            listOf("sketches"),
            TagLibraryIndex.materialsFor("#скетчинг").map { it.id.value },
        )
        assertEquals(
            listOf("workspace"),
            TagLibraryIndex.materialsFor("#уют").map { it.id.value },
        )
    }

    @Test
    fun designSummaryCountsUniqueMaterialsAcrossSurfaces() {
        val design = TagLibraryIndex.summaries().first { it.tag == "#дизайн" }

        assertEquals(4, design.materialCount)
    }

    @Test
    fun summariesDoNotDoubleCountSameMaterialAcrossSurfaces() {
        val summaries = TagLibraryIndex.summaries()

        assertTrue(summaries.all { it.materialCount > 0 })
        assertEquals(2, summaries.first { it.tag == "#идеи" }.materialCount)
        assertEquals(1, summaries.first { it.tag == "#уют" }.materialCount)
    }
}
