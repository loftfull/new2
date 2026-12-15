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
class SavedFilterStatePersistenceTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun selectedSavedFilterSurvivesDetailRoundTrip() {
        composeRule.setContent { InspiraApp() }

        composeRule.onNodeWithContentDescription("Сохранённое").performClick()
        composeRule.onNodeWithContentDescription("Фильтр: Видео").performClick()
        composeRule.onNodeWithText("Найдено 2 материала").assertIsDisplayed()

        composeRule
            .onNodeWithContentDescription("Открыть: Простой рецепт пасты за 15 минут")
            .performClick()
        composeRule.onNodeWithText("Простой рецепт пасты за 15 минут").assertIsDisplayed()

        composeRule.onNodeWithContentDescription("Назад").performClick()
        composeRule.onNodeWithText("Найдено 2 материала").assertIsDisplayed()
    }
}
