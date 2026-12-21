package com.inspira.app.recovery

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import coil3.imageLoader
import coil3.request.SuccessResult
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.runBlocking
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
class CollectionArtworkTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var context: Context
    private lateinit var store: LibraryStore
    @Before fun setup() {
        context = ApplicationProvider.getApplicationContext()
        store = LibraryStore(context)
    }
    @After fun close() { store.close() }

    private fun image(id: String, color: Int): JSONObject {
        val bitmap = Bitmap.createBitmap(18, 12, Bitmap.Config.ARGB_8888)
        val bytes = try {
            bitmap.eraseColor(color)
            ByteArrayOutputStream().also { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }.toByteArray()
        } finally { bitmap.recycle() }
        val temp = context.cacheDir.resolve("artwork-$id.png").apply { writeBytes(bytes) }
        val sha = hash(temp)
        temp.copyTo(store.mediaRoot.resolve(sha), overwrite = true)
        return JSONObject().put("id", id).put("sha256", sha).put("fileName", "$sha.png")
            .put("mimeType", "image/png").put("role", "CONTENT").put("byteSize", bytes.size)
    }

    private fun entry(id: String, asset: JSONObject) = LibraryEntry(JSONObject().put("id", id)
        .put("title", "Материал $id").put("attachments", JSONArray().put(asset)))

    private fun entries() = listOf(0xFFFF0000.toInt(), 0xFF00AA00.toInt(), 0xFF0000FF.toInt(),
        0xFFFFAA00.toInt(), 0xFFAA00AA.toInt()).mapIndexed { index, color -> entry("member-$index", image("image-$index", color)) }

    private fun warm(entries: List<LibraryEntry>) = runBlocking {
        for (tile in collectionArtworkTiles(entries, store)) {
            assertTrue(context.imageLoader.execute(localPictureRequest(context, tile.file, 540)) is SuccessResult)
        }
    }

    @Test fun artworkUsesFourDistinctVisibleMemberImagesInMemberOrder() {
        val entries = entries()
        val tiles = collectionArtworkTiles(entries, store)
        assertEquals(entries.take(4).map { it.id }, tiles.map { it.entryId })
        assertEquals(4, tiles.map { it.sha256 }.distinct().size)
        assertTrue(tiles.all { it.file.isFile })
    }

    @Test fun artworkUsesNewerMembersEvenWhenMembershipAddsThemAtTheEnd() {
        val original = entries()
        val recent = original.last().apply { json.put("savedAt", 5) }
        assertEquals(listOf(recent.id) + original.take(3).map(LibraryEntry::id),
            collectionArtworkTiles(original, store).map { it.entryId })
    }

    @Test fun missingHiddenSnapshotsAndRepeatedBytesDoNotFillTheMosaic() {
        val red = image("red", 0xFFFF0000.toInt())
        val blue = image("blue", 0xFF0000FF.toInt())
        val hidden = image("hidden", 0xFF00AA00.toInt())
        val missing = JSONObject(red.toString()).put("id", "missing").put("sha256", "a".repeat(64))
        val broken = image("broken", 0xFFFFFFFF.toInt()).also { store.localFile(it)!!.writeText("broken image") }
        val snapshot = image("snapshot", 0xFFFFAA00.toInt()).put("role", "POSTER")
        val hiddenEntry = entry("hidden", hidden).also { it.json.put("recoveryHiddenMedia", JSONArray()
            .put(JSONObject().put("id", hidden.text("id")))) }
        val snapshotEntry = entry("snapshot", snapshot).also { it.json.put("recoverySnapshotAttachmentId", "snapshot") }
        val all = listOf(entry("first", red), entry("same-bytes", JSONObject(red.toString()).put("id", "duplicate")),
            entry("missing", missing), entry("broken", broken), hiddenEntry, snapshotEntry, entry("last", blue))
        assertEquals(listOf("first", "last"), collectionArtworkTiles(all, store).map { it.entryId })
        assertTrue(collectionArtworkTiles(emptyList(), store).isEmpty())
    }

    @Test fun automaticArtworkMeasuresOneTwoThreeAndFourRealTiles() {
        val all = entries()
        warm(all)
        val members = mutableStateOf(all.take(1))
        compose.setContent { CollectionArtwork("Мозаика", CollectionCover(), null, members.value, store, Modifier.size(240.dp, 150.dp)) }
        for (count in 1..4) {
            compose.runOnIdle { members.value = all.take(count) }
            compose.waitUntil(10_000) { compose.onAllNodesWithTag("collection-mosaic-Мозаика-tile-${count - 1}",
                useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("collection-mosaic-Мозаика-tile-$count", useUnmergedTree = true).assertDoesNotExist()
            val first = compose.onNodeWithTag("collection-mosaic-Мозаика-tile-0", useUnmergedTree = true)
            first.assertWidthIsEqualTo(when (count) {
                1 -> 240.dp
                2 -> 146.5.dp
                else -> 119.dp
            })
            first.assertHeightIsEqualTo(if (count < 4) 150.dp else 74.dp)
            compose.onRoot().captureRoboImage("recovery-collection-mosaic-$count.png")
        }
    }

    @Test fun customPhotoAndExplicitPresetOverrideAutomaticMemberMosaic() {
        val entries = entries()
        warm(entries)
        val photo = mutableStateOf(store.localFile(entries.first().cover!!))
        val cover = mutableStateOf(CollectionCover())
        compose.setContent { CollectionArtwork("Медицина", cover.value, photo.value, entries, store, Modifier.size(240.dp, 150.dp)) }
        compose.onNodeWithTag("collection-custom-cover-Медицина", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("collection-mosaic-Медицина", useUnmergedTree = true).assertDoesNotExist()
        compose.runOnIdle { photo.value = null; cover.value = CollectionCover(CoverPreset.Tech, CoverStyle.Mono) }
        compose.onNodeWithTag("collection-preset-cover-Медицина", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("collection-mosaic-Медицина", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun topicArtworkUsesPictogramEvenWhenThemeHasImages() {
        val all = entries().take(2).map { entry ->
            LibraryEntry(JSONObject(entry.json.toString()).put("topic", "Медицина"))
        }
        compose.setContent {
            LibraryCatalog(
                all, all, store, selectedSources = emptyList(), topic = null, columns = 2, feedView = false,
                filters = MaterialFilters(), collectionName = null, query = "", filterToken = "",
                filtering = false, filterError = null, onAdd = {},
                onSource = {}, onTopic = {}, onFilters = {}, onOpen = {},
                sourceDisplayMode = SourceDisplayMode.ICONS, onSourceSettings = {}, illustratedTopics = false,
            )
        }
        compose.onNodeWithTag("topic-icon-Medicine-Медицина", useUnmergedTree = true)
            .assertWidthIsEqualTo(30.dp).assertHeightIsEqualTo(30.dp)
        compose.onNodeWithTag("topic-tile-Медицина").performTouchInput { longClick() }
        compose.onNodeWithTag("import-topic-cover").assertIsDisplayed()
        compose.onNodeWithText("Пиктограммы").performClick()
        compose.onNodeWithText("Иконка темы").assertIsDisplayed()
        compose.onNodeWithText("Дизайн").performClick()
        compose.onNodeWithTag("topic-icon-Design-Медицина", useUnmergedTree = true).assertExists()
        assertEquals(TopicIcon.Design, TopicIconPreferences(context).read()["Медицина"])
        compose.onNodeWithTag("topic-tile-Медицина").performTouchInput { longClick() }
        compose.onNodeWithText("Пиктограммы").performClick()
        compose.onNodeWithText("Автоматически").performClick()
        compose.onNodeWithTag("topic-icon-Medicine-Медицина", useUnmergedTree = true).assertExists()
        assertFalse("Медицина" in TopicIconPreferences(context).read())
        assertEquals(TopicIcon.Medicine, topicAppearance("Медицина").icon)
        compose.onRoot().captureRoboImage("recovery-topic-medicine-icon.png")
    }
}
