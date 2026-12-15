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

/** R14: canonical Home topic cards route into the existing local Search flow. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w384dp-h740dp-xhdpi")
class HomeTopicSearchInteractionTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun travelTopicOpensSearchSeededBySelectedTopic() {
        composeRule.setContent { InspiraApp() }

        composeRule.onNodeWithContentDescription("Искать тему: Путешествия").performClick()

        composeRule.onNodeWithText("Поиск").assertIsDisplayed()
        composeRule.onNodeWithText("Горы учат видеть главное").assertIsDisplayed()
        composeRule.onNodeWithText("Хороший дизайн — лучшее мышление").assertDoesNotExist()
    }
}
