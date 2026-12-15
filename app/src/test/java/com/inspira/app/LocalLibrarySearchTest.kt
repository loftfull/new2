package com.inspira.app

import com.inspira.app.data.LocalLibrarySearch
import com.inspira.app.data.ReferenceFixtureRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalLibrarySearchTest {
    @Test
    fun titleQueryFindsPastaOnly() {
        assertEquals(
            listOf("pasta"),
            LocalLibrarySearch.search("паста").materials.map { it.id.value },
        )
    }

    @Test
    fun tagQueryFindsPasta() {
        assertTrue(
            LocalLibrarySearch.search("рецепты").materials.any { it.id.value == "pasta" },
        )
    }

    @Test
    fun designQueryFindsTopicAndMaterials() {
        val result = LocalLibrarySearch.search("дизайн")

        assertTrue(result.topics.any { it.id.value == "design" })
        assertTrue(result.materials.any { it.id.value == "good-design" })
    }

    @Test
    fun searchIncludesTagsFromHomeVariantOfSameMaterial() {
        val ids = LocalLibrarySearch.search("идеи").materials.map { it.id.value }

        assertTrue(ids.contains("workspace"))
        assertTrue(ids.contains("sketches"))
    }

    @Test
    fun searchDoesNotLoseHomeSpecificTagWhenSavedVariantExists() {
        val ids = LocalLibrarySearch.search("скетчинг").materials.map { it.id.value }

        assertTrue(ids.contains("sketches"))
    }

    @Test
    fun impossibleQueryReturnsNoResults() {
        val result = LocalLibrarySearch.search("несуществующий запрос")

        assertTrue(result.materials.isEmpty())
        assertTrue(result.topics.isEmpty())
    }

    @Test
    fun hashPrefixDoesNotChangeTagMatching() {
        val plain = LocalLibrarySearch.search("рецепты").materials.map { it.id.value }
        val hash = LocalLibrarySearch.search("#рецепты").materials.map { it.id.value }

        assertEquals(plain, hash)
    }

    @Test
    fun blankQueryReturnsNoResults() {
        val result = LocalLibrarySearch.search("  ")

        assertTrue(result.materials.isEmpty())
        assertTrue(result.topics.isEmpty())
    }

    @Test
    fun topicEntryUsesTheSameNormalizedSearchPath() {
        val recipes = ReferenceFixtureRepository.topics.first { it.id.value == "recipes" }
        val query = LocalLibrarySearch.queryForTopic(recipes)
        val result = LocalLibrarySearch.search(query)

        assertEquals("рецепты", query)
        assertTrue(result.topics.any { it.id.value == "recipes" })
        assertEquals(listOf("pasta"), result.materials.map { it.id.value })
    }

    @Test
    fun tagEntryUsesTheSameNormalizedSearchPath() {
        val workspace = ReferenceFixtureRepository.savedLibrary.first { it.id.value == "workspace" }
        val interior = workspace.tags.first { it.value == "#интерьер" }
        val query = LocalLibrarySearch.queryForTag(interior)
        val result = LocalLibrarySearch.search(query)

        assertEquals("интерьер", query)
        assertEquals(listOf("workspace"), result.materials.map { it.id.value })
    }

    @Test
    fun multiTokenQueryRequiresEveryTermAndPreservesFixtureOrder() {
        assertEquals(
            listOf("workspace", "sketches"),
            LocalLibrarySearch.search("дизайн идеи").materials.map { it.id.value },
        )
    }

    @Test
    fun multiTokenQueryDoesNotMatchWhenOnlyOneTermIsPresent() {
        val result = LocalLibrarySearch.search("дизайн путешествия")

        assertTrue(result.materials.isEmpty())
        assertTrue(result.topics.isEmpty())
    }
}
