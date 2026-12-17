package com.inspira.app.recovery

import android.content.Context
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

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "ru-rRU-w360dp-h780dp-xhdpi")
class SearchScreenRuntimeTest {
    @get:Rule val compose = createComposeRule()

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
            compose.waitUntil(10_000) { compose.onAllNodesWithText("Ничего не найдено").fetchSemanticsNodes().isNotEmpty() }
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
