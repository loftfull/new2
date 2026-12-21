package com.inspira.app.recovery

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h640dp-xhdpi")
class VideoFrameCaptureTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var store: LibraryStore
    private lateinit var original: JSONObject
    private lateinit var originalFile: File
    private lateinit var capture: VideoFrameRequest

    @Before fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        store = LibraryStore(context)
        val id = store.saveUrl("https://example.org/local-video")
        val input = File.createTempFile("frame-source-", ".mp4", context.cacheDir)
        try {
            input.writeText("immutable fixture video bytes")
            val digest = hash(input)
            originalFile = store.mediaRoot.resolve(digest)
            input.copyTo(originalFile, overwrite = true)
            original = JSONObject().put("id", "source-video").put("sha256", digest)
                .put("mimeType", "video/mp4").put("role", "CONTENT").put("byteSize", originalFile.length())
            store.attachFiles(id, listOf(original))
            capture = videoFrameRequest(store.find(id)!!, original, 1_250)
        } finally {
            input.delete()
        }
    }

    @After fun close() { store.close() }

    @Test fun cancelAfterPreviewLeavesLibraryAndFilesUntouchedAndSavingTheRetryAddsOneFrame() {
        val filesBefore = storedFiles()
        val sourceBefore = store.find(capture.entryId)!!.json.toString()
        var request by mutableStateOf<VideoFrameRequest?>(capture)
        var saved: JSONObject? = null
        compose.setContent {
            RecoveryTheme {
                request?.let {
                    VideoFrameCaptureSheet(it, store, onDismiss = { request = null }, onSaved = { frame ->
                        saved = frame
                        request = null
                    }, decode = { _, _ -> sampleFrame() })
                }
            }
        }
        waitForPreview()
        compose.onNodeWithText("Кадр видео · 0:01").assertIsDisplayed()
        compose.onNodeWithText("Отмена").performClick()
        compose.onNodeWithText("Кадр видео · 0:01").assertDoesNotExist()
        assertEquals(filesBefore, storedFiles())
        assertEquals(sourceBefore, store.find(capture.entryId)!!.json.toString())

        compose.runOnIdle {
            request = videoFrameRequest(store.find(capture.entryId)!!, original, capture.timeMs)
        }
        compose.onNodeWithText("Кадр видео · 0:01").assertIsDisplayed()
        waitForPreview()
        compose.onNodeWithText("Сохранить кадр").performClick()
        compose.waitUntil(10_000) { store.find(capture.entryId)!!.attachments.size == 2 }
        compose.onNodeWithText("Кадр видео · 0:01").assertDoesNotExist()
        compose.runOnIdle { assertNotNull(saved) }
        val entry = store.find(capture.entryId)!!
        val frame = entry.attachments.single { it.text("role") == "FRAME" }
        assertEquals("source-video", frame.text("sourceAttachmentId"))
        assertEquals(original.text("sha256"), frame.text("sourceSha256"))
        assertEquals(1_250, frame.optInt("sourceTimeMs"))
        assertEquals(original.toString(), entry.content.single().toString())
        assertEquals("Видео", entry.format)
        assertEquals(1, store.entries.value.size)
        assertEquals(listOf(frame.text("id")), galleryAssets(entry, frame.text("id")).map { it.text("id") })
        assertEquals(original.text("sha256"), hash(originalFile))
        val decoded = BitmapFactory.decodeFile(store.localFile(frame)!!.path)
        try {
            assertEquals(Color.BLUE, decoded.getPixel(0, 0))
        } finally { decoded.recycle() }
        val bitmap = sampleFrame()
        try {
            assertEquals(frame.text("id"), store.saveVideoFrame(capture, bitmap).text("id"))
        } finally { bitmap.recycle() }
        assertEquals(filesBefore + frame.text("sha256"), storedFiles())
    }

    @Test fun cancelDuringDecodeCannotCommitThePendingFrame() {
        val entered = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val finished = CountDownLatch(1)
        val filesBefore = storedFiles()
        var open by mutableStateOf(true)
        compose.setContent {
            RecoveryTheme {
                if (open) VideoFrameCaptureSheet(capture, store, onDismiss = { open = false },
                    onSaved = { error("Cancellation unexpectedly saved a frame") }, decode = { _, _ ->
                        entered.countDown()
                        try {
                            check(resume.await(10, TimeUnit.SECONDS))
                            sampleFrame()
                        } finally { finished.countDown() }
                    })
            }
        }
        try {
            compose.waitUntil(10_000) { entered.count == 0L }
            compose.onNodeWithText("Отмена").performClick()
            compose.onNodeWithText("Кадр видео · 0:01").assertDoesNotExist()
        } finally {
            resume.countDown()
        }
        compose.waitUntil(10_000) { finished.count == 0L }
        assertEquals(filesBefore, storedFiles())
        assertEquals(1, store.find(capture.entryId)!!.attachments.size)
    }

    @Test fun interruptedSaveCleansPngAndHiddenSourceRejectsThePreview() {
        val bitmap = sampleFrame()
        val filesBefore = storedFiles()
        try {
            assertThrows(CancellationException::class.java) {
                store.saveVideoFrame(capture, bitmap) { throw CancellationException() }
            }
            assertEquals(filesBefore, storedFiles())
            store.hideMedia(capture.entryId, capture.attachmentId)
            assertThrows(IllegalStateException::class.java) {
                store.previewVideoFrame(capture) { _, _ -> error("Hidden source was decoded") }
            }
            assertEquals(filesBefore, storedFiles())
            assertEquals(1, store.find(capture.entryId)!!.attachments.size)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    @Config(qualifiers = "w568dp-h320dp-land-xhdpi")
    fun shortLandscapeKeepsBothActionsVisibleAtLargeTextSize() {
        compose.setContent {
            RecoveryTheme {
                val density = androidx.compose.ui.platform.LocalDensity.current
                androidx.compose.runtime.CompositionLocalProvider(
                    androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density, 1.8f),
                ) {
                    VideoFrameCaptureSheet(capture, store, onDismiss = {}, onSaved = {}, decode = { _, _ -> sampleFrame() })
                }
            }
        }
        waitForPreview()
        compose.onNodeWithText("Отмена").assertIsDisplayed()
        compose.onNodeWithText("Сохранить кадр").assertIsDisplayed()
    }

    private fun waitForPreview() =
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("video-frame-preview").fetchSemanticsNodes().isNotEmpty() }

    private fun sampleFrame() = Bitmap.createBitmap(160, 100, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }

    private fun storedFiles() = store.mediaRoot.listFiles().orEmpty().map(File::getName).toSet()
}
