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
 * Captures deterministic ACTUAL evidence for the accepted `Сохранённое` screen.
 *
 * The 384dp x 740dp @ xhdpi profile is locked to the 768x1480 app-owned crop in
 * design/reference/measurement/saved-grid.json. This file is ACTUAL evidence only;
 * it must never become a replacement golden for the immutable accepted reference.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w384dp-h740dp-xhdpi")
class CanonicalSavedActualCaptureTest {
    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val testName = TestName()

    @Test
    fun captureCanonicalSavedActual() {
        composeRule.setContent { InspiraRoot() }
        composeRule.onNodeWithContentDescription("Сохранённое").performClick()
        composeRule.waitForIdle()
        val identity = CaptureIdentityEvidence.prepare(
            screenId = "saved",
            actualFileName = "saved-grid-actual.png",
            captureTestId = "${CanonicalSavedActualCaptureTest::class.java.name}#${testName.methodName}",
        )
        composeRule.onRoot().captureRoboImage("saved-grid-actual.png")
        identity.publishIfComplete()
    }
}
