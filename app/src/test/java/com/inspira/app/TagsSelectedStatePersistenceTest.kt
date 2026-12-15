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
class TagsSelectedStatePersistenceTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun selectedTagSurvivesDetailRoundTrip() {
        composeRule.setContent { InspiraApp() }

        composeRule.onNodeWithContentDescription("Теги").performClick()
        composeRule.onNodeWithContentDescription("Тег: #дизайн").performClick()
        composeRule.onNodeWithText("По тегу #дизайн").assertIsDisplayed()

        composeRule
            .onNodeWithContentDescription("Открыть: Хороший дизайн — лучшее мышление")
            .performScrollTo()
            .performClick()
        composeRule.onNodeWithText("Детали публикации").assertIsDisplayed()

        composeRule.onNodeWithContentDescription("Назад").performClick()
        composeRule.onNodeWithText("По тегу #дизайн").assertIsDisplayed()
    }
}
