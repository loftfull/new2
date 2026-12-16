package com.inspira.app.recovery

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.json.JSONObject
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk=[35], qualifiers="ru-rRU-w384dp-h740dp-xhdpi")
class VideoPlayerInteractionTest {
    @get:Rule val compose = createComposeRule()
    @Test fun singleTapChangesOnlyControlsAndDoubleTapChangesOnlyPlaybackIntent() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val file = File.createTempFile("player-gesture", ".mp4", context.cacheDir)
        var opened = false
        try {
            compose.setContent { MediaPlayer(file, Modifier.fillMaxWidth().height(320.dp), playingAllowed = false, autoPlay = false,
                onFull = { opened = true }) }
            val surface = compose.onNodeWithTag("video-touch-surface")
            fun assertPlayback(label: String) = surface.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, label))
            compose.onNodeWithTag("video-controls").assertDoesNotExist()
            compose.onNodeWithTag("media-play-mark").assertDoesNotExist()
            surface.performTouchInput { click(center) }
            compose.mainClock.advanceTimeBy(450)
            assertPlayback("Пауза")
            compose.onNodeWithTag("video-controls").assertIsDisplayed()
            surface.performTouchInput { advanceEventTime(400); doubleClick(center) }
            assertPlayback("Воспроизведение")
            compose.runOnIdle { assertFalse(opened) }
            surface.performTouchInput { advanceEventTime(400); click(center) }
            compose.mainClock.advanceTimeBy(450)
            compose.onNodeWithTag("video-controls").assertDoesNotExist()
            assertPlayback("Воспроизведение")
            surface.performTouchInput { advanceEventTime(400); doubleClick(center) }
            compose.mainClock.advanceTimeBy(450)
            assertPlayback("Пауза")
            compose.onNodeWithTag("video-controls").assertIsDisplayed()
            compose.onNodeWithTag("media-play-mark").assertDoesNotExist()
            compose.onNodeWithContentDescription("Выключить звук").assertIsDisplayed()
            compose.onNodeWithTag("video-progress").assertExists()
            compose.onNodeWithContentDescription("Скорость воспроизведения").performClick()
            compose.onNodeWithText("1.5×").assertIsDisplayed()
            compose.onNodeWithContentDescription("Развернуть видео").assertIsDisplayed()
            compose.onNodeWithText("1.5×").performClick()
            compose.onNodeWithContentDescription("Развернуть видео").performClick()
            compose.runOnIdle { assertTrue(opened) }
        } finally { file.delete() }
    }

    @Test fun cornerButtonPreservesPositionIntentMuteSpeedAndRepeatBothWays() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val file = File.createTempFile("player-mode", ".mp4", context.cacheDir)
        var returned: VideoPlayback? = null
        try {
            compose.setContent {
                var expanded by remember { mutableStateOf<VideoPlayback?>(null) }
                var inline by remember { mutableStateOf(VideoPlayback(1_250, false, muted = true, speed = 1.5f, repeat = true)) }
                val full = expanded
                if (full == null) {
                    MediaPlayer(file, Modifier.fillMaxWidth().height(280.dp), playingAllowed = false,
                        resume = inline, onFull = { expanded = it })
                } else {
                    var readPlayback by remember { mutableStateOf<(() -> VideoPlayback)?>(null) }
                    MediaPlayer(file, Modifier.fillMaxWidth().height(480.dp), playingAllowed = false,
                        resume = full, fullscreen = true,
                        onPlaybackReader = { readPlayback = it }, onCollapse = {
                            inline = checkNotNull(readPlayback).invoke()
                            returned = inline
                            expanded = null
                        })
                }
            }
            val picture = compose.onNodeWithTag("video-picture")
            val expand = compose.onNodeWithContentDescription("Развернуть видео").assertIsDisplayed()
            val bounds = picture.getUnclippedBoundsInRoot()
            val corner = expand.getUnclippedBoundsInRoot()
            assertEquals(bounds.right, corner.right)
            assertEquals(bounds.bottom, corner.bottom)
            expand.performTouchInput { click() }
            compose.onNodeWithContentDescription("Вернуть обычный вид").assertIsDisplayed()
            compose.onNodeWithContentDescription("Развернуть видео").assertDoesNotExist()
            compose.onNodeWithContentDescription("Включить звук").assertIsDisplayed()
            compose.onNodeWithContentDescription("Отключить повтор").assertIsDisplayed()
            val settings = compose.onNodeWithContentDescription("Скорость воспроизведения")
            settings.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "1.5×"))
            compose.onNodeWithContentDescription("Включить звук").performClick()
            settings.performClick()
            compose.onNodeWithText("0.75×").performClick()
            compose.onNodeWithContentDescription("Отключить повтор").performClick()
            compose.onNodeWithContentDescription("Вернуть обычный вид").performTouchInput { click() }
            compose.runOnIdle { assertEquals(VideoPlayback(1_250, false, speed = .75f), returned) }
            compose.onNodeWithContentDescription("Выключить звук").assertIsDisplayed()
            compose.onNodeWithContentDescription("Повторять").assertIsDisplayed()
            settings.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "0.75×"))
            val surface = compose.onNodeWithTag("video-touch-surface")
            surface.performSemanticsAction(SemanticsActions.OnClick)
            surface.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Воспроизведение"))
            expand.performClick()
            surface.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Воспроизведение"))
            surface.performTouchInput { click(center) }
            compose.mainClock.advanceTimeBy(450)
            compose.onNodeWithContentDescription("Вернуть обычный вид").performClick()
            compose.runOnIdle { assertEquals(VideoPlayback(1_250, true, speed = .75f), returned) }
        } finally { file.delete() }
    }

    @Test fun inlineVideoChromeDoesNotResizeThePictureDuringItsTransition() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val store = LibraryStore(context)
        val imageHash = "a".repeat(64)
        val videoHash = "b".repeat(64)
        val imageFile = store.mediaRoot.resolve(imageHash)
        val videoFile = store.mediaRoot.resolve(videoHash)
        try {
            val bitmap = Bitmap.createBitmap(120, 150, Bitmap.Config.ARGB_8888)
            try {
                imageFile.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            } finally { bitmap.recycle() }
            videoFile.writeBytes(byteArrayOf())
            val photo = JSONObject().put("id", "photo").put("sha256", imageHash)
                .put("mimeType", "image/png").put("width", 120).put("height", 150).put("role", "CONTENT")
            val video = JSONObject().put("id", "video").put("sha256", videoHash)
                .put("mimeType", "video/mp4").put("width", 1080).put("height", 1920).put("role", "CONTENT")
            val entry = LibraryEntry(JSONObject().put("id", "inline-layout").put("title", "Карусель")
                .put("sourceUrl", "https://www.instagram.com/reel/ViewExample/"))
            compose.setContent {
                Column {
                    DetailMedia(entry, store, listOf(photo, video), false, null, {}, 440, playerEligible = true,
                        onFull = { _, _ -> }, onEdit = {}, onScan = {}, onFrame = { _, _ -> })
                    Text("Текст после видео", Modifier.testTag("after-inline-media"))
                }
            }
            val pager = compose.onNodeWithTag("inline-media-inline-layout")
            val photoHeight = pager.fetchSemanticsNode().boundsInRoot.height
            pager.performTouchInput { swipeLeft() }
            compose.onNodeWithTag("inline-media-counter").assertTextEquals("2 / 2")
            val picture = compose.onNodeWithTag("video-picture")
            val originalBounds = picture.fetchSemanticsNode().boundsInRoot
            assertEquals(photoHeight, originalBounds.height)
            val badge = compose.onNodeWithTag("video-type-badge", useUnmergedTree = true)
            badge.assertDoesNotExist()
            val play = compose.onNodeWithTag("media-play-mark").assertIsDisplayed()
            assertEquals(originalBounds.center, play.fetchSemanticsNode().boundsInRoot.center)
            compose.onRoot().captureRoboImage("recovery-detail-video-play.png")
            val body = compose.onNodeWithTag("after-inline-media")
            val originalBodyTop = body.fetchSemanticsNode().boundsInRoot.top
            val controls = compose.onNodeWithTag("video-controls")
            controls.assertDoesNotExist()
            compose.mainClock.autoAdvance = false
            repeat(2) { index ->
                val actions = compose.onNodeWithTag("video-touch-surface").fetchSemanticsNode().config[SemanticsActions.CustomActions]
                compose.runOnIdle { assertTrue(actions.first { it.label == "Показать или скрыть инструменты" }.action()) }
                repeat(24) {
                    compose.mainClock.advanceTimeByFrame()
                    assertEquals(originalBounds, picture.fetchSemanticsNode().boundsInRoot)
                }
                if (index == 0) {
                    controls.assertIsDisplayed()
                    badge.assertDoesNotExist()
                    assertTrue(controls.fetchSemanticsNode().boundsInRoot.top >= originalBounds.bottom)
                    assertTrue(body.fetchSemanticsNode().boundsInRoot.top > originalBodyTop)
                    pager.performTouchInput {
                        down(center - Offset(width / 3f, 0f))
                        moveTo(center + Offset(width / 3f, 0f))
                    }
                    compose.mainClock.advanceTimeByFrame()
                    compose.onNodeWithTag("inline-media-counter").assertTextEquals("1 / 2")
                    pager.performTouchInput {
                        moveTo(center - Offset(width / 3f, 0f))
                        advanceEventTime(100)
                        up()
                    }
                    compose.mainClock.advanceTimeBy(500)
                    compose.onNodeWithTag("inline-media-counter").assertTextEquals("2 / 2")
                    assertEquals(originalBounds, picture.fetchSemanticsNode().boundsInRoot)
                    controls.assertIsDisplayed()
                } else {
                    controls.assertDoesNotExist()
                    badge.assertDoesNotExist()
                    assertEquals(originalBodyTop, body.fetchSemanticsNode().boundsInRoot.top)
                }
            }
            compose.mainClock.autoAdvance = true
            play.performTouchInput { click() }
            controls.assertIsDisplayed()
            play.assertDoesNotExist()
            compose.onNodeWithTag("video-touch-surface").assert(
                SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Воспроизведение"),
            )
        } finally {
            compose.mainClock.autoAdvance = true
            imageFile.delete()
            videoFile.delete()
            store.close()
        }
    }

    @Test fun fullscreenExportsSettingsOfVideoBeforeMovingToAnotherSlide() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        LibraryStore(context).use { store ->
            val video = JSONObject().put("id", "slider-video").put("sha256", "a5".repeat(32)).put("mimeType", "video/mp4")
            val photo = JSONObject().put("id", "slider-photo").put("sha256", "b6".repeat(32)).put("mimeType", "image/png")
            store.mediaRoot.resolve(video.text("sha256")).writeBytes(byteArrayOf(1))
            val bitmap = Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888)
            try {
                store.mediaRoot.resolve(photo.text("sha256")).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            } finally { bitmap.recycle() }
            val entry = LibraryEntry(JSONObject().put("id", "handoff-carousel").put("title", "Два вложения")
                .put("attachments", org.json.JSONArray(listOf(video, photo))))
            var returned: VideoPlayback? = null
            compose.setContent {
                FullMedia(entry, store, video.text("id"), {}, { _, _ -> }, playingAllowed = false,
                    initialPlayback = VideoPlayback(2_000, false, muted = true, speed = 1.5f, repeat = true),
                    onPlaybackReturn = { asset, state ->
                        if (asset.text("id") == video.text("id")) returned = state
                    })
            }
            compose.onNodeWithContentDescription("Включить звук").performClick()
            compose.onNodeWithContentDescription("Отключить повтор").performClick()
            compose.onNodeWithTag("video-touch-surface").performTouchInput { swipeLeft() }
            compose.onNodeWithTag("fullscreen-photo").assertExists()
            compose.runOnIdle { assertEquals(VideoPlayback(2_000, false, speed = 1.5f), returned) }
        }
    }

    @Test fun recreatingFullscreenAfterSwipingKeepsInitialStateBoundToOriginalAttachment() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        LibraryStore(context).use { store ->
            val assets = listOf("a7".repeat(32), "b8".repeat(32)).mapIndexed { index, digest ->
                store.mediaRoot.resolve(digest).writeBytes(byteArrayOf(index.toByte()))
                JSONObject().put("id", "clip-$index").put("sha256", digest).put("mimeType", "video/mp4")
            }
            val entry = LibraryEntry(JSONObject().put("id", "two-clips").put("title", "Два видео")
                .put("attachments", org.json.JSONArray(assets)))
            var returned: Pair<String, VideoPlayback>? = null
            val tester = StateRestorationTester(compose)
            tester.setContent {
                FullMedia(entry, store, "clip-0", {}, { _, _ -> }, playingAllowed = false,
                    initialPlayback = VideoPlayback(2_000, false, muted = true, speed = 1.5f, repeat = true),
                    onPlaybackReturn = { asset, state -> returned = asset.text("id") to state })
            }
            compose.onNodeWithTag("video-touch-surface").performTouchInput { swipeLeft() }
            compose.onNodeWithTag("video-touch-surface").assert(
                SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Воспроизведение"),
            )
            tester.emulateSavedInstanceStateRestore()
            val surface = compose.onNodeWithTag("video-touch-surface")
            surface.performTouchInput { doubleClick(center) }
            compose.onNodeWithContentDescription("Выключить звук").assertIsDisplayed()
            compose.onNodeWithContentDescription("Повторять").assertIsDisplayed()
            compose.onNodeWithContentDescription("Вернуть обычный вид").performClick()
            compose.runOnIdle { assertEquals("clip-1" to VideoPlayback(0, false), returned) }
        }
    }

    @Test fun reelsUsesTheSameCompactBadgeAndCornerFullscreenButton() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        LibraryStore(context).use { store ->
            val videoFile = store.mediaRoot.resolve("e".repeat(64)).apply { writeBytes(byteArrayOf(1)) }
            try {
                val asset = JSONObject().put("id", "clip").put("role", "CONTENT").put("mimeType", "video/mp4")
                    .put("sha256", videoFile.name).put("byteSize", videoFile.length()).put("durationMs", 8000)
                val entry = LibraryEntry(JSONObject().put("id", "reel-controls").put("title", "Вертикальный ролик")
                    .put("sourceUrl", "https://www.instagram.com/reel/ControlExample/")
                    .put("attachments", org.json.JSONArray().put(asset)))
                compose.setContent { ReelsViewer(listOf(entry), store, {}, {}) }
                val badge = compose.onNodeWithTag("video-type-badge", useUnmergedTree = true).assertIsDisplayed()
                val badgeBounds = badge.getUnclippedBoundsInRoot()
                assertTrue(badgeBounds.bottom - badgeBounds.top <= 18.dp)
                compose.onNodeWithTag("video-controls").assertDoesNotExist()
                val picture = compose.onNodeWithTag("video-picture")
                val originalBounds = picture.getUnclippedBoundsInRoot()
                val actions = compose.onNodeWithTag("video-touch-surface").fetchSemanticsNode().config[SemanticsActions.CustomActions]
                compose.runOnIdle { assertTrue(actions.single().action()) }
                compose.onNodeWithTag("video-controls").assertIsDisplayed()
                badge.assertDoesNotExist()
                assertEquals(originalBounds, picture.getUnclippedBoundsInRoot())
                listOf("Выключить звук", "Сохранить кадр", "Отключить повтор", "Развернуть видео", "Скорость воспроизведения")
                    .forEach { compose.onNodeWithContentDescription(it).assertIsDisplayed() }
                compose.onNodeWithTag("video-progress").assertIsDisplayed()
                val corner = compose.onNodeWithTag("video-screen-mode").getUnclippedBoundsInRoot()
                val controls = compose.onNodeWithTag("video-controls").getUnclippedBoundsInRoot()
                assertEquals(originalBounds.right, corner.right)
                assertTrue(corner.bottom <= controls.top)
                compose.onRoot().captureRoboImage("recovery-reels-controls.png")
            } finally {
                videoFile.delete()
            }
        }
    }

    @Test fun cinemaRevealsControlsOutsideTheVideoAndAllowsChangingTheBackdrop() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val file = File.createTempFile("cinema-player", ".mp4", context.cacheDir)
        try {
            var closed = false
            compose.setContent {
                var background by remember { mutableStateOf(ViewerBackground.Cinema) }
                MediaPlayer(file, Modifier.fillMaxWidth().height(500.dp), playingAllowed = false,
                    fullscreen = true, onCollapse = { closed = true }, onFrame = {},
                    videoBackground = background, onBackground = { background = it }, expectedAspect = 16f / 9f)
            }
            val picture = compose.onNodeWithTag("video-picture")
            val frame = compose.onNodeWithTag("video-visible-frame")
            val touch = compose.onNodeWithTag("video-touch-surface")
            val top = compose.onNodeWithTag("video-top-controls")
            val bottom = compose.onNodeWithTag("video-controls")
            top.assertDoesNotExist()
            bottom.assertDoesNotExist()
            assertTrue(frame.getUnclippedBoundsInRoot().top > picture.getUnclippedBoundsInRoot().top)
            touch.performTouchInput { click(Offset(center.x, 12f)) }
            compose.mainClock.advanceTimeBy(600)
            assertTrue(top.getUnclippedBoundsInRoot().bottom <= frame.getUnclippedBoundsInRoot().top)
            assertTrue(bottom.getUnclippedBoundsInRoot().top >= frame.getUnclippedBoundsInRoot().bottom)
            compose.onNodeWithTag("video-type-badge", useUnmergedTree = true).assertDoesNotExist()
            touch.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Воспроизведение"))
            compose.onNodeWithContentDescription("Фон просмотра").performClick()
            compose.onNodeWithText("Графит").performScrollTo().performClick()
            compose.onNodeWithText("Кинотеатр").assertDoesNotExist()
            compose.onNodeWithContentDescription("Заполнить экран видео").performClick()
            compose.onNodeWithContentDescription("Показать видео целиком").performClick()
            compose.onNodeWithContentDescription("Вернуть обычный вид").performClick()
            compose.runOnIdle { assertTrue(closed) }
        } finally { file.delete() }
    }

    @Test @Config(sdk = [35], qualifiers = "ru-rRU-w640dp-h320dp-land-xhdpi")
    fun landscapeControlsLeaveVideoSpaceWhileChoosingSpeedOrBackdrop() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val file = File.createTempFile("landscape-cinema", ".mp4", context.cacheDir)
        try {
            compose.setContent {
                MediaPlayer(file, Modifier.fillMaxWidth().height(320.dp), playingAllowed = false,
                    fullscreen = true, resume = VideoPlayback(0, false), onCollapse = {},
                    videoBackground = ViewerBackground.Cinema, onBackground = {}, expectedAspect = 9f / 16f)
            }
            fun assertPreviewFitsBetweenPanels() {
                val top = compose.onNodeWithTag("video-top-controls").getUnclippedBoundsInRoot()
                val frame = compose.onNodeWithTag("video-visible-frame").getUnclippedBoundsInRoot()
                val bottom = compose.onNodeWithTag("video-controls").getUnclippedBoundsInRoot()
                assertTrue(top.bottom <= frame.top)
                assertTrue(bottom.top >= frame.bottom)
                assertTrue(frame.bottom - frame.top >= 120.dp)
            }
            assertPreviewFitsBetweenPanels()
            compose.onNodeWithContentDescription("Скорость воспроизведения").performClick()
            assertPreviewFitsBetweenPanels()
            compose.onNodeWithContentDescription("Фон просмотра").performClick()
            compose.onNodeWithText("Графит").assertIsDisplayed()
            assertPreviewFitsBetweenPanels()
            val portrait = videoGestureBounds(VideoViewport(1f, 0f, 0f), 1f, 180f, 320f, 640f, 320f)
            assertTrue(portrait.contains(Offset(234f, 160f)))
            assertFalse(portrait.contains(Offset(12f, 160f)))
        } finally { file.delete() }
    }

    @Test fun zoomAndPanCannotMoveVideoOutsideTheViewportOrExceedFiveTimes() {
        assertEquals(VideoViewport(1f, 0f, 0f), boundedVideoViewport(.5f, 900f, -900f, 300f, 200f, 300f, 200f))
        assertEquals(VideoViewport(5f, 600f, -400f), boundedVideoViewport(8f, 900f, -900f, 300f, 200f, 300f, 200f))
        // A fitted portrait clip cannot pan horizontally before it fills the viewport.
        assertEquals(0f, boundedVideoViewport(2f, 90f, 0f, 100f, 300f, 300f, 300f).x)
    }

    @Test fun seekTargetsAreBoundedToKnownDuration() {
        assertEquals(0L, boundedVideoSeek(-15f, 10_000))
        assertEquals(10_000L, boundedVideoSeek(12_000f, 10_000))
        assertEquals(0L, boundedVideoSeek(Float.NaN, 10_000))
        assertEquals(0L, boundedVideoSeek(500f, 0))
    }
}
