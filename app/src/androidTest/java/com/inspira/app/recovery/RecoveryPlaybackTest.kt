package com.inspira.app.recovery

import android.graphics.Bitmap
import android.graphics.Color
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.click
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil3.imageLoader
import coil3.decode.DataSource
import coil3.request.SuccessResult
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.json.JSONArray
import org.json.JSONObject

@RunWith(AndroidJUnit4::class)
class RecoveryPlaybackTest {
    @get:Rule val compose = createComposeRule()

    @Test fun localImageWithoutExtensionIsDecodedAndReusedFromMemory() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.cacheDir, "coil-proof-${System.nanoTime()}")
        val bitmap = Bitmap.createBitmap(64, 96, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.rgb(42, 91, 150))
            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            val loader = context.imageLoader
            val request = localPictureRequest(context, file, 128)
            val first = loader.execute(request) as SuccessResult
            assertEquals(64, first.image.width)
            assertEquals(96, first.image.height)
            val second = loader.execute(request) as SuccessResult
            assertEquals(DataSource.MEMORY_CACHE, second.dataSource)
        } finally {
            bitmap.recycle()
            file.delete()
        }
    }

    @Test fun fullscreenZoomKeepsExifOrientationOnAnExtensionlessJpeg() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = LibraryStore.get(context)
        val digest = java.util.UUID.randomUUID().toString().replace("-", "").repeat(2)
        val file = store.mediaRoot.resolve(digest)
        val bitmap = Bitmap.createBitmap(2200, 1600, Bitmap.Config.ARGB_8888)
        try {
            val canvas = android.graphics.Canvas(bitmap)
            canvas.drawColor(Color.BLUE)
            canvas.drawRect(0f, 0f, 1100f, 1600f, android.graphics.Paint().apply { color = Color.RED })
            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
            ExifInterface(file.absolutePath).apply {
                setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
                saveAttributes()
            }
            val photo = JSONObject().put("id", "exif-photo").put("sha256", digest)
                .put("mimeType", "image/jpeg").put("role", "CONTENT")
            val entry = LibraryEntry(JSONObject().put("id", "exif-post").put("title", "JPEG с поворотом")
                .put("attachments", JSONArray().put(photo)))
            compose.setContent { FullMedia(entry, store, photo.text("id"), {}, {}, { _, _ -> }) }
            val image = hasTestTag("fullscreen-photo")
            compose.waitUntil(20_000) { compose.onAllNodes(image).fetchSemanticsNodes().isNotEmpty() }
            val node = compose.onNode(image)
            node.performTouchInput { doubleClick(center) }
            val zoomed = image and SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Увеличено")
            compose.waitUntil(20_000) {
                compose.mainClock.advanceTimeBy(100L)
                compose.onAllNodes(zoomed).fetchSemanticsNodes().isNotEmpty()
            }
            compose.mainClock.advanceTimeBy(600)
            val pixels = node.captureToImage().toPixelMap()
            val top = pixels[pixels.width / 2, pixels.height * 2 / 5]
            val bottom = pixels[pixels.width / 2, pixels.height * 3 / 5]
            assertTrue("Expected red above blue after EXIF rotation. Colors: $top, $bottom", top.red > .8f && bottom.blue > .8f)
        } finally {
            bitmap.recycle()
            file.delete()
        }
    }

    @Test fun pausedOfflineVideoSupportsPlaybackMuteSeekAndPositionHandoff() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val fixture = InstrumentationRegistry.getArguments().getString("playback_fixture")
        assumeTrue("Requires a local H.264 video of at least 15 seconds", fixture != null)
        val file = File(instrumentation.targetContext.cacheDir, requireNotNull(fixture))
        assertTrue(file.isFile)
        val duration = MediaMetadataRetriever().run {
            try {
                setDataSource(file.absolutePath)
                requireNotNull(extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)).toLong()
            } finally {
                release()
            }
        }
        assertTrue(duration >= 15_000L)
        var fullscreenPosition = -1L
        var zoom = 1f
        val position = java.util.concurrent.atomic.AtomicLong()
        compose.setContent {
            RecoveryTheme {
                MediaPlayer(file, Modifier.fillMaxWidth().height(320.dp), autoPlay = false,
                    onFull = { fullscreenPosition = it.positionMs }, onFrame = {}, onZoom = { zoom = it },
                    onPosition = position::set)
            }
        }
        compose.onNodeWithTag("video-controls").assertDoesNotExist()
        compose.onNodeWithTag("media-play-mark").assertDoesNotExist()
        compose.onNodeWithTag("video-touch-surface").performTouchInput { longClick(center) }
        compose.waitUntil(timeoutMillis = 45_000) {
            compose.onAllNodesWithContentDescription("Выключить звук").fetchSemanticsNodes()
                .any { !it.config.contains(SemanticsProperties.Disabled) }
        }
        compose.onNodeWithContentDescription("Выключить звук").assertIsEnabled().performClick()
        compose.onNodeWithContentDescription("Включить звук").assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("Выключить звук").assertIsDisplayed()
        compose.mainClock.autoAdvance = false
        val surface = compose.onNodeWithTag("video-touch-surface")
        val frame = surface.fetchSemanticsNode().boundsInWindow
        val touch = frame.center
        compose.onNodeWithContentDescription("Воспроизвести видео").performClick()
        compose.waitUntil(timeoutMillis = 45_000) {
            compose.mainClock.advanceTimeBy(100L)
            position.get() >= 500L
        }
        // Inject into the test window without Espresso waiting for the active decoder to idle.
        val automation = instrumentation.uiAutomation
        val down = android.os.SystemClock.uptimeMillis() - 130L
        for (index in 0..1) {
            val time = down + index * 90L
            for (action in listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP)) {
                val event = android.view.MotionEvent.obtain(time, time + if (action == android.view.MotionEvent.ACTION_UP) 35L else 0L,
                    action, touch.x, touch.y, 0)
                try {
                    event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
                    assertTrue(automation.injectInputEvent(event, false))
                } finally { event.recycle() }
            }
        }
        compose.mainClock.autoAdvance = true
        compose.onNodeWithContentDescription("Воспроизвести видео").assertIsDisplayed()
        compose.onNodeWithTag("video-touch-surface").performTouchInput {
            val step = width / 8f
            val offset = androidx.compose.ui.geometry.Offset(step, 0f)
            pinch(center - offset, center - offset * 2f, center + offset, center + offset * 2f)
        }
        compose.runOnIdle { assertTrue("Pinch increased the video scale to $zoom", zoom > 1.5f) }
        val expected = (duration * .55f).toLong()
        compose.onNodeWithTag("video-progress").performTouchInput {
            swipe(androidx.compose.ui.geometry.Offset(width * .22f, centerY),
                androidx.compose.ui.geometry.Offset(width * .55f, centerY))
        }
        compose.waitUntil(timeoutMillis = 10_000) {
            val current = compose.onNodeWithTag("video-progress").fetchSemanticsNode().config
                .getOrNull(SemanticsProperties.ProgressBarRangeInfo)?.current ?: -1f
            kotlin.math.abs(current - expected.toFloat()) < 1000f
        }
        compose.onNodeWithContentDescription("Скорость и настройки видео").performClick()
        compose.onNodeWithText("Настройки видео").assertIsDisplayed()
        compose.onNodeWithContentDescription("Закрыть настройки видео").performClick()
        compose.onNodeWithContentDescription("Развернуть видео").performClick()
        compose.runOnIdle {
            assertTrue("Position was $fullscreenPosition, expected $expected", kotlin.math.abs(fullscreenPosition - expected) < 1000)
        }
    }
}
