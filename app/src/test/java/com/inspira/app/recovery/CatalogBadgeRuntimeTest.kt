package com.inspira.app.recovery

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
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
class CatalogBadgeRuntimeTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var store: LibraryStore

    @Before fun prepare() { store = LibraryStore(ApplicationProvider.getApplicationContext()) }
    @After fun close() { store.close() }

    private fun image(id: String, color: Int, role: String = "CONTENT", width: Int = 12, height: Int = 8): JSONObject {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val bytes = try {
            bitmap.eraseColor(color)
            ByteArrayOutputStream().also { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }.toByteArray()
        } finally { bitmap.recycle() }
        val temporary = store.mediaRoot.resolve("badge-$id").apply { writeBytes(bytes) }
        val digest = hash(temporary)
        val file = store.mediaRoot.resolve(digest)
        if (file.exists()) temporary.delete() else assertTrue(temporary.renameTo(file))
        return JSONObject().put("id", id).put("fileName", "$digest.png").put("sha256", digest)
            .put("byteSize", bytes.size).put("width", width).put("height", height)
            .put("mimeType", "image/png").put("role", role)
    }

    private fun carousel(): LibraryEntry {
        val images = listOf(image("red", android.graphics.Color.RED), image("blue", android.graphics.Color.BLUE))
        return LibraryEntry(JSONObject().put("id", "badge-carousel").put("title", "Проверка метаданных")
            .put("sourceUrl", "https://www.instagram.com/p/CatalogBadges/").put("state", "READY")
            .put("attachments", JSONArray(images)).put("webPublication", JSONObject()
                .put("instagramKind", "CAROUSEL").put("instagramExpectedAssets", 2)
                .put("instagramOriginalIds", JSONArray(images.map { it.text("id") }))))
    }

    private fun settledPreview(entry: LibraryEntry) {
        compose.waitUntil(10_000) {
            compose.onAllNodesWithContentDescription(entry.readerTitle, useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
    }

    @Test fun feedPairsPortraitsAndShowsLandscapeAtFullWidth() {
        val first = catalogPhoto("first", 120, 160)
        val second = catalogPhoto("second", 90, 160)
        val wide = catalogPhoto("wide", 160, 90)
        val solo = catalogPhoto("solo", 100, 150)
        val materials = listOf(first, second, wide, solo)
        showCatalog(materials, feed = true)

        val left = previewBounds(first)
        val right = previewBounds(second)
        assertEquals(left.top, right.top)
        assertEquals(left.bottom.value, right.bottom.value, 5f)
        assertTrue(left.right < right.left)
        assertEquals(.75f, previewRatio(first), .02f)
        assertEquals(9f / 16f, previewRatio(second), .02f)

        compose.onNodeWithTag("material-grid").performScrollToNode(hasTestTag("material-wide"))
        val landscape = previewBounds(wide)
        assertEquals(left.left, landscape.left)
        assertEquals(right.right, landscape.right)
        assertEquals(16f / 9f, previewRatio(wide), .02f)
        compose.onNodeWithTag("material-grid").performScrollToNode(hasTestTag("material-solo"))
        assertEquals((landscape.right - landscape.left).value / 2f, (previewBounds(solo).right - previewBounds(solo).left).value, 1f)
        assertEquals(2f / 3f, previewRatio(solo), .02f)
        compose.onRoot().captureRoboImage("recovery-feed-native-proportions.png")
    }

    @Test fun automaticCatalogKeepsSourceGeometryAcrossThreeColumns() {
        val first = catalogPhoto("auto-first", 90, 160)
        val second = catalogPhoto("auto-second", 120, 160)
        val third = catalogPhoto("auto-third", 100, 150)
        showCatalog(listOf(first, second, third), feed = false)
        val left = previewBounds(first)
        val center = previewBounds(second)
        val right = previewBounds(third)
        assertEquals(left.top, center.top)
        assertEquals(center.top, right.top)
        assertTrue(left.right < center.left && center.right < right.left)
        assertEquals(9f / 16f, previewRatio(first), .02f)
        assertEquals(.75f, previewRatio(second), .02f)
        assertEquals(2f / 3f, previewRatio(third), .02f)
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasContentDescription(first.readerTitle) and
                hasAnyAncestor(hasTestTag("material-preview-${first.id}")), useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        val bitmap = compose.onNodeWithTag("material-preview-${first.id}", useUnmergedTree = true)
            .captureToImage().asAndroidBitmap()
        assertEquals(android.graphics.Color.BLUE, bitmap.getPixel(bitmap.width / 2, 5))
        assertEquals(android.graphics.Color.BLUE, bitmap.getPixel(bitmap.width / 2, bitmap.height - 5))
        compose.onRoot().captureRoboImage("recovery-auto-native-proportions.png")
    }

    @Test fun catalogUsesLocalCoverGeometryForLandscapeShorts() {
        val cover = image("wide-short", android.graphics.Color.GREEN, "POSTER", width = 160, height = 90)
        val entry = LibraryEntry(JSONObject().put("id", "wide-short").put("state", "PARTIAL")
            .put("sourceUrl", "https://www.youtube.com/shorts/dQw4w9WgXcQ").put("attachments", JSONArray().put(cover)))
        assertEquals(16f / 9f, entry.catalogCoverMedia(store).planningRatio ?: 0f, .01f)
    }

    @Test fun feedCarouselResizesToTheSettledSlideAndOpensIt() {
        val landscape = image("wide-slide", android.graphics.Color.GREEN, width = 160, height = 90)
        val portrait = image("tall-slide", android.graphics.Color.RED, width = 90, height = 160)
        val carousel = LibraryEntry(JSONObject().put("id", "mixed-feed-carousel").put("state", "READY")
            .put("title", "Карусель двух форматов").put("attachments", JSONArray().put(landscape).put(portrait)))
        var selected: String? = null
        showCatalog(listOf(carousel), feed = true, onOpenSlide = { _, id -> selected = id })
        val pager = compose.onNodeWithTag("feed-carousel-${carousel.id}", useUnmergedTree = true)
        assertEquals(16f / 9f, previewRatio(carousel), .02f)
        pager.performTouchInput { swipeLeft() }
        pager.assert(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription, "Слайд 2 из 2"))
        assertEquals(9f / 16f, previewRatio(carousel), .02f)
        compose.onNodeWithTag("feed-carousel-slide-tall-slide", useUnmergedTree = true).performClick()
        compose.runOnIdle { assertEquals("tall-slide", selected) }
    }

    @Test fun legacyMaxLogosUseAlignedCompactSourceCards() {
        fun legacy(id: String): LibraryEntry {
            val logo = image(id, android.graphics.Color.BLUE, "POSTER")
                .put("originUrl", "https://max.ru/s/img/og-logo.png")
            return LibraryEntry(JSONObject().put("id", id).put("state", "PARTIAL")
                .put("sourceUrl", "https://max.ru/c/-78461781216518/$id")
                .put("title", "MAX — быстрое и легкое приложение").put("attachments", JSONArray().put(logo)))
        }
        val wide = catalogPhoto("layout-reference", 160, 90)
        val first = legacy("first-max")
        val second = legacy("second-max")
        showCatalog(listOf(first, wide, second), feed = true)
        val landscape = previewBounds(wide)
        val left = compose.onNodeWithTag("material-substitute-first-max", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val right = compose.onNodeWithTag("material-substitute-second-max", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue(left.top >= landscape.bottom)
        assertEquals(left.top, right.top)
        assertEquals(left.bottom, right.bottom)
        assertEquals((landscape.bottom - landscape.top).value / 2f, (left.bottom - left.top).value, 2f)
        compose.onNodeWithTag("material-preview-first-max", useUnmergedTree = true).assertDoesNotExist()
        assertEquals(1, first.attachments.size)
    }

    private fun catalogPhoto(id: String, width: Int, height: Int): LibraryEntry = LibraryEntry(JSONObject()
        .put("id", id).put("title", "Материал $id").put("state", "READY")
        .put("attachments", JSONArray().put(image(id, android.graphics.Color.BLUE, width = width, height = height))))

    private fun showCatalog(materials: List<LibraryEntry>, feed: Boolean, onOpenSlide: ((String, String) -> Unit)? = null) {
        compose.setContent {
            RecoveryTheme {
                LibraryCatalog(materials, materials, store, emptyList(), null, if (feed) 1 else AutomaticCatalogColumns, feed,
                    MaterialFilters(), null, "", "", false, null, onAdd = {}, onSource = {}, onTopic = {},
                    onFilters = {}, onOpen = {}, onOpenSlide = onOpenSlide, sourceDisplayMode = SourceDisplayMode.ICONS, onSourceSettings = {})
            }
        }
    }

    private fun previewBounds(entry: LibraryEntry) =
        compose.onNodeWithTag("material-preview-${entry.id}", useUnmergedTree = true).getUnclippedBoundsInRoot()

    private fun previewRatio(entry: LibraryEntry): Float {
        val bounds = previewBounds(entry)
        return (bounds.right - bounds.left) / (bounds.bottom - bounds.top)
    }

    @Test fun instagramPosterFitsInTheCatalogWithoutClippingTheFrame() {
        val poster = image("portrait", android.graphics.Color.RED, "POSTER", width = 90, height = 160)
        val entry = LibraryEntry(JSONObject().put("id", "portrait-preview").put("title", "Вертикальная обложка")
            .put("sourceUrl", "https://www.instagram.com/p/PortraitPoster/").put("state", "PARTIAL")
            .put("attachments", JSONArray().put(poster)))
        compose.setContent {
            Box(Modifier.width(328.dp)) { MaterialTile(entry, store, 1, feedView = true) {} }
        }
        settledPreview(entry)
        val bitmap = compose.onNodeWithTag("material-preview-${entry.id}", useUnmergedTree = true)
            .captureToImage().asAndroidBitmap()
        val y = bitmap.height / 2
        assertEquals(android.graphics.Color.RED, bitmap.getPixel(bitmap.width / 2, y))
        assertTrue(bitmap.getPixel(bitmap.width / 8, y) != android.graphics.Color.RED)
        assertTrue("The cover fills the feed width while the download-only poster fits inside",
            kotlin.math.abs(bitmap.width.toFloat() / bitmap.height - 16f / 9f) < .02f)
        compose.onRoot().captureRoboImage("recovery-instagram-whole-poster.png")
    }

    @Test fun previewsUseTheSelectedCatalogGeometryAndTheFramingEditorMatchesIt() {
        val portrait = image("original-portrait", android.graphics.Color.BLUE, width = 90, height = 160)
        val entry = LibraryEntry(JSONObject().put("id", "portrait-original").put("title", "Вертикальное фото")
            .put("sourceUrl", "https://www.instagram.com/p/PortraitOriginal/").put("state", "READY")
            .put("attachments", JSONArray().put(portrait)))
        val mode = mutableIntStateOf(0)
        compose.setContent {
            Box(Modifier.width(328.dp)) {
                MaterialTile(entry, store, mode.intValue.coerceAtLeast(1), feedView = mode.intValue == 0, onEdit = {}) {}
            }
        }
        val preview = compose.onNodeWithTag("material-preview-${entry.id}", useUnmergedTree = true)
        for ((view, expectedRatio) in listOf(0 to 16f / 9f, 1 to .72f, 2 to .72f, 3 to .84f)) {
            compose.runOnIdle { mode.intValue = view }
            settledPreview(entry)
            val bitmap = preview.captureToImage().asAndroidBitmap()
            assertTrue(kotlin.math.abs(bitmap.width.toFloat() / bitmap.height - expectedRatio) < .02f)
            assertEquals(android.graphics.Color.BLUE, bitmap.getPixel(bitmap.width / 2, bitmap.height / 2))
            assertEquals(view == 0, bitmap.getPixel(bitmap.width / 16, bitmap.height / 2) == android.graphics.Color.BLUE)
            val card = compose.onNodeWithTag("material-${entry.id}").getUnclippedBoundsInRoot()
            val menu = compose.onNodeWithTag("material-edit-${entry.id}", useUnmergedTree = true).getUnclippedBoundsInRoot()
            assertEquals(if (view == 1) 2.dp else 0.dp, card.right - menu.right)
            if (view == 0) {
                val cover = preview.getUnclippedBoundsInRoot()
                assertEquals(card.left, cover.left)
                assertEquals(card.right, cover.right)
                assertEquals("The edit button is in the top right of the preview", cover.top, menu.top)
            }
            assertEquals(48.dp, menu.right - menu.left)
            assertEquals(48.dp, menu.bottom - menu.top)
            if (view == 1) {
                val cover = preview.getUnclippedBoundsInRoot()
                assertEquals(2.dp, cover.left - card.left)
                assertEquals(108.dp, cover.right - cover.left)
            }
        }
        preview.performTouchInput { longClick() }
        val viewport = compose.onNodeWithTag("image-framing-viewport", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue(kotlin.math.abs((viewport.right - viewport.left) / (viewport.bottom - viewport.top) - .84f) < .02f)
    }

    @Test fun countAndTypeLiveTogetherInLowerRightCornerForTwoColumnsRowsAndFeed() {
        val entry = carousel()
        val columns = mutableIntStateOf(2)
        val feed = mutableStateOf(false)
        compose.setContent {
            Box(Modifier.width(if (columns.intValue == 2) 164.dp else 328.dp)) {
                MaterialTile(entry, store, columns.intValue, feed.value) {}
            }
        }
        for ((count, isFeed) in listOf(2 to false, 1 to false, 1 to true)) {
            compose.runOnIdle { columns.intValue = count; feed.value = isFeed }
            settledPreview(entry)
            compose.onNodeWithTag("material-kind-${entry.id}", useUnmergedTree = true).assertDoesNotExist()
            compose.onNodeWithTag("material-measure-${entry.id}", useUnmergedTree = true).assertDoesNotExist()
            compose.onNodeWithTag("material-cover-kind-${entry.id}", useUnmergedTree = true)
                .assertContentDescriptionEquals("Тип публикации: Карусель")
            val measure = compose.onNodeWithTag("material-cover-measure-${entry.id}", useUnmergedTree = true)
            if (isFeed) measure.assertTextEquals("1/2").assertContentDescriptionEquals("Слайд 1 из 2")
            else measure.assertTextEquals("2").assertContentDescriptionEquals("2 вложения")
            val preview = compose.onNodeWithTag("material-preview-${entry.id}", useUnmergedTree = true).getUnclippedBoundsInRoot()
            val badge = measure.getUnclippedBoundsInRoot()
            val type = compose.onNodeWithTag("material-cover-kind-${entry.id}", useUnmergedTree = true).getUnclippedBoundsInRoot()
            assertTrue("Count follows type", badge.left >= type.right)
            assertTrue("Badge stays close to the bottom-right edge", preview.right - badge.right in 0.dp..12.dp &&
                preview.bottom - badge.bottom in 0.dp..12.dp)
            compose.onRoot().captureRoboImage("recovery-badges-${if (isFeed) "feed" else count.toString()}.png")
        }
    }

    @Test fun threeColumnOverlayKeepsSmallerBackgroundWithoutDuplicateFooterBadges() {
        val entry = carousel()
        var opened = false
        compose.setContent { Box(Modifier.width(104.dp)) { MaterialTile(entry, store, 3) { opened = true } } }
        settledPreview(entry)
        compose.onNodeWithTag("material-cover-kind-${entry.id}", useUnmergedTree = true)
            .assertWidthIsEqualTo(10.dp).assertHeightIsEqualTo(10.dp)
        val count = compose.onNodeWithTag("material-cover-measure-${entry.id}", useUnmergedTree = true)
        count.assertTextEquals("2").assertContentDescriptionEquals("2 вложения")
        val countBounds = count.getUnclippedBoundsInRoot()
        assertTrue("Compact count background", (countBounds.bottom - countBounds.top) <= 13.dp)
        compose.onNodeWithTag("material-kind-${entry.id}", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("material-measure-${entry.id}", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("material-${entry.id}").performClick()
        assertTrue(opened)
        compose.onRoot().captureRoboImage("recovery-badges-three-columns.png")
    }

    @Test fun singleReelDurationFollowsTypeOnCover() {
        val poster = image("poster", android.graphics.Color.RED, "POSTER")
        // Availability fixture: positive local bytes and matching persisted size; player codec tests are separate.
        val videoFixture = store.mediaRoot.resolve("badge-video-fixture").apply { writeBytes("local video availability fixture".toByteArray()) }
        val videoHash = hash(videoFixture)
        videoFixture.copyTo(store.mediaRoot.resolve(videoHash), overwrite = true)
        val video = JSONObject().put("id", "video").put("role", "CONTENT")
            .put("mimeType", "video/mp4").put("durationMs", 83_000)
            .put("width", 8).put("height", 12)
            .put("sha256", videoHash).put("fileName", "$videoHash.mp4").put("byteSize", videoFixture.length())
        val entry = LibraryEntry(JSONObject().put("id", "badge-video").put("title", "Видео")
            .put("sourceUrl", "https://www.instagram.com/reel/CatalogVideo/").put("state", "PARTIAL")
            .put("attachments", JSONArray().put(poster).put(video)))
        val frameBitmap = Bitmap.createBitmap(8, 12, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.GREEN) }
        val clipPath = store.mediaRoot.resolve(videoHash).path
        org.robolectric.shadows.ShadowMediaMetadataRetriever.addMetadata(
            clipPath, android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH, "8")
        org.robolectric.shadows.ShadowMediaMetadataRetriever.addMetadata(
            clipPath, android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT, "12")
        org.robolectric.shadows.ShadowMediaMetadataRetriever.addScaledFrame(
            org.robolectric.shadows.util.DataSource.toDataSource(clipPath), 0, 8, 12, frameBitmap)
        compose.setContent { Box(Modifier.width(164.dp)) { MaterialTile(entry, store, 2) {} } }
        settledPreview(entry)
        val preview = compose.onNodeWithTag("material-preview-${entry.id}", useUnmergedTree = true)
            .captureToImage().asAndroidBitmap()
        assertEquals(android.graphics.Color.GREEN, preview.getPixel(preview.width / 2, preview.height / 2))
        assertTrue(kotlin.math.abs(preview.width.toFloat() / preview.height - .72f) < .02f)
        compose.onNodeWithTag("media-play-mark", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("material-cover-kind-${entry.id}", useUnmergedTree = true)
            .assertContentDescriptionEquals("Тип публикации: Reels")
        compose.onNodeWithTag("material-cover-measure-${entry.id}", useUnmergedTree = true)
            .assertTextEquals("1:23").assertContentDescriptionEquals("Продолжительность: 1:23")
        compose.onRoot().captureRoboImage("recovery-reel-catalog.png")
        compose.onNodeWithTag("material-kind-${entry.id}", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("material-measure-${entry.id}", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("material-preview-${entry.id}", useUnmergedTree = true).performTouchInput { longClick() }
        compose.onNodeWithText("Ракурс изображения").assertIsDisplayed()
        val frame = compose.onNodeWithTag("image-framing-viewport")
        compose.onNodeWithTag("media-play-mark", useUnmergedTree = true).assertDoesNotExist()
        val frameBounds = frame.getUnclippedBoundsInRoot()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithContentDescription("Рамка кадрирования").fetchSemanticsNodes().isNotEmpty()
        }
        frame.performTouchInput {
            pinch(center - Offset(35f, 0f), center - Offset(130f, 0f),
                center + Offset(35f, 0f), center + Offset(130f, 0f))
        }
        assertEquals(frameBounds, frame.getUnclippedBoundsInRoot())
        compose.onNodeWithTag("media-play-mark", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun videoWithoutAnyLocalPreviewHasNoPlaybackControlOrEmptyCoverInRow() {
        val entry = LibraryEntry(JSONObject().put("id", "no-preview").put("title", "Видео YouTube")
            .put("sourceUrl", "https://www.youtube.com/watch?v=abcdefghijk").put("state", "PARTIAL"))
        compose.setContent { Box(Modifier.width(330.dp)) { MaterialTile(entry, store, 1) {} } }
        compose.onNodeWithTag("material-preview-${entry.id}", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("media-play-mark", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("material-status-${entry.id}", useUnmergedTree = true).assertTextEquals("Видео в источнике")
        compose.onNodeWithTag("material-kind-${entry.id}", useUnmergedTree = true)
            .assertContentDescriptionEquals("Тип публикации: Видео")
    }

    @Test fun missingReelDoesNotClaimReadyVideoOrDurationAndKeepsExplicitStatuses() {
        val poster = image("missing-poster", android.graphics.Color.DKGRAY, "POSTER")
        val video = JSONObject().put("id", "absent-video").put("role", "CONTENT")
            .put("mimeType", "video/mp4").put("durationMs", 83_000).put("sha256", "a".repeat(64)).put("byteSize", 200)
        val data = JSONObject().put("id", "missing-reel").put("title", "Недоступный ролик")
            .put("sourceUrl", "https://www.instagram.com/reel/MissingClip/").put("state", "PARTIAL")
            .put("attachments", JSONArray().put(poster).put(video))
        val state = mutableStateOf(LibraryEntry(data))
        compose.setContent { Box(Modifier.width(164.dp)) { MaterialTile(state.value, store, 2) {} } }
        compose.onNodeWithTag("material-status-missing-reel", useUnmergedTree = true).assertTextEquals("Видео не загружено")
        compose.onNodeWithTag("material-cover-kind-missing-reel", useUnmergedTree = true)
            .assertContentDescriptionEquals("Тип публикации: Reels")
        compose.onNodeWithTag("material-cover-measure-missing-reel", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("media-play-mark", useUnmergedTree = true).assertDoesNotExist()
        for ((stored, label) in listOf("FAILED" to "Ошибка загрузки", "CANCELLED" to "Загрузка отменена")) {
            compose.runOnIdle { state.value = LibraryEntry(JSONObject(data.toString()).put("state", stored)) }
            compose.onNodeWithTag("material-status-missing-reel", useUnmergedTree = true).assertTextEquals(label)
        }
        compose.runOnIdle { state.value = LibraryEntry(JSONObject(data.toString()).put("state", "READY")
            .put("recoveryHiddenMedia", JSONArray().put(JSONObject().put("id", "absent-video")))) }
        compose.onNodeWithTag("material-status-missing-reel", useUnmergedTree = true).assertTextEquals("Видео скрыто")
    }

    @Test fun pressingTheCoverOpensFramingAndOrdinaryTapOpensThePost() {
        val fixture = carousel()
        store.upsert(fixture)
        val entry = store.find(fixture.id)!!
        var opened = false
        compose.setContent { Box(Modifier.width(164.dp)) { MaterialTile(entry, store, 2) { opened = true } } }
        settledPreview(entry)
        val preview = compose.onNodeWithTag("material-preview-${entry.id}", useUnmergedTree = true)
        preview.performTouchInput { longClick() }
        compose.onNodeWithText("Ракурс изображения").assertIsDisplayed()
        assertFalse(opened)
        compose.onNodeWithContentDescription("Закрыть настройку ракурса").performClick()
        preview.performTouchInput { click() }
        assertTrue(opened)
    }

    @Test fun searchResultsReuseTheRowPreviewAndCoverBadgeAndRemainClickable() {
        val fixture = carousel()
        val id = store.saveUrl(fixture.url)
        store.edit(id) { saved ->
            saved.put("title", fixture.title).put("state", "READY")
                .put("attachments", fixture.json.getJSONArray("attachments"))
                .put("webPublication", fixture.json.getJSONObject("webPublication"))
        }
        val entry = store.find(id)!!
        var opened: String? = null
        compose.setContent { LibrarySearchSheet("метаданных", true, listOf(entry), store, {}, {}, { found, _ -> opened = found.id }) }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("search-hit-$id").fetchSemanticsNodes().isNotEmpty() }
        settledPreview(entry)
        compose.onNodeWithTag("material-preview-$id", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("material-cover-measure-$id", useUnmergedTree = true).assertTextEquals("2")
        compose.onNodeWithTag("material-kind-$id", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("В заголовке · instagram.com", useUnmergedTree = true)
            .assertTextEquals("В заголовке")
        compose.onNodeWithTag("search-hit-$id").performClick()
        assertEquals(id, opened)
        compose.onRoot().captureRoboImage("recovery-badges-search.png")
    }
}
