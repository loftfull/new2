package com.inspira.app.recovery

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class TopicSectionsTest {
    private val context get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private lateinit var store: LibraryStore

    @org.junit.Before fun open() {
        context.deleteDatabase("recovery-library.db")
        store = LibraryStore(context)
    }

    @org.junit.After fun close() = store.close()

    @Test fun sectionsGroupOnlyTheirOwnTopicAndMoveSelectedMaterials() {
        val bali = store.saveSharedContent("Маршрут на Бали", JSONArray(), "Туризм")
        val thailand = store.saveSharedContent("Маршрут в Таиланд", JSONArray(), "Туризм")
        val other = store.saveSharedContent("Рецепт", JSONArray(), "Кулинария")
        store.saveTopicSection("Туризм", "Бали", setOf(bali, thailand))
        assertEquals(listOf(TopicSection("Бали", 2)), topicSections(store.entries.value, "Туризм"))

        store.saveTopicSection("Туризм", "Таиланд", setOf(thailand))
        store.saveTopicSection("Кулинария", "Бали", setOf(other))
        assertEquals(listOf(TopicSection("Бали", 1), TopicSection("Таиланд", 1)),
            topicSections(store.entries.value, "Туризм"))
        assertEquals("Бали", store.find(other)?.topicSection)
        assertThrows(IllegalStateException::class.java) {
            store.saveTopicSection("Туризм", "Бали", setOf(bali, other))
        }
        assertEquals("Бали", store.find(bali)?.topicSection)

        store.setMaterialTopic(bali, "Архив")
        store.setMaterialTopic(bali, "Туризм")
        assertNull(store.find(bali)?.topicSection)
        assertEquals(listOf(TopicSection("Таиланд", 1)), topicSections(store.entries.value, "Туризм"))
    }

    @Test fun editingASectionUpdatesMembershipAndSurvivesBackup() {
        val first = store.saveSharedContent("Места для поездки", JSONArray(), "Туризм")
        val second = store.saveSharedContent("Отели Турции", JSONArray(), "Туризм")
        store.saveTopicSection("Туризм", "Турция", setOf(first, second))
        store.saveTopicSection("Туризм", "Турция", setOf(second), previousName = "Турция")
        assertNull(store.find(first)?.topicSection)
        assertEquals("Турция", store.find(second)?.topicSection)
        val archive = ByteArrayOutputStream().also(store::exportArchive).toByteArray()
        store.setDeleted(second, true)
        assertNull(store.find(second))
        store.close()
        context.deleteDatabase("recovery-library.db")
        store = LibraryStore(context)
        store.importArchive(ByteArrayInputStream(archive))
        assertEquals(listOf(TopicSection("Турция", 1)), topicSections(store.entries.value, "Туризм"))
    }

    @Test fun restoringTrashedPostsUsesTheRenamedSectionAndDoesNotRecreateDeletedSection() {
        val first = store.saveSharedContent("Острова", JSONArray(), "Туризм")
        val second = store.saveSharedContent("Виллы", JSONArray(), "Туризм")
        store.saveTopicSection("Туризм", "Бали", setOf(first, second))
        store.setDeleted(second, true)
        store.saveTopicSection("Туризм", "Индонезия", setOf(first), previousName = "Бали")
        store.setDeleted(second, false)
        assertEquals("Индонезия", store.find(second)?.topicSection)
        store.setDeleted(second, true)
        store.saveTopicSection("Туризм", "Индонезия", emptySet(), previousName = "Индонезия")
        store.setDeleted(second, false)
        assertNull(store.find(second)?.topicSection)
        assertTrue(topicSections(store.entries.value, "Туризм").isEmpty())
    }

    @Test fun savesIntoTheCurrentSectionAndKeepsItsNameSearchable() {
        val first = store.saveSharedContent("Мой маршрут", JSONArray(), "Туризм", topicSection = "Остров Самуи")
        val second = store.saveLinks(listOf("https://example.org/island"), "Туризм", topicSection = "Остров Самуи").single()
        assertEquals(setOf(first, second), store.search("Самуи"))
        assertEquals(listOf(TopicSection("Остров Самуи", 2)), topicSections(store.entries.value, "Туризм"))
    }
}
