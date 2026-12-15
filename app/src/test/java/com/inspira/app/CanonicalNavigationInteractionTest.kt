package com.inspira.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.inspira.app.ui.InspiraApp
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Protects the accepted four-tab architecture and real Phase-1 navigation flows. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w384dp-h740dp-xhdpi")
class CanonicalNavigationInteractionTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun canonicalBottomDestinationsAndMaterialDetailAreInteractive() {
        composeRule.setContent { InspiraApp() }

        composeRule.onNodeWithContentDescription("Сохранённое").performClick()
        composeRule.onNodeWithText("Сохранённое").assertIsDisplayed()
        composeRule.onNodeWithText("Все").assertIsDisplayed()
        composeRule.onNodeWithText("Найдено 24 материала").assertIsDisplayed()
        composeRule.onNodeWithText("Простой рецепт пасты за 15 минут").assertExists()

        composeRule.onNodeWithContentDescription("Открыть: Рабочее пространство, которое вдохновляет").performClick()
        composeRule.onNodeWithText("Детали публикации").assertIsDisplayed()
        composeRule.onNodeWithText("Комментарий автора").assertIsDisplayed()
        composeRule.onNodeWithText("Связанные материалы").assertExists()
        composeRule.onNodeWithContentDescription("Назад").performClick()
        composeRule.onNodeWithText("Сохранённое").assertIsDisplayed()
        composeRule.onNodeWithText("Найдено 24 материала").assertIsDisplayed()

        composeRule.onNodeWithContentDescription("Теги").performClick()
        composeRule.onNodeWithText("Теги").assertIsDisplayed()
        composeRule.onNodeWithText("Популярные теги").assertIsDisplayed()
        composeRule.onNodeWithText("Кластеры").assertIsDisplayed()
        composeRule.onNodeWithText("По тегу #дизайн").assertExists()

        composeRule.onNodeWithContentDescription("Поиск").performClick()
        composeRule.onNodeWithText("Поиск").assertIsDisplayed()
        composeRule.onNodeWithText("Недавние запросы").assertIsDisplayed()
        composeRule.onNodeWithText("Темы (1)").assertExists()
        composeRule.onNodeWithText("Посты (4)").assertExists()

        composeRule.onNodeWithContentDescription("Темы").performClick()
        composeRule.onNodeWithText("Библиотека знаний").assertIsDisplayed()
    }

    @Test
    fun nonWorkspaceSavedMaterialOpensItsOwnDetail() {
        composeRule.setContent { InspiraApp() }

        composeRule.onNodeWithContentDescription("Сохранённое").performClick()
        composeRule.onNodeWithContentDescription("Открыть: Простой рецепт пасты за 15 минут").performClick()

        composeRule.onNodeWithText("Простой рецепт пасты за 15 минут").assertIsDisplayed()
        composeRule.onNodeWithText("Видео").assertIsDisplayed()
        composeRule.onNodeWithText("#рецепты").assertIsDisplayed()

        composeRule.onNodeWithContentDescription("Назад").performClick()
        composeRule.onNodeWithText("Найдено 24 материала").assertIsDisplayed()
    }

    @Test
    fun homeMaterialOpensItsOwnDetail() {
        composeRule.setContent { InspiraApp() }

        composeRule.onNodeWithContentDescription("Открыть: Хороший дизайн — лучшее мышление").performClick()

        composeRule.onNodeWithText("Хороший дизайн — лучшее мышление").assertIsDisplayed()
        composeRule.onNodeWithText("Фото").assertIsDisplayed()
        composeRule.onNodeWithText("#цитаты").assertIsDisplayed()
    }

    @Test
    fun materialDetailDeclaresSystemBackHandler() {
        val source = File("src/main/java/com/inspira/app/ui/InspiraApp.kt").readText()

        assertTrue(source.contains("BackHandler(enabled = selectedMaterial != null)"))
        assertTrue(source.contains("selectedMaterial = null"))
    }
}
