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
class TagsDesignPreviewInteractionTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun tagsOverviewUsesRealDesignPreviewInsteadOfNonCanonicalAllTagsList() {
        composeRule.setContent { InspiraApp() }
        composeRule.onNodeWithContentDescription("Теги").performClick()

        composeRule.onNodeWithText("По тегу #дизайн").assertExists()
        composeRule.onNodeWithText("Все теги").assertDoesNotExist()
        composeRule.onNodeWithText("Рабочее пространство, которое вдохновляет").assertExists()
        composeRule.onNodeWithText("Хороший дизайн — лучшее мышление").assertExists()
        composeRule.onNodeWithText("Эскизы и идеи для новых проектов").assertExists()

        composeRule
            .onNodeWithContentDescription("Все по тегу #дизайн")
            .performScrollTo()
            .performClick()

        composeRule.onNodeWithContentDescription("Назад к тегам").assertIsDisplayed()
    }
}
