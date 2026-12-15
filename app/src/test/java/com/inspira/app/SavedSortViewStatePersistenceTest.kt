package com.inspira.app

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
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
class SavedSortViewStatePersistenceTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun savedSortAndViewSurviveDetailRoundTrip() {
        composeRule.setContent { InspiraApp() }

        composeRule.onNodeWithContentDescription("Сохранённое").performClick()
        composeRule.onNodeWithContentDescription("Сортировка: Сначала новое").performClick()
        composeRule.onNodeWithContentDescription("Вид: Список").performClick()

        composeRule.onNodeWithContentDescription("Сортировка: Сначала старое").assertExists()
        composeRule.onNodeWithContentDescription("Материалы: Список").assertExists()

        composeRule
            .onNodeWithContentDescription("Открыть: Простой рецепт пасты за 15 минут")
            .performClick()
        composeRule.onNodeWithContentDescription("Назад").performClick()

        composeRule.onNodeWithContentDescription("Сортировка: Сначала старое").assertExists()
        composeRule.onNodeWithContentDescription("Материалы: Список").assertExists()
    }
}
