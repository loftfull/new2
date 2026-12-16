package com.inspira.app.recovery

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "ru-rRU-w320dp-h569dp-xhdpi")
class RecoveryMediaControls041Test {
    @get:Rule val compose = createComposeRule()

    @Test fun inlineVideoShowsToolsOnlyOnTapAndFullscreenRemainsAnExplicitAction() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val file = File.createTempFile("controls041", ".mp4", context.cacheDir)
        var playback: VideoPlayback? = null
        try {
            compose.setContent {
                MediaPlayer(file, Modifier.fillMaxWidth().height(320.dp), autoPlay = false, playingAllowed = false,
                    initialMs = 1250L, onFrame = {}, onFull = { playback = it })
            }
            compose.onNodeWithTag("video-controls").assertDoesNotExist()
            compose.onNodeWithTag("video-touch-surface").performTouchInput { doubleClick() }
            compose.runOnIdle { assertNull(playback) }
            compose.onNodeWithTag("video-controls").assertIsDisplayed()
            compose.onNodeWithTag("video-touch-surface").performTouchInput {
                advanceEventTime(400)
                click(androidx.compose.ui.geometry.Offset(12f, 12f))
            }
            compose.mainClock.advanceTimeBy(450)
            compose.onNodeWithTag("video-controls").assertDoesNotExist()
            compose.onNodeWithTag("video-touch-surface").performTouchInput {
                advanceEventTime(400)
                click(androidx.compose.ui.geometry.Offset(12f, 12f))
            }
            compose.mainClock.advanceTimeBy(450)
            compose.onNodeWithTag("video-controls").assertIsDisplayed()
            compose.onNodeWithContentDescription("Скорость и настройки видео").performClick()
            compose.onNodeWithText("Настройки видео").assertIsDisplayed()
            compose.onNodeWithContentDescription("На весь экран").assertDoesNotExist()
            compose.onNodeWithContentDescription("Закрыть настройки видео").performClick()
            compose.onNodeWithContentDescription("Развернуть видео").performClick()
            compose.runOnIdle { assertNotNull(playback) }
        } finally { file.delete() }
    }

    @Test fun verticalPostNavigationRejectsPinchHorizontalAndShortGestures() {
        assertEquals(1, fullscreenSwipeDirection(10f, -150f, 1f, 64f))
        assertEquals(-1, fullscreenSwipeDirection(10f, 150f, 1f, 64f))
        assertNull(fullscreenSwipeDirection(150f, 80f, 1f, 64f))
        assertNull(fullscreenSwipeDirection(0f, 40f, 1f, 64f))
        assertNull(fullscreenSwipeDirection(0f, -150f, 2f, 64f))
    }
}
