package com.inspira.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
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
class SearchSectionActionsInteractionTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun allTopicsActionSwitchesSearchToTopicsScope() {
        composeRule.setContent { InspiraApp() }
        composeRule.onNodeWithContentDescription("Поиск").performClick()

        composeRule.onNodeWithContentDescription("Все темы").assertIsDisplayed().performClick()

        composeRule.onNodeWithContentDescription("Искать тему: Дизайн").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Результат тега: #дизайн").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Результаты поиска: Посты").assertDoesNotExist()
    }

    @Test
    fun allTagsActionSwitchesSearchToTagsScope() {
        composeRule.setContent { InspiraApp() }
        composeRule.onNodeWithContentDescription("Поиск").performClick()

        composeRule.onNodeWithContentDescription("Все теги").assertIsDisplayed().performClick()

        composeRule.onNodeWithContentDescription("Результат тега: #дизайн").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Искать тему: Дизайн").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Результаты поиска: Посты").assertDoesNotExist()
    }
}
