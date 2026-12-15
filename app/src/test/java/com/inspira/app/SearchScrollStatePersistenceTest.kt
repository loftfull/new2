package com.inspira.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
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
class SearchScrollStatePersistenceTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun searchScrollPositionSurvivesDetailRoundTrip() {
        composeRule.setContent { InspiraApp() }

        composeRule.onNodeWithContentDescription("Поиск").performClick()
        composeRule.onNodeWithContentDescription("Поиск по библиотеке").performTextClearance()
        composeRule.onNodeWithContentDescription("Поиск по библиотеке").performTextInput("а")

        composeRule
            .onNodeWithContentDescription("Открыть: Простой рецепт пасты за 15 минут")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.onNodeWithText("Детали публикации").assertIsDisplayed()

        composeRule.onNodeWithContentDescription("Назад").performClick()

        composeRule
            .onNodeWithContentDescription("Открыть: Простой рецепт пасты за 15 минут")
            .assertIsDisplayed()
        composeRule.onNodeWithText("Недавние запросы").assertIsNotDisplayed()
    }
}
