package com.inspira.app.recovery

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TagPickerDeviceTest {
    @get:Rule val compose = createComposeRule()

    @OptIn(ExperimentalTestApi::class)
    @Test fun choicesAndKeyboardEditsPersistWithoutCreatingDuplicateAliases() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = LibraryStore.get(context, "71953f8d-f8d2-4f03-be63-a81578f70fb5")
        val id = "tag-picker-device"
        if (store.find(id) == null) store.upsert(LibraryEntry(JSONObject().put("id", id)
            .put("title", "Проверка тегов").put("state", "READY").put("tags", JSONArray().put("Маршрут"))))
        else store.setMaterialTags(id, listOf("Маршрут"))
        val aliases = TagAliases(mapOf("prompt" to "Промпты"))
        compose.setContent {
            RecoveryTheme {
                MaterialTagSheet(requireNotNull(store.find(id)), false, {}, listOf("Экспорт", "Промпты"), aliases) { tags ->
                    store.setMaterialTags(id, tags)
                }
            }
        }
        val input = compose.onNodeWithTag("tag-picker-input")
        input.performTextInput("prompt")
        compose.onNodeWithTag("tag-suggestion-Промпты").performScrollTo().performClick()
        input.performTextInput("#ПРОМПТЫ")
        input.performKeyInput { pressKey(Key.Enter) }
        compose.onAllNodesWithContentDescription("Удалить тег Промпты").assertCountEquals(1)
        input.performTextInput("Временный")
        input.performKeyInput { pressKey(Key.Enter) }
        input.performKeyInput { pressKey(Key.Backspace) }
        compose.onNodeWithContentDescription("Удалить тег Временный").assertDoesNotExist()
        compose.onNodeWithContentDescription("Изменить тег Маршрут").performClick()
        input.performTextReplacement("Поездки")
        compose.onNodeWithText("Сохранить теги").performClick()
        compose.runOnIdle { assertEquals(listOf("Поездки", "Промпты"), store.find(id)?.tags) }
    }

    @Test fun filteringUsesCanonicalIdentityWithoutRewritingLegacyLabels() {
        val aliases = TagAliases(mapOf("prompt" to "Промпты"))
        val original = listOf("prompt", "Фото")
        assertEquals(original, applyTagInput(original, "#ПРОМПТЫ", suggestions = listOf("Промпты"), aliases = aliases))
        assertEquals(original, applyTagInput(original, "prompt", editing = "prompt", suggestions = listOf("Промпты"), aliases = aliases))
        assertEquals(listOf("prompt", "Видео"), applyTagInput(original, "Видео", editing = "Фото", aliases = aliases))
        assertEquals(original, applyTagInput(original, "Новый, "+ "я".repeat(81), aliases = aliases))
        assertEquals(original + listOf("Архив", "Дизайн, UI"),
            applyTagInput(original, "Архив, диз", aliases = aliases, picked = "Дизайн, UI"))
        assertEquals(original + "я".repeat(81), applyTagInput(original, "", picked = "я".repeat(81)))
    }
}
