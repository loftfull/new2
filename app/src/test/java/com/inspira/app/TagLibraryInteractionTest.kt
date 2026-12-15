package com.inspira.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.inspira.app.domain.SavedMaterial
import com.inspira.app.ui.ProductTagsScreenContent
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w384dp-h740dp-xhdpi")
class TagLibraryInteractionTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun selectingRecipesShowsOnlyRecipeFixturesAndOpensSelectedMaterial() {
        var opened: SavedMaterial? = null
        composeRule.setContent {
            ProductTagsScreenContent(onOpenMaterial = { opened = it })
        }

        composeRule.onNodeWithContentDescription("Тег: #рецепты").performClick()

        composeRule.onNodeWithText("По тегу #рецепты").assertIsDisplayed()
        composeRule.onNodeWithText("Простой рецепт пасты за 15 минут").assertIsDisplayed()
        composeRule.onNodeWithText("Рабочее пространство, которое вдохновляет").assertDoesNotExist()

        composeRule.onNodeWithContentDescription("Открыть: Простой рецепт пасты за 15 минут").performClick()
        assertEquals("pasta", opened?.id?.value)
    }

    @Test
    fun clearingSelectionReturnsToTagOverview() {
        composeRule.setContent {
            ProductTagsScreenContent(onOpenMaterial = {})
        }

        composeRule.onNodeWithContentDescription("Тег: #рецепты").performClick()
        composeRule.onNodeWithContentDescription("Назад к тегам").performClick()

        composeRule.onNodeWithText("Популярные теги").assertIsDisplayed()
        composeRule.onNodeWithText("Кластеры").assertIsDisplayed()
    }
}
