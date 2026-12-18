package com.inspira.app.recovery

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h720dp-xhdpi")
class RecoveryAiRuntimeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun defaultsToRussianProviderAndCanOpenFreeProviderSettingsWithoutAKey() {
        compose.setContent { RecoveryTheme { RecoveryAiChat() } }
        compose.onNodeWithText("GigaChat-2").assertIsDisplayed()
        compose.onNodeWithTag("ai-chat-input").assertIsDisplayed()
        compose.onNodeWithTag("ai-chat").captureRoboImage("recovery-ai-chat.png")

        compose.onNodeWithContentDescription("Настройки AI").performClick()
        compose.onNodeWithText("GigaChat").performClick()
        compose.onNodeWithText("OpenRouter Free").performClick()
        compose.onNodeWithText("openrouter/free").assertIsDisplayed()
        compose.onNodeWithTag("ai-provider-console").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("ai-provider-key").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Вставить ключ").performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w320dp-h480dp-xhdpi")
    fun keepsAiSettingsHeaderAndSaveInPlaceAtLargeFontSize() {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                RecoveryTheme { RecoveryAiSettingsSheet(rememberRecoveryAiChatSession()) {} }
            }
        }

        val close = compose.onNodeWithContentDescription("Закрыть настройки AI")
        val save = compose.onNodeWithText("Сохранить")
        val provider = compose.onNodeWithText("GigaChat")
        val initialClose = close.assertIsDisplayed().getUnclippedBoundsInRoot()
        val initialSave = save.assertIsDisplayed().getUnclippedBoundsInRoot()
        val initialProvider = provider.getUnclippedBoundsInRoot()

        compose.onNodeWithText("Проверить подключение").performScrollTo().assertIsDisplayed()

        assertTrue(provider.getUnclippedBoundsInRoot().top < initialProvider.top)
        assertEquals(initialClose, close.assertIsDisplayed().getUnclippedBoundsInRoot())
        assertEquals(initialSave, save.assertIsDisplayed().getUnclippedBoundsInRoot())
        compose.onRoot().captureRoboImage("recovery-ai-settings-large-font.png")
    }
}
