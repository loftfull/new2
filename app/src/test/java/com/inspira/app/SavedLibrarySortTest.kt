package com.inspira.app

import com.inspira.app.data.SavedLibrarySort
import com.inspira.app.data.sortSavedLibrary
import com.inspira.app.domain.MaterialId
import com.inspira.app.domain.MaterialKind
import com.inspira.app.domain.SavedMaterial
import org.junit.Assert.assertEquals
import org.junit.Test

class SavedLibrarySortTest {
    private val materials = listOf(
        SavedMaterial(MaterialId("newest"), "Newest", emptyList(), MaterialKind.IMAGE),
        SavedMaterial(MaterialId("middle"), "Middle", emptyList(), MaterialKind.IMAGE),
        SavedMaterial(MaterialId("oldest"), "Oldest", emptyList(), MaterialKind.IMAGE),
    )

    @Test
    fun newestFirstPreservesCanonicalFixtureOrder() {
        val result = sortSavedLibrary(materials, SavedLibrarySort.NEWEST_FIRST)

        assertEquals(listOf("newest", "middle", "oldest"), result.map { it.id.value })
    }

    @Test
    fun oldestFirstReversesCanonicalFixtureOrder() {
        val result = sortSavedLibrary(materials, SavedLibrarySort.OLDEST_FIRST)

        assertEquals(listOf("oldest", "middle", "newest"), result.map { it.id.value })
    }
}
