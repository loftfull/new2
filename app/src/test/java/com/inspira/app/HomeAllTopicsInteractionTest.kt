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

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w384dp-h740dp-xhdpi")
class HomeAllTopicsInteractionTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun homeAllTopicsOpensRealTopicBrowseMode() {
        composeRule.setContent { InspiraApp() }

        composeRule.onNodeWithContentDescription("Открыть все темы").performClick()

        composeRule.onNodeWithText("Поиск").assertIsDisplayed()
        composeRule.onNodeWithText("Темы (6)").assertIsDisplayed()
        composeRule.onNodeWithText("AI").assertExists()
        composeRule.onNodeWithText("Маркетинг").assertExists()
        composeRule.onNodeWithText("Дизайн").assertExists()
        composeRule.onNodeWithText("Путешествия").assertExists()
        composeRule.onNodeWithText("Рецепты").assertExists()
        composeRule.onNodeWithText("Финансы").assertExists()
    }
}
