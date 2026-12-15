package com.inspira.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.inspira.app.ui.InspiraApp
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** R11: the visible close affordance on the Instagram save hint must actually dismiss it. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w384dp-h740dp-xhdpi")
class HomeShareBannerInteractionTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun closeAffordanceDismissesShareHintWithoutLeavingTopics() {
        composeRule.setContent { InspiraApp() }

        composeRule.onNodeWithText("Сохранение через Поделиться в Instagram").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Закрыть подсказку сохранения").performClick()

        composeRule.onNodeWithText("Сохранение через Поделиться в Instagram").assertDoesNotExist()
        composeRule.onNodeWithText("Темы").assertIsDisplayed()
        composeRule.onNodeWithText("Сохранённое").assertIsDisplayed()
    }
}
