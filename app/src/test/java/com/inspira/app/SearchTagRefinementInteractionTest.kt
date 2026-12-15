package com.inspira.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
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

/** R11: visible material tags refine the existing deterministic local search. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w384dp-h740dp-xhdpi")
class SearchTagRefinementInteractionTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun materialTagCanRefineCurrentSearchQuery() {
        composeRule.setContent { InspiraApp() }
        composeRule.onNodeWithContentDescription("Поиск").performClick()

        val input = composeRule.onNodeWithContentDescription("Поиск по библиотеке")
        composeRule.onNodeWithContentDescription("Искать тег: #интерьер").performClick()

        input.assertTextEquals("интерьер")
        composeRule.onNodeWithText("Рабочее пространство, которое вдохновляет").assertIsDisplayed()
    }
}
