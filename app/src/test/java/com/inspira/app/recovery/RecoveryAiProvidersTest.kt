package com.inspira.app.recovery

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RecoveryAiProvidersTest {
    @Test fun connectionProbeUsesTheSelectedModelWithoutLibraryOrDialogContext() {
        val config = RecoveryAiConfig(RecoveryAiProvider.OpenAi, "custom-model")
        val payload = aiConnectionProbe(config)
        assertEquals("custom-model", payload.getString("model"))
        val messages = payload.getJSONArray("messages")
        assertEquals(1, messages.length())
        assertEquals("user", messages.getJSONObject(0).getString("role"))
        assertEquals(AiProbeQuestion, messages.getJSONObject(0).getString("content"))
        assertTrue(payload.getInt("max_completion_tokens") in 1..64)
        assertFalse(payload.has("max_tokens"))
        assertTrue(aiConnectionProbe(RecoveryAiConfig()).getInt("max_tokens") in 1..64)
    }

    @Test fun customEndpointOnlyAcceptsPublicHttpsShape() {
        assertEquals("chat.example.com", customAiEndpoint("https://chat.example.com/v1/chat/completions")?.host)
        for (address in listOf(
            "http://chat.example.com/v1/chat/completions", "https://chat.example.com:1443/v1/chat/completions",
            "https://chat.example.com", "https:///chat.example.com/v1/chat/completions",
            "https://@chat.example.com/v1/chat/completions", "https://user:pass@chat.example.com/v1/chat/completions",
            "https://chat.example.com/v1/chat/completions?secret=1", "https://chat.example.com/v1#fragment",
            "https://localhost/v1", "https://server.internal/v1", "https://127.0.0.1/v1", "https://[::1]/v1",
        )) assertNull(address, customAiEndpoint(address))
    }

    @Test fun savedCredentialBindingIsProviderAndExactDestinationSpecific() {
        val free = RecoveryAiConfig(RecoveryAiProvider.OpenRouter)
        val sameUrl = RecoveryAiConfig(RecoveryAiProvider.Custom, "openrouter/free", free.endpoint.toString())
        val differentPath = sameUrl.copy(customUrl = "https://openrouter.ai/another/completions")
        assertNotEquals(free.credentialBinding(), sameUrl.credentialBinding())
        assertNotEquals(sameUrl.credentialBinding(), differentPath.credentialBinding())
        assertEquals(sameUrl.credentialBinding(), sameUrl.copy(model = "another").credentialBinding())
        assertTrue(validAiCredential("key_placeholder"))
        assertFalse(validAiCredential("key\r\nAnother: injected"))
    }

    @Test fun freeRouterOnlyAcceptsFreeModelIds() {
        assertNull(RecoveryAiConfig(RecoveryAiProvider.OpenRouter).error)
        assertNull(RecoveryAiConfig(RecoveryAiProvider.OpenRouter, "vendor/model:free").error)
        assertNotNull(RecoveryAiConfig(RecoveryAiProvider.OpenRouter, "vendor/paid").error)
    }

    @Test fun materialIsOnlyEmittedForExplicitCurrentRequest() {
        val config = RecoveryAiConfig()
        val source = RecoveryAiContext("Заголовок", "https://public.example.com/post?access_token=private#selection", "Уникальная цитата")
        val history = listOf(RecoveryAiTurn("Первый вопрос", "Первый ответ", source))
        val without = aiChatPayload(config, "Второй вопрос", history, null).toString()
        assertTrue(without.contains("Первый ответ"))
        assertFalse(without.contains("Уникальная цитата"))
        assertFalse(without.contains("public.example.com"))
        val with = aiChatPayload(config, "Второй вопрос", history, source).toString()
        assertTrue(with.contains("Уникальная цитата"))
        assertTrue(with.contains("public.example.com"))
        assertFalse(with.contains("access_token"))
        assertFalse(with.contains("selection"))
    }

    @Test fun contextLimitsKeepEmojiIntactAndUseNewestWholeTurnsOnly() {
        val context = RecoveryAiContext("Тема", "", "а".repeat(AiSourceLimit - 1) + "😀")
        assertEquals(AiSourceLimit - 1, context.excerpt().length)
        val history = (1..8).map { RecoveryAiTurn("Вопрос №$it", "Ответ №$it") }
        val messages = aiChatPayload(RecoveryAiConfig(), "Последний вопрос", history, null).getJSONArray("messages")
        assertEquals(14, messages.length())
        assertEquals("Вопрос №3", messages.getJSONObject(1).getString("content"))
        assertEquals("Последний вопрос", messages.getJSONObject(13).getString("content"))
    }

    @Test fun apiErrorsAndNonTextPartsCannotCountAsAWorkingConnection() {
        val parts = JSONArray().put(JSONObject().put("text", JSONObject.NULL)).put(JSONObject().put("text", 42))
        assertThrows(RecoveryAiServiceException::class.java) {
            parseAiChatReply(reply(JSONObject().put("content", parts)))
        }
        assertThrows(RecoveryAiServiceException::class.java) {
            parseAiChatReply(reply(JSONObject().put("content", "partial")).put("error", JSONObject()))
        }
    }

    @Test fun payloadUsesProviderSpecificLimitsAndRepliesIgnoreReasoningOnlyContent() {
        val openAi = aiChatPayload(RecoveryAiConfig(RecoveryAiProvider.OpenAi), "Вопрос", emptyList(), null)
        assertTrue(openAi.getInt("max_completion_tokens") > 0)
        assertFalse(openAi.has("max_tokens"))
        val deepSeek = aiChatPayload(RecoveryAiConfig(RecoveryAiProvider.DeepSeek), "Вопрос", emptyList(), null)
        assertEquals("disabled", deepSeek.getJSONObject("thinking").getString("type"))
        assertEquals("Ответ", parseAiChatReply(reply(JSONObject().put("content", " Ответ "))))
        val parts = JSONArray().put(JSONObject().put("text", "Один")).put(JSONObject().put("text", "Два"))
        assertEquals("Один\nДва", parseAiChatReply(reply(JSONObject().put("content", parts))))
        assertThrows(RecoveryAiServiceException::class.java) {
            parseAiChatReply(reply(JSONObject().put("reasoning_content", "Внутренние рассуждения")))
        }
        assertTrue(aiChatHttpError(429).contains("лимит"))
        assertTrue(aiChatHttpError(302).contains("перенаправил"))
    }

    @Test fun partialOrRefusedRepliesNeverCountAsSuccessfulText() {
        for (reason in listOf("length", "tool_calls", "content_filter", "error")) {
            val response = reply(JSONObject().put("content", "partial"))
            response.getJSONArray("choices").getJSONObject(0).put("finish_reason", reason)
            assertThrows(RecoveryAiServiceException::class.java) { parseAiChatReply(response) }
        }
        val reasoning = JSONArray().put(JSONObject().put("type", "reasoning").put("text", "private"))
        assertThrows(RecoveryAiServiceException::class.java) { parseAiChatReply(reply(JSONObject().put("content", reasoning))) }
        assertThrows(RecoveryAiServiceException::class.java) {
            parseAiChatReply(reply(JSONObject().put("content", "reply").put("refusal", "refused")))
        }
    }

    private fun reply(message: JSONObject) = JSONObject().put("choices", JSONArray().put(JSONObject().put("message", message)))
}
