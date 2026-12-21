package com.inspira.app.recovery

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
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
@Config(sdk = [35], qualifiers = "w360dp-h720dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NoteRevisionReviewTest {
    @get:Rule val compose = createComposeRule()

    @Test fun userCanExcludeAChangeBeforeApplyingTheRest() {
        val original = TextFieldValue("Старое слово и другой текст.")
        val target = original.noteEditTarget()
        var applied = original.text
        compose.setContent {
            RecoveryTheme {
                NoteRevisionReview(target, AnnotatedString("Новое слово и точный текст."), remote = true, onClose = {}) {
                    applied = target.applyReviewedChanges(original, it, 100).text
                }
            }
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("note-review-change-1").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("note-review-change-0").assertIsOn().performClick().assertIsOff()
        compose.onNodeWithTag("note-review-change-1").assertIsOn()
        compose.onNodeWithText("Выбрано 1 из 2").assertExists()
        compose.onNodeWithText("Применить правки").performClick()
        compose.runOnIdle { assertEquals("Старое слово и точный текст.", applied) }
    }
}
