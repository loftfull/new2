package com.inspira.app

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.inspira.app.ui.InspiraRoot
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestName
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Production ACTUAL captures for wired Phase-1 destinations.
 *
 * Tags, Search, and Material Detail are captured through InspiraRoot so ACTUAL
 * evidence uses the same production path and explicit typography family shipped
 * by the application. Canonical references remain immutable 768x1480 crops.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w384dp-h740dp-xhdpi")
class CanonicalPhase1RemainingScreensCaptureTest {
    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val testName = TestName()

    private fun currentCaptureTestId(): String =
        "${CanonicalPhase1RemainingScreensCaptureTest::class.java.name}#${testName.methodName}"

    @Test
    fun captureTagsActual() {
        composeRule.setContent { InspiraRoot() }
        composeRule.onNodeWithContentDescription("Теги").performClick()
        composeRule.waitForIdle()
        val identity = CaptureIdentityEvidence.prepare(
            screenId = "tags",
            actualFileName = "tags-library-actual.png",
            captureTestId = currentCaptureTestId(),
        )
        composeRule.onRoot().captureRoboImage("tags-library-actual.png")
        identity.publishIfComplete()
    }

    @Test
    fun captureSearchActual() {
        composeRule.setContent { InspiraRoot() }
        composeRule.onNodeWithContentDescription("Поиск").performClick()
        composeRule.waitForIdle()
        val identity = CaptureIdentityEvidence.prepare(
            screenId = "search",
            actualFileName = "search-results-actual.png",
            captureTestId = currentCaptureTestId(),
        )
        composeRule.onRoot().captureRoboImage("search-results-actual.png")
        identity.publishIfComplete()
    }

    @Test
    fun captureMaterialDetailActual() {
        composeRule.setContent { InspiraRoot() }
        composeRule.onNodeWithContentDescription("Сохранённое").performClick()
        composeRule.onNodeWithContentDescription("Открыть: Рабочее пространство, которое вдохновляет").performClick()
        composeRule.waitForIdle()
        val identity = CaptureIdentityEvidence.prepare(
            screenId = "material-detail",
            actualFileName = "material-detail-actual.png",
            captureTestId = currentCaptureTestId(),
        )
        composeRule.onRoot().captureRoboImage("material-detail-actual.png")
        identity.publishIfComplete()
    }
}
