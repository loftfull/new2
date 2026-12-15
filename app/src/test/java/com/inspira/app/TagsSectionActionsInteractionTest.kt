package com.inspira.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.inspira.app.ui.ProductTagsScreenContent
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w384dp-h740dp-xhdpi")
class TagsSectionActionsInteractionTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun allTagsActionOpensRealLocalTagIndexAndBackReturnsOverview() {
        composeRule.setContent {
            ProductTagsScreenContent(onOpenMaterial = {})
        }

        composeRule.onNodeWithContentDescription("Открыть все теги").performClick()
        composeRule.onNodeWithText("Все теги").assertIsDisplayed()
        composeRule
            .onNodeWithContentDescription("Тег: #еда")
            .performScrollTo()
            .assertIsDisplayed()

        composeRule.onNodeWithContentDescription("Назад к обзору тегов").performClick()
        composeRule.onNodeWithText("Популярные теги").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Открыть все теги").assertIsDisplayed()
    }

    @Test
    fun allClustersActionOpensCanonicalClusterListAndClusterRemainsActionable() {
        composeRule.setContent {
            ProductTagsScreenContent(onOpenMaterial = {})
        }

        composeRule.onNodeWithContentDescription("Открыть все кластеры").performClick()
        composeRule.onNodeWithText("Все кластеры").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Кластер: Кофе и ритуалы").performClick()

        composeRule.onNodeWithText("По тегу #лайфстайл").assertIsDisplayed()
    }
}
