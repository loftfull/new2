package com.inspira.app.recovery

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h720dp-xhdpi")
class PostProofreadingRuntimeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun readerCorrectsLocallyAndSwitchesBetweenSavedAndOriginalText() {
        val store = LibraryStore(ApplicationProvider.getApplicationContext())
        val original = "я думаю что нужно зделать небольшой тест"
        val corrected = "Я думаю, что нужно сделать небольшой тест."
        val id = store.saveSharedContent(original, JSONArray())
        store.edit(id) { record ->
            record.put("title", "Проверка редактора")
            val runs = JSONArray().put(JSONObject().put("text", original).put("bold", true))
            val paragraph = JSONObject().put("kind", "PARAGRAPH").put("runs", runs)
            record.put("webPublication", JSONObject().put("readerBlocks", JSONArray().put(paragraph)))
        }
        compose.setContent {
            val entries by store.entries.collectAsState()
            RecoveryTheme {
                RecoveryDetail(entries, id, store, onBack = {}, onEdit = {}, onCollection = {},
                    onDelete = {}, onRetry = {}, onSave = {}, onSend = {})
            }
        }
        compose.onNodeWithText(original).assertIsDisplayed()
        compose.onNodeWithText("Корректура текста").performClick()
        compose.onNodeWithTag("post-proofread-run").performClick()
        compose.waitUntil(15_000) { compose.onAllNodesWithTag("post-proofread-accept").fetchSemanticsNodes().isNotEmpty() }
        check(store.find(id)?.json?.has(POST_PROOFREAD_KEY) == false)
        compose.onNodeWithTag("post-proofread-accept").performScrollTo().performClick()
        compose.waitUntil(15_000) { compose.onAllNodesWithText("Версия автора").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(corrected).assertIsDisplayed()
        compose.onNodeWithText("Версия автора").performClick()
        compose.waitUntil(15_000) { compose.onAllNodesWithText(original).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Исправленная версия").performClick()
        compose.waitUntil(15_000) { compose.onAllNodesWithText(corrected).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(corrected).assertIsDisplayed()
    }
}
