package com.inspira.app.recovery

import android.content.Context
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h720dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TagPickerConsistencyTest {
    @get:Rule val compose = createComposeRule()

    @Test fun oneCanonicalSuggestionUsesTheStrongestSourceAndHashtagsKeepTheirOriginalSpelling() {
        val aliases = TagAliases(mapOf("prompt" to "Промпты", "feed" to "YouTube"))
        val groups = tagSuggestionGroups(
            selected = listOf("Rust"),
            catalog = listOf("Rust", "prompt", "DeepSeek", "Дизайн", "Linux", "Архив"),
            sources = TagSuggestionSources(ai = listOf("ПРОМПТЫ", "#Instagram", "feed", "DeepSeek"),
                local = listOf("prompt", "Дизайн", "пример.рф"), recent = listOf("Linux", "Rust", "deepseek")),
            aliases = aliases,
            query = "",
        )
        assertEquals(listOf(TagSuggestionOrigin.Ai, TagSuggestionOrigin.Local, TagSuggestionOrigin.Recent, TagSuggestionOrigin.Catalog),
            groups.map(TagSuggestionGroup::origin))
        assertEquals(listOf(listOf("Промпты", "DeepSeek"), listOf("Дизайн"), listOf("Linux"), listOf("Архив")),
            groups.map(TagSuggestionGroup::tags))
        assertEquals(listOf("#prompt", "#ПРОМПТЫ"), visibleSourceHashtags(listOf("#prompt", "#Prompt", "#ПРОМПТЫ"), ""))
    }

    @Test fun captureSuggestionGroupsDoNotRepeatVisibleHashtagsOrContextTags() {
        val groups = tagSuggestionGroups(emptyList(), listOf("Промпты", "Linux", "Обучение"),
            TagSuggestionSources(ai = listOf("Промпты", "Linux"), local = listOf("Обучение"),
                recent = listOf("Linux"), contextual = listOf("Обучение")),
            TagAliases(mapOf("prompt" to "Промпты")), "", displayedHashtags = listOf("#prompt"))
        assertEquals(listOf(
            TagSuggestionGroup(TagSuggestionOrigin.Contextual, listOf("Обучение")),
            TagSuggestionGroup(TagSuggestionOrigin.Ai, listOf("Linux")),
        ), groups)
    }

    @Test fun localRulesSuggestSemanticTagsWithoutWritingCatalogOrChangingLegacyValues() {
        val url = "https://www.instagram.com/reel/Example/"
        val description = "DeepSeek и искусственный интеллект. #Linux #Prompt"
        val result = organizeLink(url, description = description)
        assertEquals(listOf("DeepSeek"), importLocalTagSuggestions(url, "", description, ""))
        assertTrue(result.tags.containsAll(listOf("DeepSeek", "Reels", "Linux", "Prompt")))
        val newEntry = JSONObject().put(ConfirmedImportTagsKey, true)
        newEntry.applyAutomaticOrganization(result)
        assertFalse(newEntry.has("recoveryAutoTags"))
        val legacy = JSONObject().put("recoveryAutoTags", org.json.JSONArray(listOf("Старый тег")))
        legacy.applyAutomaticOrganization(result)
        assertEquals(listOf("Старый тег"), legacy.getJSONArray("recoveryAutoTags").strings())
    }

    @Test fun sourceHashtagsCanBeChosenRejectedCorrectedOrReplacedWithoutTouchingOriginals() {
        var selected by mutableStateOf(listOf("Дизайн"))
        var input by mutableStateOf("")
        val source = listOf("#linux", "#промо", "#ноавя", "#другой")
        compose.setContent {
            RecoveryTheme {
                TagPicker(selected, { selected = it }, input, { input = it }, listOf("дизайн", "Linux", "Другое"),
                    TagAliases(), true, Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                    sources = TagSuggestionSources(ai = listOf("Дизайн"), recent = listOf("Linux"), hashtags = source))
            }
        }
        compose.onNodeWithText("Выбрано · 1").assertIsDisplayed()
        assertEquals(1, compose.onAllNodesWithTag("tag-suggestion-Linux").fetchSemanticsNodes().size)
        compose.onNodeWithText("#linux").performClick()
        compose.onNodeWithContentDescription("Действия для #промо").performClick()
        compose.onNodeWithText("Отклонить").performClick()
        compose.onNodeWithText("#промо").assertDoesNotExist()
        compose.onNodeWithContentDescription("Действия для #ноавя").performClick()
        compose.onNodeWithText("Изменить").performClick()
        compose.onNodeWithTag("tag-picker-input").performTextReplacement("Новая")
        compose.onNodeWithContentDescription("Применить имя тега").performClick()
        compose.onNodeWithContentDescription("Действия для #другой").performClick()
        compose.onNodeWithText("Выбрать существующий тег").performClick()
        compose.onNodeWithTag("tag-suggestion-Другое").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(listOf("Дизайн", "Linux", "Новая", "Другое"), selected)
            assertEquals(listOf("#linux", "#промо", "#ноавя", "#другой"), source)
        }
    }

    @Test fun matchingConfirmedTagsUseTheirDisplayNamesAndRankAheadOfNovelRecommendations() {
        val aliases = TagAliases(mapOf("llm" to "Языковые модели"))
        val catalog = listOf("Языковые модели", "Машинное обучение")
        val sources = TagSuggestionSources(ai = listOf("Новый 1", "Новый 2", "Новый 3", "Новый 4", "Новый 5", "LLM"),
            local = listOf("МАШИННОЕ ОБУЧЕНИЕ"))
        val suggestions = tagSuggestionGroups(emptyList(), catalog, sources, aliases, "")
            .flatMap(TagSuggestionGroup::tags)
        assertEquals(5, suggestions.size)
        assertTrue(suggestions.containsAll(catalog))
        assertEquals("Машинное обучение", matchingHashtagTag("#Машинное_обучение", catalog, aliases))
        assertEquals("Языковые модели", matchingHashtagTag("#LLM", catalog, aliases))
        assertEquals(listOf("Рабочий тег"), applyTagInput(emptyList(), "  Рабочий   тег  "))
        assertEquals(listOf("Рабочий  тег"), applyTagInput(listOf("Рабочий  тег"), "рабочий тег"))
    }

    @Test fun cleanupAndMergeUndoPreserveLegacyDataAndEveryPreviousAlias() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val profile = java.util.UUID.randomUUID().toString()
        val legacy = LibraryEntry(JSONObject().put("id", "legacy")
            .put("tags", JSONArray(listOf("YouTube", "AI")))
            .put("recoveryAutoTags", JSONArray(listOf("YouTube", "Reels", "Исследования"))))
        val entries = listOf(legacy)
        LibraryStore(context, projectId = profile).use { store ->
            val (_, baseline) = store.mergeTagsAsAliases(listOf("Промпты"), "Подсказки")
            val (previous, merged) = store.mergeTagsAsAliases(listOf("Подсказки", "AI"), "Идеи")
            assertFalse(store.restoreTagAliases(baseline, TagAliases()))
            assertTrue(store.restoreTagAliases(merged, previous))
            assertEquals(baseline.rules, store.tagAliases.value.rules)
            assertEquals(listOf("Reels"), legacyTagCleanupCandidates(entries, TagAliases(), emptySet()))
            assertEquals("Искусственный интеллект",
                suggestedTagMerges(listOf("AI", "ИИ")).single().first)
            store.setLegacyTagVisibility(setOf("Reels"), hidden = true)
        }
        LibraryStore(context, projectId = profile).use { reopened ->
            val hidden = reopened.hiddenLegacyTagKeys.value
            assertEquals(setOf("reels"), hidden)
            assertEquals(listOf("Исследования"), catalogTagsByOrigin(entries, TagAliases(), hidden).second)
            assertEquals(listOf("YouTube", "Reels", "Исследования"), legacy.automaticTags)
            reopened.setLegacyTagVisibility(hidden, hidden = false)
            assertEquals(listOf("Reels"), legacyTagCleanupCandidates(entries, TagAliases(), reopened.hiddenLegacyTagKeys.value))
        }
    }
}
