package com.inspira.app.recovery

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "ru-rRU-w320dp-h569dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AiPhotoCancelRuntimeTest {
    @org.junit.Before fun allowOneMockRequest() {
        RecoveryAiSettings(ApplicationProvider.getApplicationContext<android.content.Context>())
            .save(RecoveryAiConfig(RecoveryAiProvider.OpenAi), "", false,
                executionRules = AiExecutionRules(paidDaily = 1, paidMonthly = 1))
    }

    @get:Rule val compose = createComposeRule()

    @Test fun blockedBudgetStopsImageBeforeEvenPassingAManualKeyToTheSender() {
        RecoveryAiSettings(ApplicationProvider.getApplicationContext<android.content.Context>())
            .save(RecoveryAiConfig(RecoveryAiProvider.OpenAi), "", false, executionRules = AiExecutionRules())
        var sent = false
        compose.setContent {
            RecoveryTheme { AiImageSheet(false, {}, onApply = { _, _, _ -> sent = true }, onCancel = {}) }
        }
        compose.onNodeWithTag("ai-photo-prompt").performTextInput("Проверка")
        compose.onNodeWithTag("ai-photo-key").performScrollTo().performTextInput("demo-not-sent")
        compose.onNodeWithTag("ai-photo-send").performScrollTo().performClick()
        compose.onNodeWithText("Платные запросы выключены", substring = true).assertExists()
        compose.runOnIdle { assertEquals(false, sent) }
    }

    @Test fun cancellingKeepsPromptAndOutputSizeForRetry() {
        val busy = mutableStateOf(false)
        var sent: Pair<String, AiPhotoSize>? = null
        var cancelled = 0
        compose.setContent {
            RecoveryTheme {
                AiImageSheet(
                    busy.value, {},
                    onApply = { _, prompt, size -> sent = prompt to size; busy.value = true },
                    onCancel = { cancelled++; busy.value = false },
                )
            }
        }
        val prompt = "Убери шум в правом углу"
        compose.onNodeWithTag("ai-photo-prompt").performTextInput(prompt)
        compose.onNodeWithTag("ai-photo-key").performScrollTo().performTextInput("demo-not-sent")
        compose.onNodeWithText("2:3").performScrollTo().performClick()
        compose.onNodeWithText("1024 × 1536").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("ai-photo-send").performScrollTo().assertIsEnabled().performClick()
        compose.onNodeWithTag("ai-photo-cancel").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(prompt to AiPhotoSize.Portrait, sent)
            assertEquals(1, cancelled)
        }
        compose.onNodeWithTag("ai-photo-prompt").assertTextContains(prompt)
        compose.onNodeWithText("2:3").assertIsSelected()
    }

    @Test fun cancellingEraseKeepsTheBrushMaskAndAllowsRetry() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val photo = File.createTempFile("ai-erase-cancel", ".png", context.cacheDir)
        val bitmap = Bitmap.createBitmap(180, 240, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GRAY) }
        try {
            photo.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally {
            bitmap.recycle()
        }
        try {
            val busy = mutableStateOf(false)
            var sent: ImageEraseMask? = null
            compose.setContent { RecoveryTheme {
                AiEraseSheet(photo, busy.value, {}, onCancel = { busy.value = false }) { _, _, mask ->
                    sent = mask
                    busy.value = true
                }
            } }
            compose.waitUntil(10_000) { compose.onAllNodesWithTag("ai-erase-canvas").fetchSemanticsNodes().isNotEmpty() }
            val canvas = compose.onNodeWithTag("ai-erase-canvas")
            canvas.performScrollTo().performTouchInput {
                swipe(Offset(width * .45f, height * .45f), Offset(width * .60f, height * .53f), durationMillis = 250)
            }
            compose.onNodeWithTag("ai-photo-key").performScrollTo().performTextInput("demo-not-sent")
            compose.onNodeWithTag("ai-erase-apply").performScrollTo().assertIsEnabled().performClick()
            compose.onNodeWithTag("ai-photo-cancel").assertIsDisplayed().performClick()
            canvas.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Мазков: 1"))
            compose.onNodeWithTag("ai-erase-apply").performScrollTo().assertIsEnabled()
            compose.runOnIdle { assertEquals(1, sent?.strokes?.size) }
        } finally {
            photo.delete()
        }
    }
}
