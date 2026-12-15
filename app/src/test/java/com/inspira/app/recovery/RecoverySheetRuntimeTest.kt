package com.inspira.app.recovery

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h640dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RecoverySheetRuntimeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun commonSheetAnnouncesHeadingAndDisablesCloseDuringOperation() {
        val busy = mutableStateOf(true)
        var closes = 0
        compose.setContent {
            RecoveryTheme {
                PostActionSheet("Обработка материала", { closes++ }, busy = busy.value) {
                    PostAction("check", "Действие") {}
                }
            }
        }
        compose.onNodeWithText("Обработка материала").assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        val close = compose.onNodeWithContentDescription("Закрыть окно «Обработка материала»")
        close.assertIsNotEnabled()
        compose.runOnIdle { busy.value = false }
        close.assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(1, closes) }
    }
}
