package com.inspira.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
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
class MaterialDrivenRelatedSectionInteractionTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun realRelatedCardOpensExistingWorkspaceDetailRoute() {
        composeRule.setContent { InspiraApp() }
        composeRule.onNodeWithContentDescription("Поиск").performClick()

        composeRule
            .onNodeWithContentDescription("Открыть: Хороший дизайн — лучшее мышление")
            .performScrollTo()
            .performClick()

        composeRule
            .onNodeWithText("Связанные материалы")
            .performScrollTo()
            .assertIsDisplayed()

        composeRule
            .onNodeWithContentDescription("Связанный материал: Рабочее пространство, которое вдохновляет")
            .performScrollTo()
            .performClick()

        composeRule.onNodeWithTag("detail-hero-media").assertExists()
    }

    @Test
    fun materialDrivenDetailDoesNotAdvertiseUnavailableAllByTopicDestination() {
        composeRule.setContent { InspiraApp() }
        composeRule.onNodeWithContentDescription("Поиск").performClick()

        composeRule
            .onNodeWithContentDescription("Открыть: Хороший дизайн — лучшее мышление")
            .performScrollTo()
            .performClick()

        composeRule
            .onNodeWithText("Связанные материалы")
            .performScrollTo()
            .assertIsDisplayed()

        composeRule.onNodeWithText("Все по теме  →").assertDoesNotExist()
        composeRule
            .onNodeWithContentDescription("Связанный материал: Рабочее пространство, которое вдохновляет")
            .assertExists()
        composeRule
            .onNodeWithContentDescription("Связанный материал: Эскизы и идеи для новых проектов")
            .assertExists()
    }
}
