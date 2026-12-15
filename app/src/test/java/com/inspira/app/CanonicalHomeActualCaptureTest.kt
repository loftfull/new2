package com.inspira.app

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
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
 * Captures deterministic ACTUAL evidence for the canonical Home screen.
 *
 * The locked 384dp x 740dp @ xhdpi profile produces 768 x 1480 pixels,
 * exactly matching design/reference/measurement/topics-home.json. This is
 * deliberately not a golden-recording test: the accepted immutable source
 * remains the only visual source of truth.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w384dp-h740dp-xhdpi")
class CanonicalHomeActualCaptureTest {
    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val testName = TestName()

    @Test
    fun captureCanonicalHomeActual() {
        composeRule.setContent { InspiraRoot() }
        composeRule.waitForIdle()
        val identity = CaptureIdentityEvidence.prepare(
            screenId = "topics",
            actualFileName = "topics-home-actual.png",
            captureTestId = "${CanonicalHomeActualCaptureTest::class.java.name}#${testName.methodName}",
        )
        composeRule.onRoot().captureRoboImage("topics-home-actual.png")
        identity.publishIfComplete()
    }
}
