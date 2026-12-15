package com.inspira.app

import com.inspira.app.data.ReferenceFixtureRepository
import com.inspira.app.domain.MaterialKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReferenceFixtureRepositoryTest {
    @Test
    fun homeFixtureMatchesCanonicalTopicCounts() {
        assertEquals(listOf("AI", "Маркетинг", "Дизайн", "Путешествия", "Рецепты", "Финансы"), ReferenceFixtureRepository.topics.map { it.name })
        assertEquals(listOf(24, 18, 32, 27, 16, 21), ReferenceFixtureRepository.topics.map { it.count })
        assertEquals("Дизайн", ReferenceFixtureRepository.topics.single { it.isHighlighted }.name)
    }

    @Test
    fun canonicalHomeHasSixDeterministicSavedCards() {
        assertEquals(6, ReferenceFixtureRepository.saved.size)
        assertTrue(ReferenceFixtureRepository.saved.any { it.title == "Рабочее пространство, которое вдохновляет" })
        assertTrue(ReferenceFixtureRepository.saved.any { it.title == "Эскизы и идеи для новых проектов" })
    }

    @Test
    fun savedLibraryFixtureMatchesCanonicalFiltersAndMaterialOrder() {
        assertEquals(
            listOf("Все", "Фото", "Видео", "Карусели", "С комментариями"),
            ReferenceFixtureRepository.savedLibraryFilters,
        )
        assertEquals(
            listOf(
                "Рабочее пространство, которое вдохновляет",
                "Хороший дизайн — лучшее мышление",
                "Утренние ритуалы и красивая подача",
                "Горы учат видеть главное",
                "Эскизы и идеи для новых проектов",
                "Простой рецепт пасты за 15 минут",
            ),
            ReferenceFixtureRepository.savedLibrary.map { it.title },
        )
        assertEquals(MaterialKind.VIDEO, ReferenceFixtureRepository.savedLibrary.last().kind)
        assertEquals(24, ReferenceFixtureRepository.savedLibraryTotal)
    }
}
