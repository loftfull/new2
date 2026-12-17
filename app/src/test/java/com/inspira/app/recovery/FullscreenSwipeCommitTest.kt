package com.inspira.app.recovery

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "ru-rRU-w384dp-h740dp-xhdpi")
class FullscreenSwipeCommitTest {
    @get:Rule val compose = createComposeRule()

    @Test fun verticalSwipeCommitsOnReleaseAndCanReverseOrCancel() {
        val store = LibraryStore(ApplicationProvider.getApplicationContext<Context>())
        val digest = "b".repeat(64)
        val image = Bitmap.createBitmap(80, 100, Bitmap.Config.ARGB_8888)
        store.mediaRoot.resolve(digest).outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        image.recycle()
        val photo = JSONObject().put("id", "photo").put("sha256", digest).put("mimeType", "image/png")
            .put("width", 80).put("height", 100).put("role", "CONTENT")
        val entry = LibraryEntry(JSONObject().put("id", "gesture").put("title", "Материал")
            .put("attachments", JSONArray().put(photo)))
        var switches = 0

        try {
            compose.setContent { FullMedia(entry, store, null, {}, { _, _ -> }, onNextMaterial = { switches++ }) }
            compose.waitUntil(10_000) { compose.onAllNodesWithTag("fullscreen-photo").fetchSemanticsNodes().isNotEmpty() }
            val viewer = compose.onNodeWithTag("fullscreen-media")
            val distance = with(compose.density) { 90.dp.toPx() }
            val delta = Offset(0f, distance)

            viewer.performTouchInput {
                down(center)
                moveTo(center - delta)
            }
            compose.runOnIdle { assertEquals(0, switches) }
            viewer.performTouchInput {
                moveTo(center)
                up()
            }
            compose.runOnIdle { assertEquals(0, switches) }

            viewer.performTouchInput {
                down(center)
                moveTo(center - delta)
                cancel()
            }
            compose.runOnIdle { assertEquals(0, switches) }

            viewer.performTouchInput {
                down(center)
                moveTo(center + delta)
                up()
            }
            compose.runOnIdle { assertEquals(0, switches) }

            viewer.performTouchInput {
                down(center)
                moveTo(center - delta)
                up()
            }
            compose.runOnIdle { assertEquals(1, switches) }
        } finally {
            store.mediaRoot.resolve(digest).delete()
            store.close()
        }
    }

    @Test fun aMixedCarouselKeepsThePhotoFrameAndControlsUntilThePageSettles() {
        val store = LibraryStore(ApplicationProvider.getApplicationContext<Context>())
        val photoDigest = "c".repeat(64)
        val videoDigest = "d".repeat(64)
        val image = Bitmap.createBitmap(80, 100, Bitmap.Config.ARGB_8888)
        val photoFile = store.mediaRoot.resolve(photoDigest)
        val videoFile = store.mediaRoot.resolve(videoDigest)
        photoFile.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        image.recycle()
        videoFile.writeBytes(byteArrayOf(1, 2, 3))
        val photo = JSONObject().put("id", "photo").put("sha256", photoDigest).put("mimeType", "image/png")
            .put("width", 80).put("height", 100).put("role", "CONTENT")
        val video = JSONObject().put("id", "video").put("sha256", videoDigest).put("mimeType", "video/mp4")
            .put("width", 80).put("height", 100).put("role", "CONTENT")
        val entry = LibraryEntry(JSONObject().put("id", "mixed").put("title", "Карусель")
            .put("attachments", JSONArray().put(photo).put(video)))

        try {
            compose.setContent { FullMedia(entry, store, null, {}, { _, _ -> }, playingAllowed = false) }
            compose.waitUntil(10_000) { compose.onAllNodesWithTag("fullscreen-photo").fetchSemanticsNodes().isNotEmpty() }
            val photoNode = compose.onNodeWithTag("fullscreen-photo")
            val viewer = compose.onNodeWithTag("fullscreen-media")
            compose.onNodeWithTag("top-gap").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            val toolbar = compose.onNodeWithTag("photo-controls").assertIsDisplayed()
            val beforeDrag = photoNode.fetchSemanticsNode().boundsInRoot
            assertTrue(beforeDrag.bottom <= toolbar.fetchSemanticsNode().boundsInRoot.top + 1f)
            viewer.performTouchInput {
                down(Offset(width * .84f, centerY))
                moveTo(Offset(width * .16f, centerY), delayMillis = 200)
            }
            val duringDrag = photoNode.fetchSemanticsNode().boundsInRoot
            assertTrue("The photo is displaced but remains partly visible", duringDrag.width > 0 && duringDrag.width < beforeDrag.width)
            assertEquals(beforeDrag.height, duringDrag.height, 1f)
            compose.onNodeWithTag("photo-controls").assertIsDisplayed()
            viewer.performTouchInput { up() }
            compose.onNodeWithTag("video-picture").assertIsDisplayed()
            compose.onNodeWithTag("photo-controls").assertDoesNotExist()
        } finally {
            photoFile.delete()
            videoFile.delete()
            store.close()
        }
    }
}
