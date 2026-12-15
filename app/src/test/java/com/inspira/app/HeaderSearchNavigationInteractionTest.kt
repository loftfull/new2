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

/** R9: header search affordances must navigate without colliding with bottom-nav semantics. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w384dp-h740dp-xhdpi")
class HeaderSearchNavigationInteractionTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun topicsHeaderSearchOpensSearchDestination() {
        composeRule.setContent { InspiraApp() }

        composeRule.onNodeWithContentDescription("Открыть поиск").performClick()

        composeRule.onNodeWithText("Поиск").assertIsDisplayed()
        composeRule.onNodeWithText("Недавние запросы").assertIsDisplayed()
    }

    @Test
    fun savedHeaderSearchOpensSearchDestination() {
        composeRule.setContent { InspiraApp() }
        composeRule.onNodeWithContentDescription("Сохранённое").performClick()

        composeRule.onNodeWithContentDescription("Открыть поиск").performClick()

        composeRule.onNodeWithText("Поиск").assertIsDisplayed()
        composeRule.onNodeWithText("Недавние запросы").assertIsDisplayed()
    }
}
