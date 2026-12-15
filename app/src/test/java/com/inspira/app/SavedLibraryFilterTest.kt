package com.inspira.app

import com.inspira.app.data.ReferenceFixtureRepository
import com.inspira.app.data.SavedLibraryFilter
import com.inspira.app.data.filterSavedLibrary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SavedLibraryFilterTest {
    @Test
    fun videoFilterReturnsOnlyVideoFixtures() {
        val result = filterSavedLibrary(
            ReferenceFixtureRepository.savedLibrary,
            SavedLibraryFilter.VIDEO,
        )

        assertEquals(listOf("morning-coffee", "pasta"), result.map { it.id.value })
    }

    @Test
    fun commentsFilterReturnsOnlyMaterialsWithAuthorComments() {
        val result = filterSavedLibrary(
            ReferenceFixtureRepository.savedLibrary,
            SavedLibraryFilter.WITH_COMMENTS,
        )

        assertEquals(listOf("mountains", "sketches"), result.map { it.id.value })
    }

    @Test
    fun photoFilterExcludesVideosAndCarousels() {
        val result = filterSavedLibrary(
            ReferenceFixtureRepository.savedLibrary,
            SavedLibraryFilter.PHOTO,
        )

        assertEquals(listOf("good-design", "mountains", "sketches"), result.map { it.id.value })
    }

    @Test
    fun carouselFilterUsesExplicitFixtureFormatInsteadOfMaterialIdMagic() {
        val result = filterSavedLibrary(
            ReferenceFixtureRepository.savedLibrary,
            SavedLibraryFilter.CAROUSEL,
        )

        assertEquals(listOf("workspace"), result.map { it.id.value })
        assertTrue(result.all { it.isCarousel })
    }

    @Test
    fun allFilterPreservesCanonicalSavedOrder() {
        val result = filterSavedLibrary(
            ReferenceFixtureRepository.savedLibrary,
            SavedLibraryFilter.ALL,
        )

        assertEquals(ReferenceFixtureRepository.savedLibrary, result)
    }
}
