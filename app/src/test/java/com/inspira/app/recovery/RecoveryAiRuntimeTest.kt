package com.inspira.app.recovery

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.captureRoboImage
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
        compose.onNodeWithText("GigaChat · GigaChat-2").assertIsDisplayed()
        compose.onNodeWithTag("ai-chat-input").assertIsDisplayed()
        compose.onNodeWithTag("ai-chat").captureRoboImage("recovery-ai-chat.png")

        compose.onNodeWithContentDescription("Настройки AI").performClick()
        compose.onNodeWithText("GigaChat").performClick()
        compose.onNodeWithText("OpenRouter Free").performClick()
        compose.onNodeWithText("openrouter/free").assertIsDisplayed()
        compose.onNodeWithTag("ai-provider-key").assertIsDisplayed()
    }
}
