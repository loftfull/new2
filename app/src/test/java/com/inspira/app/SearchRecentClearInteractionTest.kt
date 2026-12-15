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
class SearchRecentClearInteractionTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun canonicalClearAllRemovesRecentQueriesForCurrentSession() {
        composeRule.setContent { InspiraApp() }
        composeRule.onNodeWithContentDescription("Поиск").performClick()

        composeRule.onNodeWithText("Очистить все").assertIsDisplayed()
        composeRule.onNodeWithText("маркетинг").assertIsDisplayed()
        composeRule.onNodeWithText("кофе").assertIsDisplayed()
        composeRule.onNodeWithText("путешествия").assertIsDisplayed()

        composeRule.onNodeWithText("Очистить все").performClick()

        composeRule.onNodeWithText("маркетинг").assertDoesNotExist()
        composeRule.onNodeWithText("кофе").assertDoesNotExist()
        composeRule.onNodeWithText("путешествия").assertDoesNotExist()
        composeRule.onNodeWithText("Недавние запросы").assertIsDisplayed()
    }
}
