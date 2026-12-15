package com.inspira.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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
class TagsOverviewModeStatePersistenceTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun allTagsModeSurvivesTagResultsAndDetailRoundTrip() {
        composeRule.setContent { InspiraApp() }

        composeRule.onNodeWithContentDescription("Теги").performClick()
        composeRule.onNodeWithContentDescription("Открыть все теги").performClick()
        composeRule.onNodeWithText("Все теги").assertIsDisplayed()

        composeRule
            .onNodeWithContentDescription("Тег: #еда")
            .performScrollTo()
            .performClick()
        composeRule.onNodeWithText("По тегу #еда").assertIsDisplayed()

        composeRule
            .onNodeWithContentDescription("Открыть: Простой рецепт пасты за 15 минут")
            .performScrollTo()
            .performClick()
        composeRule.onNodeWithText("Детали публикации").assertIsDisplayed()

        composeRule.onNodeWithContentDescription("Назад").performClick()
        composeRule.onNodeWithText("По тегу #еда").assertIsDisplayed()

        composeRule.onNodeWithContentDescription("Назад к тегам").performClick()
        composeRule.onNodeWithText("Все теги").assertIsDisplayed()
        composeRule
            .onNodeWithContentDescription("Тег: #еда")
            .performScrollTo()
            .assertIsDisplayed()
    }
}
