package com.inspira.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.inspira.app.ui.InspiraApp
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** R10: Search topic results act as deterministic query refiners. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w384dp-h740dp-xhdpi")
class SearchTopicRefinementInteractionTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun partialTopicQueryCanBeRefinedByTappingTopicResult() {
        composeRule.setContent { InspiraApp() }
        composeRule.onNodeWithContentDescription("Поиск").performClick()

        val input = composeRule.onNodeWithContentDescription("Поиск по библиотеке")
        input.performTextReplacement("диз")
        composeRule.onNodeWithContentDescription("Искать тему: Дизайн").performClick()

        input.assertTextEquals("дизайн")
        composeRule.onNodeWithText("Хороший дизайн — лучшее мышление").assertIsDisplayed()
    }
}
