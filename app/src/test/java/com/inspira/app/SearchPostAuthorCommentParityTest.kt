package com.inspira.app

import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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
class SearchPostAuthorCommentParityTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun realSketchesAuthorCommentUsesCanonicalSearchPresentation() {
        composeRule.setContent { InspiraApp() }
        composeRule.onNodeWithContentDescription("Поиск").performClick()

        composeRule
            .onNodeWithContentDescription("Комментарий результата: Эскизы и идеи для новых проектов")
            .performScrollTo()
            .assertIsDisplayed()

        composeRule
            .onNodeWithContentDescription(
                "Иконка комментария результата: Эскизы и идеи для новых проектов",
                useUnmergedTree = true,
            )
            .assertWidthIsEqualTo(9.dp)
            .assertHeightIsEqualTo(9.dp)

        composeRule
            .onNodeWithText(
                "Комментарий автора:\nЛюблю, когда идея сначала на бумаге. Здесь несколько набросков для нового проекта.",
                substring = false,
                useUnmergedTree = true,
            )
            .assertIsDisplayed()
    }
}
