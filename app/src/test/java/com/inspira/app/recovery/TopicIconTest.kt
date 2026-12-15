package com.inspira.app.recovery

import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TopicIconTest {
    @Test fun resolvesRecognizableSubjectsInRussianAndEnglish() {
        mapOf(
            "Без темы" to TopicIcon.Inbox,
            "Искусственный интеллект" to TopicIcon.AI,
            "AI и дизайн" to TopicIcon.AI,
            "Дизайн и AI" to TopicIcon.Design,
            "Machine learning" to TopicIcon.AI,
            "Основы машинного обучения" to TopicIcon.AI,
            "Автомобили и техника" to TopicIcon.Car,
            "Автоматизация" to TopicIcon.Technology,
            "Военная техника" to TopicIcon.Security,
            "Дизайн и UI/UX" to TopicIcon.Design,
            "Business & Finance" to TopicIcon.Finance,
            "Путешествия и отдых" to TopicIcon.Travel,
            "Обучение и развитие" to TopicIcon.Learning,
            "Одежда" to TopicIcon.Shopping,
            "Недвижимость" to TopicIcon.Home,
            "Политика" to TopicIcon.News,
            "Медицина" to TopicIcon.Medicine,
            "Medicine" to TopicIcon.Medicine,
            "Врач и лечение" to TopicIcon.Medicine,
            "Здоровье" to TopicIcon.Health,
        ).forEach { (name, expected) -> assertEquals(name, expected, TopicIcon.forName(name)) }
    }

    @Test fun avoidsCommonFalseMatches() {
        listOf("Доменные имена", "Доминик", "Mountain View", "Морские истории")
            .forEach { name -> assertEquals(name, TopicIcon.Folder, TopicIcon.forName(name)) }
    }

    @Test fun customTopicGetsStableNeutralPictogramsWithoutMonograms() {
        val neutral = setOf(TopicIcon.Folder, TopicIcon.Archive, TopicIcon.Bookmark, TopicIcon.Layers)
        val custom = topicAppearance("Своё дело")
        assertTrue(custom.icon in neutral)
        assertEquals("", custom.initials)
        assertEquals(custom, topicAppearance("СВОЕ   ДЕЛО!"))
        assertEquals(topicAppearance("AI"), topicAppearance("ＡＩ"))
        assertEquals("", topicAppearance("𐐨").initials)
        assertEquals("", topicAppearance("✨").initials)
        val appearances = listOf("Своё дело", "Морские истории", "Личный архив", "Мои находки").map(::topicAppearance)
        assertTrue(appearances.distinct().size > 1)
        assertTrue(appearances.all { it.icon in neutral && it.initials.isBlank() })
    }

    @Test fun allGlyphColorsMeetTextContrast() {
        TopicColor.entries.forEach { palette ->
            val contrast = (palette.surface.luminance() + .05f) / (palette.ink.luminance() + .05f)
            assertTrue("${palette.name}: $contrast", contrast >= 4.5f)
        }
    }
}
