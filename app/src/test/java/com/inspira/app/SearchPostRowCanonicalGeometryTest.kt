package com.inspira.app

import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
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
class SearchPostRowCanonicalGeometryTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun workspaceSearchPostRowMatchesExactSearchMediaHeight() {
        composeRule.setContent { InspiraApp() }
        composeRule.onNodeWithContentDescription("Поиск").performClick()

        composeRule
            .onNodeWithContentDescription("Открыть: Рабочее пространство, которое вдохновляет")
            .performScrollTo()
            .assertHeightIsEqualTo(113.dp)

        composeRule
            .onNodeWithContentDescription("Медиа результата: Рабочее пространство, которое вдохновляет")
            .assertHeightIsEqualTo(113.dp)
    }
}
