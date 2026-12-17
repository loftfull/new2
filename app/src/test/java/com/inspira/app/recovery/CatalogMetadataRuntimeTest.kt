package com.inspira.app.recovery

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h720dp-xhdpi")
class CatalogMetadataRuntimeTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var store: LibraryStore
    @Before fun prepare() { store = LibraryStore(ApplicationProvider.getApplicationContext()) }
    @After fun close() { store.close() }

    private fun entry(): LibraryEntry {
        val bitmap = Bitmap.createBitmap(16, 9, Bitmap.Config.ARGB_8888)
        val bytes = try {
            bitmap.eraseColor(android.graphics.Color.DKGRAY)
            ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        } finally { bitmap.recycle() }
        val temp = store.mediaRoot.resolve("metadata-fixture").apply { writeBytes(bytes) }
        val sha = hash(temp)
        temp.copyTo(store.mediaRoot.resolve(sha), overwrite = true)
        val asset = JSONObject().put("id", "photo").put("sha256", sha).put("fileName", "$sha.png")
            .put("mimeType", "image/png").put("role", "CONTENT").put("byteSize", bytes.size)
        val data = JSONObject().put("id", "metadata-post").put("title", "Практический материал")
            .put("sourceUrl", "https://www.instagram.com/p/MetadataContext/").put("state", "PARTIAL")
            .put("savedAt", System.currentTimeMillis()).put("attachments", JSONArray().put(asset))
        applyTopicSection(data, "Дизайн", "Гайды")
        return LibraryEntry(data)
    }

    @Test fun feedShowsTheFullFittingContextWithoutDisplacingDateOrStatus() {
        val entry = entry()
        val selected = mutableStateOf<String?>(null)
        compose.setContent { Box(Modifier.width(328.dp)) { MaterialTile(entry, store, 1, feedView = true,
            selectedTopic = selected.value) {} } }
        compose.onNodeWithTag("material-source-name-${entry.id}", useUnmergedTree = true).assertTextEquals("Instagram | Дизайн")
        compose.runOnIdle { selected.value = "Дизайн" }
        val label = compose.onNodeWithTag("material-source-name-${entry.id}", useUnmergedTree = true)
        label.assertTextEquals("Instagram | Дизайн | Гайды")
        val date = compose.onNodeWithText("сегодня", useUnmergedTree = true).assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(label.getUnclippedBoundsInRoot().right <= date.left)
        val meta = compose.onNodeWithTag("material-meta-${entry.id}", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val status = compose.onNodeWithTag("material-status-${entry.id}", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue(status.bottom <= meta.top)
        compose.onRoot().captureRoboImage("recovery-catalog-context-feed.png")
    }

    @Test fun compactGridHasNoContextAndLargeTextRowKeepsTheWholeFittingTopic() {
        val entry = entry()
        val columns = mutableStateOf(2)
        val scale = mutableStateOf(1f)
        compose.setContent { CompositionLocalProvider(LocalDensity provides Density(2f, scale.value)) {
            Box(Modifier.width(if (columns.value == 2) 164.dp else 280.dp)) {
                MaterialTile(entry, store, columns.value, selectedTopic = "Дизайн") {}
            }
        } }
        compose.onNodeWithTag("material-source-name-${entry.id}", useUnmergedTree = true).assertTextEquals("Instagram")
        compose.runOnIdle { columns.value = 1; scale.value = 2f }
        compose.onNodeWithTag("material-source-name-${entry.id}", useUnmergedTree = true).assertTextEquals("Instagram | Дизайн")
        val preview = compose.onNodeWithTag("material-preview-${entry.id}", useUnmergedTree = true)
            .assertWidthIsEqualTo(276.dp).getUnclippedBoundsInRoot()
        val title = compose.onNodeWithTag("title-${entry.id}", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue(title.top >= preview.bottom)
        compose.onRoot().captureRoboImage("recovery-catalog-context-large-row.png")
    }

    @Test fun instagramAuthorHeadlineUsesTheOriginalCaptionAndPreservesManualTitles() {
        val source = "https://www.instagram.com/reel/CatalogTitle/"
        val rawTitle = "Ирина on Instagram"
        val description = "#Идеи\nКак отобрать лучшие кадры\nПошаговая инструкция"
        val data = JSONObject().put("id", "author-heading").put("sourceUrl", source).put("title", rawTitle)
            .put("state", "PARTIAL").put("webPublication", JSONObject().put("author", "Ирина").put("description", description))
        val original = LibraryEntry(data)
        val manual = LibraryEntry(JSONObject(data.toString()).put("title", "Моё название").put("recoveryTitleOrigin", "user"))
        val withNoCaption = LibraryEntry(JSONObject(data.toString()).put("webPublication", JSONObject().put("author", "Ирина")))
        val state = mutableStateOf(original)
        compose.setContent { Box(Modifier.width(328.dp)) { MaterialTile(state.value, store, 1, feedView = true) {} } }
        val title = compose.onNodeWithTag("title-${original.id}", useUnmergedTree = true)
        title.assertTextEquals("Как отобрать лучшие кадры")
        val unchanged = original.json.getJSONObject("webPublication").getString("description")
        assertEquals(description, unchanged)
        assertEquals(rawTitle, original.title)
        compose.runOnIdle { state.value = manual }
        title.assertTextEquals("Моё название")
        compose.runOnIdle { state.value = withNoCaption }
        title.assertTextEquals("Reels")
    }
}
