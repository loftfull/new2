package com.inspira.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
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
class ProductSearchInteractionTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun editableQueryFiltersMaterialsByTitle() {
        composeRule.setContent { InspiraApp() }
        composeRule.onNodeWithContentDescription("Поиск").performClick()

        val field = composeRule.onNodeWithContentDescription("Поиск по библиотеке")
        field.performTextClearance()
        field.performTextInput("паста")

        composeRule.onNodeWithText("Простой рецепт пасты за 15 минут").assertIsDisplayed()
        composeRule.onNodeWithText("Хороший дизайн — лучшее мышление").assertDoesNotExist()
    }

    @Test
    fun tagQueryFindsMaterial() {
        composeRule.setContent { InspiraApp() }
        composeRule.onNodeWithContentDescription("Поиск").performClick()

        val field = composeRule.onNodeWithContentDescription("Поиск по библиотеке")
        field.performTextClearance()
        field.performTextInput("рецепты")

        composeRule.onNodeWithText("Простой рецепт пасты за 15 минут").assertIsDisplayed()
    }

    @Test
    fun queryCanReturnTopicAndMaterials() {
        composeRule.setContent { InspiraApp() }
        composeRule.onNodeWithContentDescription("Поиск").performClick()

        val field = composeRule.onNodeWithContentDescription("Поиск по библиотеке")
        field.performTextClearance()
        field.performTextInput("дизайн")

        composeRule.onNodeWithText("Дизайн").assertIsDisplayed()
        composeRule.onNodeWithText("Хороший дизайн — лучшее мышление").assertIsDisplayed()
    }

    @Test
    fun blankQueryShowsNeutralPromptInsteadOfNoResults() {
        composeRule.setContent { InspiraApp() }
        composeRule.onNodeWithContentDescription("Поиск").performClick()

        val field = composeRule.onNodeWithContentDescription("Поиск по библиотеке")
        field.performTextClearance()

        composeRule.onNodeWithText("Введите название, тему или тег").assertIsDisplayed()
        composeRule.onNodeWithText("Ничего не найдено").assertDoesNotExist()
        composeRule.onNodeWithText("Простой рецепт пасты за 15 минут").assertDoesNotExist()
    }

    @Test
    fun noResultQueryShowsExplicitEmptyState() {
        composeRule.setContent { InspiraApp() }
        composeRule.onNodeWithContentDescription("Поиск").performClick()

        val field = composeRule.onNodeWithContentDescription("Поиск по библиотеке")
        field.performTextClearance()
        field.performTextInput("zzzz-no-match")

        composeRule.onNodeWithText("Ничего не найдено").assertIsDisplayed()
    }

    @Test
    fun searchResultOpensSelectedMaterialDetail() {
        composeRule.setContent { InspiraApp() }
        composeRule.onNodeWithContentDescription("Поиск").performClick()

        val field = composeRule.onNodeWithContentDescription("Поиск по библиотеке")
        field.performTextClearance()
        field.performTextInput("паста")

        composeRule.onNodeWithContentDescription("Открыть: Простой рецепт пасты за 15 минут").performClick()

        composeRule.onNodeWithText("Детали публикации").assertIsDisplayed()
        composeRule.onNodeWithText("Простой рецепт пасты за 15 минут").assertIsDisplayed()
        composeRule.onNodeWithText("Видео").assertIsDisplayed()
        composeRule.onNodeWithText("#рецепты").assertIsDisplayed()
    }
}
