package com.inspira.app

import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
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
class SearchPostCanonicalChromeInteractionTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun firstPostResultShowsCanonicalBookmarkSavedAndOverflowChrome() {
        composeRule.setContent { InspiraApp() }
        composeRule.onNodeWithContentDescription("Поиск").performClick()

        composeRule
            .onNodeWithContentDescription(
                "Закладка результата: Хороший дизайн — лучшее мышление",
                useUnmergedTree = true,
            )
            .assertIsDisplayed()
            .assertWidthIsEqualTo(18.dp)
            .assertHeightIsEqualTo(18.dp)

        composeRule
            .onNodeWithContentDescription(
                "Сохранено в результате: Хороший дизайн — лучшее мышление",
                useUnmergedTree = true,
            )
            .assertIsDisplayed()

        composeRule
            .onNodeWithContentDescription(
                "Меню результата: Хороший дизайн — лучшее мышление",
                useUnmergedTree = true,
            )
            .assertIsDisplayed()
            .assertWidthIsEqualTo(15.dp)
            .assertHeightIsEqualTo(15.dp)
    }
}
