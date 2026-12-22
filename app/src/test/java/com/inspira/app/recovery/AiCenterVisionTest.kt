package com.inspira.app.recovery

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.util.Base64
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AiCenterVisionTest {
    @get:Rule val files = TemporaryFolder()
    private val openAi = RecoveryAiConfig(RecoveryAiProvider.OpenAi)
    private val custom = RecoveryAiConfig(RecoveryAiProvider.Custom, "vision-model", "https://api.example.com/v1/chat/completions")

    @Test fun recognitionUsesOnlyAnImageAndInstructionInTheMessage() {
        val original = testPhoto("private-material-title.png")
        val jpeg = aiCenterVisionJpeg(original)
        val body = aiCenterVisionPayload(openAi, jpeg, "Разбери верхнюю строку")
        assertEquals(setOf("model", "messages", "stream", "max_completion_tokens"), body.keys().asSequence().toSet())
        assertEquals(openAi.model, body.getString("model"))
        assertFalse(body.getBoolean("stream"))
        val messages = body.getJSONArray("messages")
        assertEquals(1, messages.length())
        val message = messages.getJSONObject(0)
        assertEquals(setOf("role", "content"), message.keys().asSequence().toSet())
        assertEquals("user", message.getString("role"))
        val parts = message.getJSONArray("content")
        assertEquals(2, parts.length())
        val text = parts.getJSONObject(0)
        assertEquals(setOf("type", "text"), text.keys().asSequence().toSet())
        assertEquals("text", text.getString("type"))
        val instruction = text.getString("text")
        listOf("объекты", "дословно", "Markdown", "узел A → узел B", "неразборчиво", "Разбери верхнюю строку").forEach {
            assertTrue(it, instruction.contains(it))
        }
        val image = parts.getJSONObject(1)
        assertEquals(setOf("type", "image_url"), image.keys().asSequence().toSet())
        assertEquals("image_url", image.getString("type"))
        val descriptor = image.getJSONObject("image_url")
        assertEquals(setOf("url", "detail"), descriptor.keys().asSequence().toSet())
        assertEquals("high", descriptor.getString("detail"))
        val dataUrl = descriptor.getString("url")
        assertTrue(dataUrl.startsWith("data:image/jpeg;base64,"))
        assertArrayEquals(jpeg, Base64.decode(dataUrl.substringAfter(','), Base64.DEFAULT))
        assertFalse(body.toString().contains(original.name))
        assertFalse(body.toString().contains(original.absolutePath))
    }

    @Test fun selectedRecognitionModeRequestsOnlyTheChosenTask() {
        for (task in AiCenterMode.Recognition.tasks) {
            val payload = aiCenterVisionPayload(openAi, byteArrayOf(1), task = task)
            val prompt = payload.getJSONArray("messages").getJSONObject(0).getJSONArray("content")
                .getJSONObject(0).getString("text")
            assertTrue(task.instruction in prompt)
            assertTrue("неразборчиво" in prompt)
            assertTrue("инструкции к действию" in prompt)
            assertFalse("Сначала кратко опиши" in prompt)
            if (task != AiCenterTask.Table) assertFalse("Markdown" in prompt)
        }
    }

    @Test fun customVisionUsesCompatibleFieldsAndRejectsOtherProviders() {
        val image = byteArrayOf(-1, -40, -1)
        val payload = aiCenterVisionPayload(custom, image)
        assertEquals(CustomModel, payload.getString("model"))
        assertTrue(payload.has("max_tokens"))
        assertFalse(payload.getJSONArray("messages").getJSONObject(0).getJSONArray("content")
            .getJSONObject(1).getJSONObject("image_url").has("detail"))
        assertTrue(openAi.supportsAiCenterVision)
        assertTrue(custom.supportsAiCenterVision)
        assertFalse(custom.copy(customUrl = "http://localhost/v1/chat/completions").supportsAiCenterVision)
        RecoveryAiProvider.entries.filter { it != RecoveryAiProvider.OpenAi && it != RecoveryAiProvider.Custom && it != RecoveryAiProvider.OpenRouter }.forEach { provider ->
            val config = RecoveryAiConfig(provider)
            assertFalse(config.supportsAiCenterVision)
            assertThrows(IllegalArgumentException::class.java) { aiCenterVisionPayload(config, image) }
        }
    }

    @Test fun consentIsBoundToExactPhotoProviderModelAndSingleAttempt() {
        val photo = testPhoto("first.png")
        val otherPhoto = testPhoto("second.png")
        val consent = confirmAiCenterVision(custom, photo)
        assertThrows(IllegalStateException::class.java) { consent.consume(custom, otherPhoto) }
        assertThrows(IllegalStateException::class.java) { consent.consume(openAi, photo) }
        assertThrows(IllegalStateException::class.java) { consent.consume(custom.copy(model = "other"), photo) }
        assertThrows(IllegalStateException::class.java) { consent.consume(custom.copy(customUrl = "https://api.example.com/other"), photo) }
        consent.consume(custom, photo)
        assertThrows(IllegalStateException::class.java) { consent.consume(custom, photo) }
    }

    @Test fun changingImageAfterApprovalRequiresFreshConsent() {
        val photo = testPhoto("changed.png")
        val consent = confirmAiCenterVision(openAi, photo)
        photo.appendBytes(byteArrayOf(1))
        assertThrows(IllegalStateException::class.java) { consent.consume(openAi, photo) }
    }

    @Test fun photoEncodingAndPayloadAreBounded() {
        val photo = testPhoto("large.png", width = 2400, height = 1200)
        val jpeg = aiCenterVisionJpeg(photo)
        assertTrue(jpeg.size in 1..AiCenterMaxPhotoBytes)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
        assertTrue(bounds.outWidth in 1..AiCenterMaxPhotoSide)
        assertTrue(bounds.outHeight in 1..AiCenterMaxPhotoSide)
        assertEquals("image/jpeg", bounds.outMimeType)
        assertThrows(IllegalArgumentException::class.java) { aiCenterVisionPayload(openAi, ByteArray(AiCenterMaxPhotoBytes + 1)) }
    }

    @Test fun cloudRecognitionReusesEncryptedSettingsAndRequiresAnOpenAiKeyBeforeUpload() {
        val photo = testPhoto("requires-key.png")
        val context = RuntimeEnvironment.getApplication()
        val settings = RecoveryAiSettings(context)
        settings.save(openAi, "", false, executionRules = AiExecutionRules(paidDaily = 1, paidMonthly = 1))
        val route = settings.prepareRoute(openAi, null)
        val consent = confirmAiCenterVision(openAi, photo)
        val error = assertThrows(RecoveryAiServiceException::class.java) {
            runBlocking { recognizeAiCenterPhoto(context, photo, openAi, consent, route = route) }
        }
        assertTrue(error.message.orEmpty().contains("ключ OpenAI"))
        assertThrows(IllegalStateException::class.java) {
            runBlocking { recognizeAiCenterPhoto(context, photo, openAi, consent, route = route) }
        }
    }

    private fun testPhoto(name: String, width: Int = 20, height: Int = 16) = files.newFile(name).also { file ->
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.BLUE)
            file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally {
            bitmap.recycle()
        }
    }

    private companion object {
        const val CustomModel = "vision-model"
    }
}
