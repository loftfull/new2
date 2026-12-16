package com.inspira.app.recovery

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RecoveryChatComposerDeviceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun mentionCanAttachRealMaterialAndEmojiPreservesTheDraft() {
        val android = InstrumentationRegistry.getInstrumentation().targetContext
        val settings = RecoveryAiSettings(android)
        val session = RecoveryAiChatSession(settings, RecoveryAiClient(android), CoroutineScope(Dispatchers.Main))
        val entry = LibraryEntry(JSONObject().put("id", "composer-proof").put("title", "Дизайн каталога")
            .put("sourceUrl", "https://example.org/design").put("recoveryReadingText", "Сохранённое содержание"))
        val material = RecoveryAiContext("Открытый материал", "https://example.org/current", "Цитата библиотеки")
        compose.setContent { RecoveryTheme { RecoveryAiChat(context = material, session = session, entries = listOf(entry)) } }
        val input = compose.onNodeWithTag("ai-chat-input")
        input.performTextInput("Проверь ")
        compose.onNodeWithContentDescription("Вставить эмодзи").performClick()
        compose.onNodeWithText("✨").performClick()
        input.assertTextContains("Проверь ✨", substring = true)
        compose.onNodeWithContentDescription("Упомянуть материал").performClick()
        compose.onNodeWithTag("ai-chat-mention-results").assertExists()
        compose.onNodeWithText("Дизайн каталога").performClick()
        compose.onNodeWithTag("ai-chat-attachment").assertIsDisplayed()
        input.assertTextContains("Проверь ✨ ", substring = true)
        compose.onNodeWithContentDescription("Удалить вложение").performClick()
        compose.onNodeWithTag("ai-chat-attachment").assertDoesNotExist()
        compose.onNodeWithContentDescription("Добавить вложение").performClick()
        compose.onNodeWithText("Открытый материал").performClick()
        compose.onNodeWithTag("ai-chat-attachment").assertIsDisplayed()
        compose.onNodeWithTag("ai-chat-send").performClick()
        compose.onNodeWithTag("ai-provider-key").assertIsDisplayed()
        compose.onNodeWithContentDescription("Закрыть настройки AI").performClick()
        val original = session.config
        try {
            runBlocking(Dispatchers.Main) {
                session.save(RecoveryAiConfig(RecoveryAiProvider.Custom, "test-model", "https://example.org/v1/chat/completions"), "", false)
            }
            compose.onNodeWithTag("ai-chat-send").performClick()
            compose.onNodeWithText("Цитата библиотеки", substring = true).assertExists()
            compose.onNodeWithTag("ai-chat-send-confirm").assertExists()
            compose.onNodeWithText("Отмена").performClick()
            input.assertTextContains("Проверь ✨", substring = true)
            compose.onNodeWithTag("ai-chat-attachment").assertIsDisplayed()
        } finally {
            runBlocking(Dispatchers.Main) { session.save(original, "", false) }
        }
    }

    @Test fun imagePayloadIsScopedToCurrentRequest() {
        val config = RecoveryAiConfig(RecoveryAiProvider.OpenAi)
        val source = RecoveryAiContext("Название", "https://example.org/source?token=secret", "Цитата")
        val previous = RecoveryAiTurn("Первый вопрос", "Первый ответ", source, "private-old.jpg")
        val photo = byteArrayOf(1, 2, 3)
        val payload = aiChatPayload(config, "Вопрос", listOf(previous), null, photo)
        val request = payload.toString()
        val messages = payload.getJSONArray("messages")
        val parts = messages.getJSONObject(messages.length() - 1).getJSONArray("content")
        assertEquals("data:image/jpeg;base64,AQID", parts.getJSONObject(1).getJSONObject("image_url").getString("url"))
        assertTrue("Первый ответ" in request)
        assertFalse("private-old.jpg" in request)
        assertFalse("Цитата" in request)
        assertFalse("token=secret" in request)
        assertFalse("data:image" in aiChatPayload(config, "Дальше", listOf(previous), null).toString())
    }
}
