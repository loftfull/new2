package com.inspira.app.recovery

import android.content.Context
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.json.JSONArray
import org.json.JSONObject

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "ru-rRU-w360dp-h780dp-xhdpi")
class SearchScreenRuntimeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun destinationsUseCatalogMembershipAndOneCanonicalTagCountPerMaterial() {
        fun entry(id: String, topic: String, vararg tags: String, collectionOnly: Boolean = false) =
            LibraryEntry(JSONObject().put("id", id).put("topic", topic).put("tags", JSONArray(tags.toList()))
                .put("recoveryPartKind", if (collectionOnly) "TEXT" else ""))
        val aliases = TagAliases(mapOf("ux" to "Исследования"))
        val entries = listOf(
            entry("one", "Дизайн", "UX", "Исследования"),
            entry("two", "Дизайн", "UX"),
            entry("three", "Дизайнеры", "Дизайн"),
            entry("collection", "Дизайн", "UX", collectionOnly = true),
        )
        val index = SearchDestinations(entries, listOf("Пустая тема"), mapOf("Дизайн" to "Проектирование"), aliases, emptySet())
        val topic = index.matches(SearchDestinationKind.Topic, "дизайн").first()
        assertEquals(SearchDestination(SearchDestinationKind.Topic, "Дизайн"), topic.destination)
        assertEquals("Проектирование", topic.label)
        assertEquals(2, topic.count)
        assertEquals(topic, index.matches(SearchDestinationKind.Topic, "проект").single())
        val tag = index.matches(SearchDestinationKind.Tag, "#UX").single()
        assertEquals("#Исследования", tag.label)
        assertEquals(2, tag.count)
        assertEquals(listOf("one", "two"), MaterialFilters(tags = listOf(tag.destination.key))
            .matching(entries.filterNot(LibraryEntry::collectionOnly), aliases).map(LibraryEntry::id))
        assertEquals(0, index.matches(SearchDestinationKind.Topic, "пустая").single().count)
    }

    @Test fun searchDestinationOpensExactCatalogAndBackRestoresTheSearchSession() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val projects = LibraryProjectSettings(context)
        val previous = projects.active()
        val project = projects.create("Проверка поиска")
        projects.activate(project)
        val store = LibraryStore.get(context, project.id)
        val tagged = store.saveSharedContent("Практика интерфейсов", JSONArray(), "Уроки")
        store.setMaterialTags(tagged, listOf("UX"))
        store.mergeTagsAsAliases(listOf("UX"), "Дизайн")
        val inTopic = store.saveSharedContent("Материал для темы", JSONArray(), "Дизайн")
        val onlyText = store.saveSharedContent("Здесь упоминается дизайн", JSONArray(), "Другое")
        val farTag = "Дизайн 35"
        repeat(35) { index ->
            val id = store.saveSharedContent("Часть архива ${index + 1}", JSONArray(), "Архив")
            store.setMaterialTags(id, listOf("Дизайн ${(index + 1).toString().padStart(2, '0')}"))
        }
        var back: (() -> Unit)? = null
        try {
            compose.setContent {
                val dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
                SideEffect { back = { checkNotNull(dispatcher).onBackPressed() } }
                RecoveryApp()
            }
            compose.waitUntil(15_000) {
                compose.onAllNodesWithTag("unified-catalog").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("catalog-mode-project").performClick().assertIsSelected()
            compose.onNodeWithContentDescription("Поиск в библиотеке").performClick()
            compose.onNodeWithTag("library-search").performTextInput("дизайн")
            val topicHit = compose.onNodeWithTag("search-destination-Topic-Дизайн")
            val tagHit = compose.onNodeWithTag("search-destination-Tag-Дизайн")
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("search-destination-Topic-Дизайн").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithTag("search-destination-Tag-Дизайн").fetchSemanticsNodes().isNotEmpty()
            }
            topicHit.assertIsDisplayed()
            tagHit.assertIsDisplayed()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("search-hit-$onlyText").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("library-search-screen").captureRoboImage("recovery-search-destinations.png")
            compose.onNodeWithText("Формат").performClick()
            compose.onNodeWithText("Фото").performClick()
            topicHit.assertIsDisplayed()
            tagHit.assertIsDisplayed()
            val tagTab = compose.onNode(hasText("Теги") and hasAnyAncestor(hasTestTag("search-categories")))
            tagTab.performClick()
            tagHit.performClick()
            compose.onNodeWithTag("catalog-scope").assertTextEquals("#Дизайн")
            compose.onNodeWithTag("catalog-count").assertTextEquals("1 материал")
            compose.onNodeWithTag("material-$onlyText").assertDoesNotExist()
            compose.onNodeWithTag("material-$inTopic").assertDoesNotExist()
            compose.onNodeWithTag("material-grid").performScrollToNode(hasTestTag("material-$tagged"))
            compose.onNodeWithTag("material-$tagged").performClick()
            compose.onNodeWithTag("post-reader-$tagged").assertIsDisplayed()
            compose.onNodeWithContentDescription("Назад").performClick()
            compose.onNodeWithTag("catalog-count").assertTextEquals("1 материал")
            compose.runOnIdle { checkNotNull(back).invoke() }
            compose.onNodeWithTag("library-search").assertTextContains("дизайн")
            tagTab.assertIsSelected()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("search-destination-Tag-Дизайн").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNode(hasText("Все") and hasAnyAncestor(hasTestTag("search-categories"))).performClick()
            compose.onNodeWithText("Фото").assertIsSelected()
            topicHit.performClick()
            compose.onNodeWithTag("catalog-scope").assertTextEquals("Дизайн")
            compose.onNodeWithTag("catalog-count").assertTextEquals("1 материал")
            compose.onNodeWithTag("material-grid").performScrollToNode(hasTestTag("material-$inTopic"))
            compose.onNodeWithTag("material-$inTopic").assertIsDisplayed()
            compose.runOnIdle { checkNotNull(back).invoke() }
            tagTab.performClick()
            val results = compose.onNodeWithTag("search-results")
            val farHit = hasTestTag("search-destination-Tag-$farTag")
            results.performScrollToNode(farHit)
            compose.onNode(farHit).performClick()
            compose.onNodeWithTag("catalog-scope").assertTextEquals("#$farTag")
            compose.onNodeWithTag("catalog-back-to-search").performClick()
            compose.waitUntil(10_000) { compose.onAllNodes(farHit).fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(farHit).assertIsDisplayed()
            compose.onNodeWithContentDescription("Закрыть поиск").performClick()
            compose.onNodeWithTag("catalog-mode-project").assertIsSelected()
            compose.onNodeWithContentDescription("Прочее · темы").performClick()
            compose.onNode(hasText("Теги") and hasAnyAncestor(isPopup())).performClick()
            tagTab.assertIsSelected()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("search-destination-Tag-Дизайн").fetchSemanticsNodes().isNotEmpty()
            }
        } finally {
            projects.activate(previous)
        }
    }

    @Test fun searchFiltersTheCurrentScopeThenRestoresRankedNavigationAcrossAllResults() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        LibraryStore(context).use { store ->
            val exact = store.saveUrl("https://old-example.org/first")
            store.edit(exact) { it.put("title", "Курс фотографии").put("savedAt", 10L) }
            val mention = store.saveUrl("https://another-example.org/second")
            store.edit(mention) { it.put("title", "Уроки выходного дня").put("originalText", "Здесь описан курс фотографии.") }
            val other = store.saveUrl("https://third-example.org/third")
            store.edit(other) { it.put("title", "Настройки камеры") }
            val history = SearchHistory(context.getSharedPreferences("search-screen-test", 0))
            history.clear()
            var opened = emptyList<String>()
            val entries = store.entries.value
            compose.setContent {
                RecoveryTheme {
                    LibrarySearchSheet("курс фотографии", true, entries, store, {}, {},
                        { entry, ordered -> opened = listOf(entry.id) + ordered.map(LibraryEntry::id) },
                        currentScope = SearchScope("В этой коллекции", setOf(mention, other)), history = history)
                }
            }
            compose.onNodeWithTag("library-search-screen").assertIsDisplayed()
            compose.waitUntil(10_000) { compose.onAllNodesWithTag("search-hit-$exact").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("В этой коллекции").performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithTag("search-hit-$mention").fetchSemanticsNodes().isNotEmpty()
                && compose.onAllNodesWithTag("search-hit-$exact").fetchSemanticsNodes().isEmpty() }
            compose.onNodeWithText("Формат").performClick()
            compose.onNodeWithText("Фото").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Нет материалов с этими фильтрами").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Сбросить фильтры").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("search-hit-$exact").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithText("2 материала").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onRoot().captureRoboImage("recovery-ranked-search.png")
            compose.onNodeWithTag("search-hit-$exact").performClick()
            compose.runOnIdle { assertEquals(listOf(exact, exact, mention), opened) }
            assertEquals(listOf("курс фотографии"), history.read())
            compose.onNodeWithContentDescription("Очистить запрос").performClick()
            compose.onNodeWithText("Недавние запросы").assertIsDisplayed()
            compose.onNodeWithText("Очистить историю").performClick()
            compose.onNodeWithText("Недавние запросы").assertDoesNotExist()
            assertEquals(emptyList<String>(), history.read())
        }
    }

    @Test fun searchingReelsKeepsPosterOnlyResultsAndExcludesOtherVideo() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        LibraryStore(context).use { store ->
            val reel = store.saveUrl("https://www.instagram.com/reel/MatchingReel/")
            val video = store.saveUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ")
            store.edit(reel) { it.put("title", "Урок монтажа для Reels") }
            store.edit(video) { it.put("title", "Урок монтажа для YouTube") }
            compose.setContent { RecoveryTheme {
                LibrarySearchSheet("урок монтажа", true, store.entries.value, store, {}, {}, { _, _ -> })
            } }
            compose.onNodeWithText("Формат").performClick()
            compose.onNodeWithText("Reels").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("1 материал").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("search-hit-$reel").assertExists()
            compose.onNodeWithTag("search-hit-$video").assertDoesNotExist()
        }
    }

    @Test fun historyIsBoundedAndIndependentPerProject() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val home = SearchHistory(context.getSharedPreferences("search-unit-home", 0))
        val work = SearchHistory(context.getSharedPreferences("search-unit-work", 0))
        home.clear()
        work.clear()
        repeat(16) { home.record("тема $it") }
        home.record("ТЕМА   15")
        assertEquals(12, home.read().size)
        assertEquals("ТЕМА 15", home.read().first())
        assertEquals(emptyList<String>(), work.read())
        work.record("Документы")
        home.clear()
        assertEquals(listOf("Документы"), work.read())
    }

    @Test fun longSearchSavesAWindowOfNeighborsWithoutDroppingTheSelectedResult() {
        val entries = List(1_000) { LibraryEntry(org.json.JSONObject().put("id", "material-$it")) }
        assertEquals(entries.subList(400, 601).map(LibraryEntry::id), searchNavigationWindow(entries, entries[500]))
        assertEquals(entries.takeLast(201).map(LibraryEntry::id), searchNavigationWindow(entries, entries.last()))
    }
}
