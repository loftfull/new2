package com.inspira.app.recovery

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk=[35],qualifiers="ru-rRU-w384dp-h740dp-xhdpi")
class MaterialNavigationTest {
    @get:Rule val compose = createComposeRule()
    @Before fun warmNativeGraphics() { Bitmap.createBitmap(1,1,Bitmap.Config.ARGB_8888).recycle() }

    @Test fun shortVerticalMaterialSwipeKeepsOneViewerAndRespectsTopicScope() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = LibraryStore(context)
        fun entry(id: String, topic: String, color: Int): LibraryEntry {
            val bitmap = Bitmap.createBitmap(80, 100, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
            val tmp = java.io.File.createTempFile("navigation", ".png", store.mediaRoot)
            tmp.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }; bitmap.recycle()
            val sha = hash(tmp); tmp.renameTo(store.mediaRoot.resolve(sha))
            return LibraryEntry(JSONObject().put("id",id).put("title",id).put("topic",topic)
                .put("attachments",JSONArray().put(JSONObject().put("id","image-$id").put("sha256",sha)
                    .put("role","CONTENT").put("mimeType","image/png").put("width",80).put("height",100))))
        }
        val first = entry("Первый", "Одна тема", android.graphics.Color.BLUE)
        val skipped = entry("Другая тема", "Другая тема", android.graphics.Color.RED)
        val last = entry("Последний", "Одна тема", android.graphics.Color.GREEN)
        try {
            compose.setContent { RecoveryDetail(listOf(first,skipped,last),first.id,store,{},{},{},{},{},{},{}) }
            compose.onNodeWithTag("inline-media-${first.id}").performTouchInput { click() }
            val viewer = compose.onNodeWithTag("fullscreen-media")
            val insideViewer = hasAnyAncestor(hasTestTag("fullscreen-media"))
            val viewerId = viewer.fetchSemanticsNode().id
            val distance = with(compose.density) { 56f * density }
            viewer.performTouchInput { swipe(center + Offset(0f,distance/2),center - Offset(0f,distance/2),120) }
            val lastPhoto = insideViewer and hasContentDescription("Последний")
            compose.waitUntil(10_000) { compose.onAllNodes(lastPhoto, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(lastPhoto, useUnmergedTree = true).assertIsDisplayed()
            assertEquals("Material switching must retain the same fullscreen surface",viewerId,viewer.fetchSemanticsNode().id)
            viewer.performTouchInput { swipe(center - Offset(0f,distance/2),center + Offset(0f,distance/2),120) }
            val firstPhoto = insideViewer and hasContentDescription("Первый")
            compose.waitUntil(10_000) { compose.onAllNodes(firstPhoto, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(firstPhoto, useUnmergedTree = true).assertIsDisplayed()
        } finally { store.close() }
    }

    @Test fun neighboringVideoPagesDoNotCreateExtraPlaybackSurfaces() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = LibraryStore(context)
        val files = (0..2).map { index -> store.mediaRoot.resolve((index + 1).toString().repeat(64)).apply { writeBytes(byteArrayOf(1, 2, 3)) } }
        val entries = files.mapIndexed { index, file -> LibraryEntry(JSONObject().put("id","video-$index").put("title","Видео $index")
            .put("attachments",JSONArray().put(JSONObject().put("id","clip-$index").put("sha256",file.name)
                .put("role","CONTENT").put("mimeType","video/mp4").put("width",100).put("height",160)))) }
        try {
            compose.setContent { RecoveryDetail(entries,entries[1].id,store,{},{},{},{},{},{},{}) }
            compose.onAllNodesWithTag("video-picture",useUnmergedTree=true).assertCountEquals(1)
            compose.onNodeWithTag("detail-material-pages").assertIsDisplayed()
        } finally { files.forEach { it.delete() }; store.close() }
    }

    @Test fun carouselPhotoShowsPreservedSourceAndOpensOnlyOnTap() {
        val sha = "a".repeat(64)
        val url = "https://example.org/source-photo"
        val asset = JSONObject().put("id","combined").put("sha256",sha).put("recoveryCarouselOrigin",
            JSONObject().put("materialId","original").put("attachmentId","photo").put("sha256",sha)
                .put("title","Исходная публикация").put("url",url))
        compose.setContent { CarouselPhotoOriginLabel(asset) }
        compose.onNodeWithText("Источник · Исходная публикация").assertIsDisplayed().performClick()
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val intent = org.robolectric.Shadows.shadowOf(app).nextStartedActivity
        assertEquals(android.content.Intent.ACTION_VIEW,intent.action)
        assertEquals(url,intent.dataString)
    }

    @Test fun navigationGestureRejectsPinchZoomAndHorizontalCarousel() {
        assertEquals(1, fullscreenSwipeDirection(5f,-56f,1f,48f))
        assertNull(fullscreenSwipeDirection(75f,-56f,1f,48f))
        assertNull(fullscreenSwipeDirection(0f,-80f,2f,48f))
        assertNull(fullscreenSwipeDirection(0f,-30f,1f,48f))
    }
}
