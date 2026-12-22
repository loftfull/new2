package com.inspira.app.recovery

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk=[35],qualifiers="ru-rRU-w320dp-h569dp-xhdpi")
class AiEraseRuntimeTest {
    @org.junit.Before fun allowOneMockRequest() {
        RecoveryAiSettings(ApplicationProvider.getApplicationContext<android.content.Context>())
            .save(RecoveryAiConfig(RecoveryAiProvider.OpenAi), "", false,
                executionRules = AiExecutionRules(paidDaily = 1, paidMonthly = 1))
    }

    @get:Rule val compose=createComposeRule()

    @Test fun fingerMaskSupportsUndoClearAndOptionalInstructionWithoutCallingTheApi() {
        val context=ApplicationProvider.getApplicationContext<android.content.Context>()
        val source=File.createTempFile("erase-ui-source", ".png",context.cacheDir)
        val bitmap=Bitmap.createBitmap(160,240,Bitmap.Config.ARGB_8888).apply {eraseColor(Color.rgb(44,113,160))}
        try {
            source.outputStream().use {bitmap.compress(Bitmap.CompressFormat.PNG,100,it)}
            var sent: Triple<String,String,ImageEraseMask>?=null
            compose.setContent {AiEraseSheet(source, false, {}, onApply = { key, prompt, mask -> sent = Triple(key, prompt, mask) })}
            compose.waitUntil(10_000){compose.onAllNodesWithTag("ai-erase-canvas").fetchSemanticsNodes().isNotEmpty()}
            val canvas=compose.onNodeWithTag("ai-erase-canvas")
            compose.onNodeWithTag("ai-erase-apply").performScrollTo().assertIsNotEnabled()
            fun paint() {
                canvas.performScrollTo().performTouchInput {
                    swipe(Offset(width*.45f,height*.45f),Offset(width*.60f,height*.53f),durationMillis=250)
                }
                canvas.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,"Мазков: 1"))
            }
            paint()
            compose.onNodeWithText("Отменить мазок").performScrollTo().performClick()
            canvas.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,"Мазков: 0"))
            paint()
            compose.onNodeWithText("Очистить").performScrollTo().performClick()
            canvas.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,"Мазков: 0"))
            paint()
            canvas.captureRoboImage("recovery-ai-erase-mask.png")
            compose.onNode(hasSetTextAction() and hasText("Ключ OpenAI API")).performScrollTo().performTextInput("sk-test-not-transmitted")
            compose.onNodeWithTag("ai-erase-apply").performScrollTo().assertIsEnabled().performClick()
            compose.runOnIdle {
                val request=requireNotNull(sent)
                assertEquals("sk-test-not-transmitted",request.first)
                assertEquals("",request.second)
                assertEquals(1,request.third.strokes.size)
                assertTrue(request.third.pointCount>=2)
                assertTrue(source.isFile)
            }
        } finally {bitmap.recycle();source.delete()}
    }

    @Test fun colorTapThenSubtractBrushReachesTheRequestWithoutCallingTheApi() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val source = File.createTempFile("erase-color-source", ".png", context.cacheDir)
        val photo = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888)
        try {
            val pixels = IntArray(120 * 120) { index ->
                if (index % 120 in 35..84 && index / 120 in 35..84) Color.RED else Color.BLUE
            }
            photo.setPixels(pixels, 0, 120, 0, 0, 120, 120)
            source.outputStream().use { photo.compress(Bitmap.CompressFormat.PNG, 100, it) }
            var sent: ImageEraseMask? = null
            compose.setContent { AiEraseSheet(source, false, {}, onApply = { _, _, selection -> sent = selection }) }
            compose.waitUntil(10_000) { compose.onAllNodesWithTag("ai-erase-canvas").fetchSemanticsNodes().isNotEmpty() }

            val canvas = compose.onNodeWithTag("ai-erase-canvas")
            compose.onNodeWithText("По цвету").performScrollTo().performClick()
            canvas.performScrollTo().performTouchInput { click(center) }
            val selected = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Участок выбран. Мазков: 0")
            compose.waitUntil(10_000) { compose.onAllNodes(selected).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Уточнить край").performScrollTo().performClick()
            canvas.performScrollTo().performTouchInput { click(center) }
            canvas.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Участок выбран. Мазков: 1"))

            compose.onNode(hasSetTextAction() and hasText("Ключ OpenAI API")).performScrollTo().performTextInput("sk-test-not-transmitted")
            val send = compose.onNodeWithTag("ai-erase-apply").performScrollTo()
            compose.waitUntil(10_000) { !send.fetchSemanticsNode().config.contains(SemanticsProperties.Disabled) }
            send.performClick()
            compose.runOnIdle {
                val mask = renderEraseMask(requireNotNull(sent), 120, 120)
                try {
                    assertEquals(255, Color.alpha(mask.getPixel(60, 60)))
                    assertEquals(0, Color.alpha(mask.getPixel(43, 43)))
                    assertEquals(255, Color.alpha(mask.getPixel(10, 10)))
                } finally { mask.recycle() }
            }
        } finally { photo.recycle(); source.delete() }
    }
}
