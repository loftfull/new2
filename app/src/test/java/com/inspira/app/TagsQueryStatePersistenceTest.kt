package com.inspira.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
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
class TagsQueryStatePersistenceTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun tagSearchQuerySurvivesTagResultsAndDetailRoundTrip() {
        composeRule.setContent { InspiraApp() }

        composeRule.onNodeWithContentDescription("Теги").performClick()
        composeRule.onNodeWithContentDescription("Поиск по тегам").performTextInput("путеш")
        composeRule.onNodeWithContentDescription("Тег: #путешествия").performClick()
        composeRule.onNodeWithText("По тегу #путешествия").assertIsDisplayed()

        composeRule
            .onNodeWithContentDescription("Открыть: Горы учат видеть главное")
            .performScrollTo()
            .performClick()
        composeRule.onNodeWithText("Детали публикации").assertIsDisplayed()

        composeRule.onNodeWithContentDescription("Назад").performClick()
        composeRule.onNodeWithText("По тегу #путешествия").assertIsDisplayed()

        composeRule.onNodeWithContentDescription("Назад к тегам").performClick()
        composeRule
            .onNodeWithContentDescription("Поиск по тегам")
            .assertTextEquals("путеш")
        composeRule.onNodeWithText("#путешествия").assertIsDisplayed()
    }
}
