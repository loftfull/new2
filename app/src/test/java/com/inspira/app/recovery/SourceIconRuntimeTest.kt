package com.inspira.app.recovery

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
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
class SourceIconRuntimeTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var context: Context
    private lateinit var store: LibraryStore
    @Before fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.cacheDir.resolve("source-icons").deleteRecursively()
        CatalogSourcePreferences(context).mode = SourceDisplayMode.ICONS
        store = LibraryStore(context)
    }
    @After fun close() { store.close() }

    private fun photoEntry(): LibraryEntry {
        val bitmap = Bitmap.createBitmap(32, 18, Bitmap.Config.ARGB_8888)
        val bytes = try {
            bitmap.eraseColor(android.graphics.Color.BLUE)
            ByteArrayOutputStream().also { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }.toByteArray()
        } finally { bitmap.recycle() }
        val temp = context.cacheDir.resolve("source-icon-card.png").apply { writeBytes(bytes) }
        val digest = hash(temp)
        temp.copyTo(store.mediaRoot.resolve(digest), overwrite = true)
        val asset = JSONObject().put("id", "photo").put("sha256", digest).put("fileName", "$digest.png")
            .put("mimeType", "image/png").put("role", "CONTENT").put("byteSize", bytes.size)
        return LibraryEntry(JSONObject().put("id", "source-card").put("title", "Проверка широкой обложки")
            .put("sourceUrl", "https://article.example/private/item?token=secret").put("state", "READY")
            .put("attachments", JSONArray().put(asset)))
    }

    @Test fun rowCoverUsesCompactDimensionsAndSourceMetadataHasIconAndName() {
        val entry = photoEntry()
        val hint = "В заголовке · ${entry.sourceLabel()}"
        compose.setContent { Box(Modifier.width(328.dp)) {
            MaterialTile(entry, store, 1, searchHint = hint) {}
        } }
        compose.onNodeWithTag("material-preview-${entry.id}", useUnmergedTree = true)
            .assertWidthIsEqualTo(108.dp).assertHeightIsEqualTo(71.5.dp)
        compose.onNodeWithContentDescription(entry.sourceLabel(), useUnmergedTree = true)
            .assertContentDescriptionEquals(entry.sourceLabel()).assertWidthIsEqualTo(14.dp)
        compose.onNodeWithTag("material-source-name-${entry.id}", useUnmergedTree = true)
            .assertTextEquals(entry.catalogSourceName())
        compose.onNodeWithText("В заголовке", useUnmergedTree = true).assertContentDescriptionEquals(hint)
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription(entry.readerTitle, useUnmergedTree = true)
            .fetchSemanticsNodes().isNotEmpty() }
        compose.onRoot().captureRoboImage("recovery-wide-row-source-icon.png")
    }

    @Test fun iconSourceRailKeepsNamedSelectionAndExposesItsLabelOnLongPress() {
        val selected = mutableStateOf<String?>(null)
        val sources = listOf(CatalogSource(ALL_CATALOG_SOURCES, 4), CatalogSource("Instagram", 2),
            CatalogSource("YouTube", 1), CatalogSource("web:news.example", 1), CatalogSource("Internet", 1))
        compose.setContent {
            RecoveryTheme {
                SourceDock(sources, selected.value, SourceDisplayMode.ICONS, SourceIconShape.ROUND,
                    listOf("Instagram", "YouTube"), {}, { selected.value = it.takeUnless { it == selected.value } }, {})
            }
        }
        val instagram = compose.onNodeWithTag("catalog-source-Instagram")
        instagram.assertContentDescriptionEquals("Instagram").assertHeightIsAtLeast(48.dp).performClick()
        instagram.assertIsSelected()
        assertEquals("Instagram", selected.value)
        compose.onNodeWithText("Instagram").assertDoesNotExist()
        compose.onNodeWithTag("catalog-source-web:news.example").assertDoesNotExist()
        compose.onRoot().captureRoboImage("recovery-source-icon-rail.png")
        instagram.performSemanticsAction(SemanticsActions.OnLongClick) { assertTrue(it()) }
        compose.onNodeWithTag("source-tooltip-Instagram").assertIsDisplayed()
        compose.onNodeWithText("Instagram").assertIsDisplayed()
        compose.onNodeWithTag("source-tooltip-Instagram").captureRoboImage("recovery-source-icon-tooltip.png")
    }

    @Test fun renderingAnUnknownSourceNeverStartsOrPopulatesItsNetworkCache() {
        compose.setContent { SourceIcon("web:render-only.example", originUrl = "https://render-only.example/private?q=secret",
            accessibilityLabel = "render-only.example") }
        compose.onNodeWithContentDescription("render-only.example").assertExists()
        compose.waitForIdle()
        assertTrue(context.cacheDir.resolve("source-icons").listFiles().isNullOrEmpty())
    }
}
