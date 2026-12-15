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
class SearchScopeStatePersistenceTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun selectedSearchScopeSurvivesDetailRoundTrip() {
        composeRule.setContent { InspiraApp() }

        composeRule.onNodeWithContentDescription("Поиск").performClick()
        composeRule.onNodeWithContentDescription("Фильтр поиска: Посты").performClick()
        composeRule.onNodeWithText("Дизайн").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Результат тега: #дизайн").assertDoesNotExist()
        composeRule.onNodeWithText("Хороший дизайн — лучшее мышление").assertIsDisplayed()

        composeRule
            .onNodeWithContentDescription("Открыть: Хороший дизайн — лучшее мышление")
            .performScrollTo()
            .performClick()
        composeRule.onNodeWithContentDescription("Назад").performClick()

        composeRule.onNodeWithText("Хороший дизайн — лучшее мышление").assertIsDisplayed()
        composeRule.onNodeWithText("Дизайн").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Результат тега: #дизайн").assertDoesNotExist()
    }
}
