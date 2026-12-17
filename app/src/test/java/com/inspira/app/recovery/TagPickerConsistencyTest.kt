package com.inspira.app.recovery

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
        assertEquals(listOf(listOf("ПРОМПТЫ", "DeepSeek"), listOf("Дизайн"), listOf("Linux"), listOf("Архив")),
            groups.map(TagSuggestionGroup::tags))
        assertEquals(listOf("#prompt", "#ПРОМПТЫ"), visibleSourceHashtags(listOf("#prompt", "#Prompt", "#ПРОМПТЫ"), ""))
    }

    @Test fun localRulesIdentifySemanticEvidenceAndKeepSourceHashtagsOutOfNewAutomaticTags() {
        val url = "https://www.instagram.com/reel/Example/"
        val description = "DeepSeek и искусственный интеллект. #Linux #Prompt"
        val result = organizeLink(url, description = description)
        assertEquals(listOf("DeepSeek"), importLocalTagSuggestions(url, "", description, ""))
        assertTrue(result.tags.containsAll(listOf("DeepSeek", "Reels", "Linux", "Prompt")))
        val newEntry = JSONObject().put("recoveryImportSemanticTagsOnly", true)
        newEntry.applyAutomaticOrganization(result)
        assertEquals(listOf("DeepSeek"), newEntry.getJSONArray("recoveryAutoTags").strings())
        val legacy = JSONObject()
        legacy.applyAutomaticOrganization(result)
        assertTrue(legacy.getJSONArray("recoveryAutoTags").strings().containsAll(listOf("Reels", "Linux", "Prompt")))
    }

    @Test fun selectedAiGroupAndRecentOptionsSharePickerWhileSourceHashtagsAreReadOnly() {
        var selected by mutableStateOf(listOf("Дизайн"))
        compose.setContent {
            RecoveryTheme {
                TagPicker(selected, { selected = it }, "", {}, listOf("дизайн", "Linux"), TagAliases(), true,
                    sources = TagSuggestionSources(ai = listOf("Дизайн"), selectedAi = true, aiUnavailable = true,
                        recent = listOf("Linux"), hashtags = listOf("#linux")))
            }
        }
        compose.onNodeWithText("Выбрано · 1 · AI").assertIsDisplayed()
        compose.onNodeWithText("AI недоступен").assertIsDisplayed()
        assertEquals(1, compose.onAllNodesWithTag("tag-suggestion-Linux").fetchSemanticsNodes().size)
        compose.onNodeWithText("#linux").assert(!SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick))
        compose.onNodeWithTag("tag-suggestion-Linux").performClick()
        compose.runOnIdle { assertEquals(listOf("Дизайн", "Linux"), selected) }
    }
}
