package com.inspira.app

import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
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
class SearchTopicResultCanonicalContentTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun designTopicResultUsesCanonicalGlyphDescriptionAndChevron() {
        composeRule.setContent { InspiraApp() }
        composeRule.onNodeWithContentDescription("Поиск").performClick()

        composeRule
            .onNodeWithContentDescription("Глиф темы: Дизайн")
            .assertWidthIsEqualTo(30.dp)
            .assertHeightIsEqualTo(30.dp)

        composeRule
            .onNodeWithText("Идеи, вдохновение, инструменты и примеры\nхорошего дизайна")
            .assertIsDisplayed()

        composeRule
            .onNodeWithContentDescription("Стрелка темы: Дизайн")
            .assertWidthIsEqualTo(22.dp)
            .assertHeightIsEqualTo(22.dp)
    }
}
