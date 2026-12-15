package com.inspira.app.recovery

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h720dp-xhdpi")
class TopicCatalogRuntimeTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var store: LibraryStore
    private var existingIds = emptyList<String>()
    private var collectionId: String? = null

    @After fun restoreCatalog() {
        if (!::store.isInitialized) return
        val db = store.writableDatabase
        collectionId?.let {
            db.delete("collection_members", "collection_id=?", arrayOf(it))
            db.delete("collections", "id=?", arrayOf(it))
        }
        repeat(4) {
            db.delete("materials", "id=?", arrayOf("example-$it"))
            db.delete("material_fts", "id=?", arrayOf("example-$it"))
        }
        existingIds.forEach { db.execSQL("UPDATE materials SET deleted=0 WHERE id=?", arrayOf(it)) }
        store.refresh()
    }

    @Test fun topicsRankByPopulationAndUnusedPresetsStayAvailableWhenCountsChange() {
        fun entry(topic: String) = LibraryEntry(JSONObject().put("topic", topic))
        val first = catalogTopicGroups(listOf(entry("Дизайн"), entry("Бизнес"), entry("Дизайн")), listOf("Дизайн"))
        assertEquals(listOf("Дизайн" to 2, "Бизнес" to 1), first.take(2))
        assertEquals(first.size, first.map { it.first }.distinct().size)
        assertTrue("Наука" to 0 in first)
        assertTrue(first.none { it.first == TopicCoverPreset.Design.label })
        val reranked = catalogTopicGroups(listOf(entry("Бизнес"), entry("Бизнес"), entry("Дизайн")), emptyList())
        assertEquals(listOf("Бизнес" to 2, "Дизайн" to 1), reranked.take(2))
    }

    @Test fun colorBadgesInTopicsAndCollectionsKeepFilteringAndNavigation() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        store = LibraryStore.get(context)
        // Keep screenshots independent of private archives present in some local builds.
        context.assets.list("delivery").orEmpty().forEach { archive ->
            store.writableDatabase.execSQL("INSERT OR IGNORE INTO receipts(name) VALUES (?)", arrayOf(archive))
        }
        store.refresh()
        existingIds = store.entries.value.map { it.id }
        existingIds.forEach { store.setDeleted(it, true) }
        val names = listOf("AI и разработка", "Дизайн", "Путешествия", "Своё дело")
        names.forEachIndexed { index, name ->
            store.upsert(
                LibraryEntry(
                    JSONObject().put("id", "example-$index")
                        .put("title", "Материал для темы $index")
                        .put("topic", name)
                        .put("state", "READY")
                        .put("savedAt", index + 1L),
                ),
            )
        }
        collectionId = store.createCollection("Путешествия", "example-2")

        compose.setContent { RecoveryApp() }
        compose.waitUntil(15_000) {
            compose.onAllNodesWithTag("topics-row-0").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("AI и разработка").assertIsDisplayed()
        val topics = compose.onNodeWithTag("topics-row-0")
        topics.performScrollToNode(hasTestTag("topic-tile-Путешествия"))
        compose.onNodeWithText("Путешествия", useUnmergedTree = true).assertIsDisplayed()
        topics.performScrollToIndex(0)
        compose.onRoot().captureRoboImage("recovery-topic-icons.png")

        topics.performScrollToNode(hasTestTag("topic-tile-Дизайн"))
        compose.onNodeWithTag("topic-tile-Дизайн").performClick()
        compose.onNode(hasText("Дизайн") and hasClickAction() and isSelected()).assertIsDisplayed()
        compose.onNodeWithText("Материал для темы 1").assertIsDisplayed()
        compose.onNodeWithText("Материал для темы 3").assertDoesNotExist()

        compose.onNodeWithContentDescription("Коллекции").performClick()
        compose.onNodeWithTag("collection-board").assertIsDisplayed()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(
            hasContentDescription("Действия коллекции Путешествия"),
        )
        compose.onRoot().captureRoboImage("recovery-collection-icons.png")
        compose.onNodeWithContentDescription("Действия коллекции Путешествия").performClick()
        compose.onNodeWithText("Изменить обложку").performClick()
        compose.onNodeWithText("Прохладный").performClick()
        compose.onNodeWithText("Сохранить обложку").performClick()
        compose.waitUntil(10_000) { store.collections.value.firstOrNull { it.id == collectionId }?.cover?.style == CoverStyle.Cool }
        compose.onNodeWithText("Путешествия").performClick()
        compose.onNodeWithText("По папкам").performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Материал для темы 2").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Материал для темы 2").assertIsDisplayed()
        compose.onNodeWithText("Материал для темы 1").assertDoesNotExist()
    }
}
