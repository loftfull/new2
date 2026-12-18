package com.inspira.app.recovery

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.graphics.Color
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.AccessibilityManager
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.click
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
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
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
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

    @Test fun portraitReaderFitsControlsAndCanSeekByEachConfiguredInterval() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val fixture = InstrumentationRegistry.getArguments().getString("portrait_fixture")
        assumeTrue("Requires a local 24-second portrait H.264 video", fixture != null)
        val context = instrumentation.targetContext
        val source = File(context.cacheDir, requireNotNull(fixture))
        val digest = hash(source)
        val preferences = context.getSharedPreferences("video_player", 0)
        val previousStep = preferences.getInt("seek_seconds", 10)
        preferences.edit().putInt("seek_seconds", 10).commit()
        val store = LibraryStore.get(context)
        val mediaFile = store.mediaRoot.resolve(digest)
        val ownsFile = !mediaFile.exists()
        if (ownsFile) source.copyTo(mediaFile)
        val asset = JSONObject().put("id", "qa-portrait").put("sha256", digest)
            .put("mimeType", "video/mp4").put("role", "CONTENT").put("byteSize", mediaFile.length())
            .put("width", 180).put("height", 320)
        val entry = LibraryEntry(JSONObject().put("id", "qa-portrait-material").put("title", "Вертикальный ролик")
            .put("sourceUrl", "https://www.instagram.com/reel/ExampleQa/")
            .put("attachments", JSONArray().put(asset)))
        val position = AtomicLong()
        val key = videoPlaybackKey(entry.id, asset)
        val resume = mapOf(key to VideoPlayback(8_000, false, muted = true))
        try {
            compose.setContent {
                RecoveryTheme {
                    Box(Modifier.width(320.dp).height(480.dp).testTag("portrait-reader-viewport")) {
                        LazyColumn {
                            item {
                                DetailMedia(entry, store, listOf(asset), true, null, {}, 720,
                                    onFull = { _, _ -> }, onEdit = {}, onScan = {}, onFrame = { _, _ -> },
                                    onSave = {}, onShare = {}, onCollect = {}, onRemove = {},
                                    resumedPlayback = resume, viewportHeight = 480.dp,
                                    onPlaybackPosition = { _, ms -> position.set(ms) })
                            }
                        }
                    }
                }
            }
            val surface = compose.onNodeWithTag("video-touch-surface")
            val viewport = compose.onNodeWithTag("portrait-reader-viewport")
            val controls = compose.onNodeWithTag("video-controls").assertIsDisplayed()
            compose.waitUntil(45_000) {
                compose.onAllNodesWithContentDescription("Назад на 10 секунд").fetchSemanticsNodes()
                    .any { !it.config.contains(SemanticsProperties.Disabled) }
            }
            fun assertPanelFits() {
                val panel = controls.getUnclippedBoundsInRoot()
                assertTrue(panel.bottom <= viewport.getUnclippedBoundsInRoot().bottom)
                assertTrue(panel.top >= compose.onNodeWithTag("video-picture").getUnclippedBoundsInRoot().bottom)
            }
            assertPanelFits()
            listOf("Скачать видео", "Поделиться видео", "Сохранить кадр", "Шаг перемотки").forEach {
                compose.onNodeWithContentDescription(it).assertIsDisplayed()
            }
            compose.onNodeWithContentDescription("Скорость воспроизведения").performClick()
            compose.onNodeWithText("1.5×").assertIsDisplayed().performClick()
            assertPanelFits()
            fun seek(button: String, expected: Long) {
                compose.onNodeWithContentDescription(button).assertIsEnabled().performClick()
                compose.waitUntil(10_000) { kotlin.math.abs(position.get() - expected) < 400L }
            }
            seek("Назад на 10 секунд", 0)
            seek("Вперёд на 10 секунд", 10_000)
            for ((seconds, step) in listOf("5 секунд" to 5, "1 секунду" to 1)) {
                compose.onNodeWithContentDescription("Шаг перемотки").performClick()
                compose.onNodeWithText("$step с").performClick()
                seek("Вперёд на $seconds", 10_000 + step * 1_000L)
                seek("Назад на $seconds", 10_000)
            }
            compose.onNodeWithTag("video-progress").performTouchInput {
                swipe(androidx.compose.ui.geometry.Offset(width * .36f, centerY + height * .30f),
                    androidx.compose.ui.geometry.Offset(width * .70f, centerY + height * .30f))
            }
            compose.waitUntil(10_000) { position.get() in 15_000L..19_000L }
            val start = position.get()
            surface.performTouchInput { click(center) }
            awaitPlaybackState("Воспроизведение")
            compose.waitUntil(15_000) { position.get() > start + 700L }
            surface.performTouchInput { click(center) }
            awaitPlaybackState("Пауза")
        } finally {
            preferences.edit().putInt("seek_seconds", previousStep).commit()
            if (ownsFile) mediaFile.delete()
        }
    }

    @Test fun reelsPauseAndReturnAtTheActualPlaybackPosition() = withPortraitReel { entry, asset, store ->
        val key = videoPlaybackKey(entry.id, asset)
        val resume = mutableStateOf(VideoPlayback(8_000, false, muted = true, speed = 0.75f, repeat = true))
        val onScreen = mutableStateOf(true)
        val position = AtomicLong()
        val exited = AtomicReference<VideoPlayback>()
        compose.setContent {
            RecoveryTheme {
                val stateHolder = rememberSaveableStateHolder()
                if (onScreen.value) stateHolder.SaveableStateProvider("reels") {
                    ReelsViewer(listOf(entry), store, onClose = { onScreen.value = false }, onDetails = {},
                        resumedPlayback = mapOf(key to resume.value),
                        onPlaybackEnd = { _, _, state -> exited.set(state) },
                        onPlaybackPosition = position::set)
                }
            }
        }
        val surface = compose.onNodeWithTag("video-touch-surface")
        fun awaitReadyAt(expected: Long) {
            val seek = compose.onNodeWithTag("video-progress")
            compose.waitUntil(45_000) {
                val config = seek.fetchSemanticsNode().config
                val progress = config.getOrNull(SemanticsProperties.ProgressBarRangeInfo)
                progress != null && kotlin.math.abs(progress.current - expected) < 500 &&
                    !config.contains(SemanticsProperties.Disabled)
            }
            awaitPlaybackState("Пауза")
        }
        awaitReadyAt(8_000)
        surface.performTouchInput { click(center) }
        awaitPlaybackState("Воспроизведение")
        compose.waitUntil(30_000) { position.get() > 9_000L }
        surface.performTouchInput { click(center) }
        awaitPlaybackState("Пауза")
        val pausedAt = position.get()
        // The player clock runs on Android. Give it enough time to reveal an ineffective pause.
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        Thread.sleep(1_200)
        compose.onNodeWithContentDescription("Закрыть Reels").performClick()
        compose.waitUntil(10_000) { exited.get() != null }
        val saved = checkNotNull(exited.get())
        assertTrue("Reels progressed from 8 seconds to ${saved.positionMs} ms", saved.positionMs > 9_000L)
        assertTrue("Reels was paused on exit", !saved.playing)
        assertTrue("Pause stayed near the last sample: $pausedAt to ${saved.positionMs} ms",
            kotlin.math.abs(saved.positionMs - pausedAt) < 800L)
        assertTrue("Sound setting survives", saved.muted)
        assertTrue("Repeat setting survives", saved.repeat)
        assertEquals(0.75f, saved.speed)

        compose.runOnIdle {
            resume.value = saved
            onScreen.value = true
        }
        awaitReadyAt(saved.positionMs)
        compose.onNodeWithContentDescription("Включить звук").assertIsDisplayed()
        compose.onNodeWithContentDescription("Отключить повтор").assertIsDisplayed()
    }

    @Test fun reelsControlsAutoHideDuringPlaybackAndReappearOnPause() = withPortraitReel { entry, asset, store ->
        val key = videoPlaybackKey(entry.id, asset)
        val position = AtomicLong()
        val timeouts = object : AccessibilityManager {
            override fun calculateRecommendedTimeoutMillis(
                originalTimeoutMillis: Long, containsIcons: Boolean, containsText: Boolean, containsControls: Boolean,
            ): Long = if (originalTimeoutMillis == 4_500L && containsControls) 1_200L else originalTimeoutMillis
        }
        compose.setContent {
            RecoveryTheme {
                CompositionLocalProvider(LocalAccessibilityManager provides timeouts) {
                    ReelsViewer(listOf(entry), store, onClose = {}, onDetails = {},
                        resumedPlayback = mapOf(key to VideoPlayback(8_000, false, muted = true, repeat = true)),
                        onPlaybackPosition = position::set)
                }
            }
        }
        val controls = compose.onNodeWithTag("video-controls").assertIsDisplayed()
        val surface = compose.onNodeWithTag("video-touch-surface")
        compose.waitUntil(45_000) {
            val seek = compose.onNodeWithTag("video-progress").fetchSemanticsNode().config
            !seek.contains(SemanticsProperties.Disabled)
        }
        surface.performTouchInput { click(center) }
        awaitPlaybackState("Воспроизведение")
        compose.waitUntil(30_000) { position.get() > 9_000L }
        // Playback advances in real time, while the Compose clock drives the hide delay and exit animation.
        compose.mainClock.advanceTimeBy(1_600)
        compose.waitUntil(30_000) { compose.onAllNodesWithTag("video-controls").fetchSemanticsNodes().isEmpty() }

        surface.performTouchInput { click(center) }
        awaitPlaybackState("Пауза")
        controls.assertIsDisplayed()
    }

    private fun withPortraitReel(test: (LibraryEntry, JSONObject, LibraryStore) -> Unit) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val fixture = InstrumentationRegistry.getArguments().getString("portrait_fixture")
        assumeTrue("Requires a local 24-second portrait H.264 video", fixture != null)
        val context = instrumentation.targetContext
        val source = File(context.cacheDir, requireNotNull(fixture))
        val digest = hash(source)
        val store = LibraryStore.get(context)
        val mediaFile = store.mediaRoot.resolve(digest)
        val asset = JSONObject().put("id", "qa-reels-video").put("sha256", digest)
            .put("mimeType", "video/mp4").put("role", "CONTENT").put("byteSize", source.length())
            .put("width", 180).put("height", 320).put("durationMs", 24_000)
        val entry = LibraryEntry(JSONObject().put("id", "qa-reels-material").put("title", "Вертикальный Reels")
            .put("sourceUrl", "https://www.instagram.com/reel/ExampleQa/")
            .put("attachments", JSONArray().put(asset)))
        val ownsFile = !mediaFile.exists()
        if (ownsFile) source.copyTo(mediaFile)
        try {
            test(entry, asset, store)
        } finally {
            if (ownsFile) mediaFile.delete()
        }
    }

    private fun awaitPlaybackState(state: String) {
        val surface = compose.onNodeWithTag("video-touch-surface")
        compose.waitUntil(15_000) {
            surface.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription) == state
        }
    }

    @Test fun noteOffersPasteWhenEmptyAndCopiesTheCurrentMultilineDraft() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val clipboard = checkNotNull(context.getSystemService(ClipboardManager::class.java))
        val original = "Первый абзац\n\nВторой абзац"
        var saved: String? = null
        compose.setContent {
            RecoveryTheme {
                MaterialNoteSheet(LibraryEntry(JSONObject().put("id", "qa-note")), false, {}) { saved = it }
            }
        }
        compose.onNodeWithText("Вставить").assertIsDisplayed()
        compose.onNodeWithText("Копировать").assertDoesNotExist()
        compose.runOnIdle { clipboard.setPrimaryClip(ClipData.newPlainText("Тест", original)) }
        compose.onNodeWithText("Вставить").performClick()
        compose.onNodeWithTag("material-note").assertTextContains(original)
        compose.onNodeWithText("Вставить").assertDoesNotExist()
        compose.onNodeWithText("Поделиться").assertIsDisplayed()
        compose.runOnIdle { clipboard.setPrimaryClip(ClipData.newPlainText("Тест", "другой текст")) }
        compose.onNodeWithText("Копировать").performClick()
        compose.runOnIdle { assertEquals(original, clipboard.primaryClip?.getItemAt(0)?.text?.toString()) }
        compose.onNodeWithText("Сохранить").performClick()
        compose.runOnIdle { assertEquals(original, saved) }
    }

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
            compose.setContent { FullMedia(entry, store, photo.text("id"), {}, { _, _ -> }) }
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
        val fullscreen = mutableStateOf<VideoPlayback?>(null)
        var playbackReturned: VideoPlayback? = null
        val fileSha = hash(file)
        val asset = JSONObject().put("id", "qa-cinema-video").put("sha256", fileSha)
            .put("mimeType", "video/mp4").put("role", "CONTENT").put("byteSize", file.length())
            .put("width", 320).put("height", 180)
        val entry = LibraryEntry(JSONObject().put("id", "qa-cinema-entry").put("title", "Кинотеатр")
            .put("attachments", JSONArray().put(asset)))
        val store = LibraryStore.get(instrumentation.targetContext)
        val storedFile = store.mediaRoot.resolve(fileSha)
        val ownsStoredFile = !storedFile.exists()
        if (ownsStoredFile) file.copyTo(storedFile)
        var zoom = 1f
        try {
            compose.setContent {
                RecoveryTheme {
                    val checkpoint = fullscreen.value
                    if (checkpoint == null) {
                        MediaPlayer(file, Modifier.fillMaxWidth().height(320.dp), autoPlay = false,
                            resume = playbackReturned ?: VideoPlayback(0, false),
                            onFull = { fullscreen.value = it }, onFrame = {}, onZoom = { zoom = it })
                    } else {
                        FullMedia(entry, store, asset.text("id"), { fullscreen.value = null }, { _, _ -> },
                            initialPlayback = checkpoint, onPlaybackReturn = { _, playback -> playbackReturned = playback })
                    }
                }
            }
            compose.onNodeWithTag("video-controls").assertIsDisplayed()
            compose.onNodeWithTag("media-play-mark").assertDoesNotExist()
            compose.waitUntil(timeoutMillis = 45_000) {
                compose.onAllNodesWithContentDescription("Выключить звук").fetchSemanticsNodes()
                    .any { !it.config.contains(SemanticsProperties.Disabled) }
            }
            compose.onNodeWithContentDescription("Выключить звук").assertIsEnabled().performClick()
            compose.onNodeWithContentDescription("Включить звук").assertIsDisplayed().performClick()
            compose.onNodeWithContentDescription("Выключить звук").assertIsDisplayed()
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
                kotlin.math.abs(current - expected.toFloat()) < 1_500f
            }
            compose.onNodeWithContentDescription("Скорость воспроизведения").performClick()
            compose.onNodeWithText("1.5×").assertIsDisplayed().performClick()
            compose.onNodeWithContentDescription("Развернуть видео").performClick()
            compose.onNodeWithTag("fullscreen-media").assertIsDisplayed()
            compose.onNodeWithTag("video-type-badge").assertDoesNotExist()
            val video = compose.onNodeWithTag("video-visible-frame").getUnclippedBoundsInRoot()
            val top = compose.onNodeWithTag("video-top-controls").getUnclippedBoundsInRoot()
            val bottom = compose.onNodeWithTag("video-controls").getUnclippedBoundsInRoot()
            assertTrue(top.bottom <= video.top && bottom.top >= video.bottom)
            compose.onNodeWithContentDescription("Вернуть обычный вид").performClick()
            compose.runOnIdle {
                val returned = checkNotNull(playbackReturned)
                assertTrue("Position was ${returned.positionMs}, expected $expected", kotlin.math.abs(returned.positionMs - expected) < 1_500)
                assertEquals(1.5f, returned.speed)
                assertTrue(!returned.playing)
            }
        } finally {
            if (ownsStoredFile) storedFile.delete()
        }
    }

    @Test fun pausedScrubChangesTheRenderedFrameBeforeFingerRelease() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val fixture = InstrumentationRegistry.getArguments().getString("scrub_color_fixture")
        assumeTrue("Requires a local video with six seconds of red followed by six seconds of blue", fixture != null)
        val input = File(instrumentation.targetContext.cacheDir, requireNotNull(fixture))
        assertTrue(input.isFile)
        compose.setContent {
            RecoveryTheme {
                MediaPlayer(input, Modifier.fillMaxWidth().height(268.dp), autoPlay = false,
                    resume = VideoPlayback(0L, false))
            }
        }
        compose.waitUntil(45_000) {
            compose.onAllNodesWithContentDescription("Выключить звук").fetchSemanticsNodes()
                .any { !it.config.contains(SemanticsProperties.Disabled) }
        }
        val frame = compose.onNodeWithTag("video-visible-frame", useUnmergedTree = true)
        val progress = compose.onNodeWithTag("video-progress")
        fun centerColor(): androidx.compose.ui.graphics.Color {
            val pixels = frame.captureToImage().toPixelMap()
            return pixels[pixels.width / 2, pixels.height / 2]
        }
        compose.waitUntil(45_000) { centerColor().red > .7f }
        progress.performTouchInput {
            down(androidx.compose.ui.geometry.Offset(width * .15f, centerY))
            moveTo(androidx.compose.ui.geometry.Offset(width * .78f, centerY))
        }
        try {
            compose.waitUntil(45_000) { centerColor().run { blue > .7f && red < .3f } }
        } finally {
            progress.performTouchInput { up() }
        }
        compose.onNodeWithContentDescription("Воспроизвести видео").assertIsDisplayed()
    }

    @Test fun nativeFramePreviewCanBeCancelledAndOnlyConfirmedFrameIsSaved() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val fixture = InstrumentationRegistry.getArguments().getString("cinema_color_fixture")
        assumeTrue("Requires the blue and red H.264 cinema fixture", fixture != null)
        val input = File(instrumentation.targetContext.cacheDir, requireNotNull(fixture))
        val sha = hash(input)
        val store = LibraryStore.get(instrumentation.targetContext)
        val mediaFile = store.mediaRoot.resolve(sha)
        val ownsMedia = !mediaFile.exists()
        if (ownsMedia) input.copyTo(mediaFile)
        val asset = JSONObject().put("id", "qa-source-video").put("sha256", sha)
            .put("mimeType", "video/mp4").put("role", "CONTENT").put("byteSize", mediaFile.length())
        val entry = LibraryEntry(JSONObject().put("id", "qa-frame-${System.nanoTime()}").put("title", "Кадр")
            .put("attachments", JSONArray().put(asset)))
        store.upsert(entry)
        val request = mutableStateOf<VideoFrameRequest?>(null)
        var saved: JSONObject? = null
        try {
            compose.setContent {
                RecoveryTheme {
                    MediaPlayer(mediaFile, Modifier.fillMaxWidth().height(310.dp), autoPlay = false,
                        resume = VideoPlayback(6_500L, false),
                        playingAllowed = request.value == null,
                        onFrame = { time -> request.value = videoFrameRequest(entry, asset, time) })
                    request.value?.let {
                        VideoFrameCaptureSheet(it, store, onDismiss = { request.value = null }) { frame ->
                            saved = frame
                            request.value = null
                        }
                    }
                }
            }
            fun assertBluePreview() {
                val preview = hasTestTag("video-frame-preview")
                compose.waitUntil(45_000) { compose.onAllNodes(preview).fetchSemanticsNodes().isNotEmpty() }
                val pixels = compose.onNode(preview).captureToImage().toPixelMap()
                val center = pixels[pixels.width / 2, pixels.height / 2]
                assertTrue("The requested 6.5s frame is blue: $center", center.blue > .65f && center.red < .25f)
            }
            val captureButton = compose.onNodeWithContentDescription("Сохранить кадр")
            compose.waitUntil(45_000) {
                compose.onAllNodesWithContentDescription("Сохранить кадр").fetchSemanticsNodes()
                    .any { !it.config.contains(SemanticsProperties.Disabled) }
            }
            captureButton.performClick()
            assertBluePreview()
            val firstRequest = compose.runOnIdle { checkNotNull(request.value) }
            compose.onNodeWithText("Отмена").performClick()
            compose.onNodeWithTag("video-frame-preview").assertDoesNotExist()
            assertEquals(1, store.find(entry.id)?.attachments?.size)
            captureButton.performClick()
            assertBluePreview()
            compose.runOnIdle {
                val reopened = checkNotNull(request.value)
                assertTrue(firstRequest.openingId != reopened.openingId)
                assertEquals(firstRequest.timeMs, reopened.timeMs)
            }
            compose.onNodeWithText("Сохранить кадр").performClick()
            compose.waitUntil(45_000) { saved != null }
            val result = checkNotNull(saved)
            assertEquals(6_500L, result.optLong("sourceTimeMs"))
            assertEquals("FRAME", result.text("role"))
            assertTrue(store.localFile(result)?.isFile == true)
            assertEquals(2, store.find(entry.id)?.attachments?.size)
        } finally {
            store.setDeleted(entry.id, true)
            if (ownsMedia) mediaFile.delete()
        }
    }
}
