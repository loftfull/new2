package com.inspira.app.recovery

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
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

    private fun image(id: String, color: Int, role: String = "CONTENT", width: Int = 12, height: Int = 8,
        paint: (Bitmap) -> Unit = {}): JSONObject {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val bytes = try {
            bitmap.eraseColor(color)
            paint(bitmap)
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
            compose.onAllNodes(
                hasContentDescription(entry.readerTitle) or hasAnyAncestor(hasTestTag("feed-carousel-${entry.id}"))
                    .and(hasClickAction()),
                useUnmergedTree = true,
            ).fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
    }

    @Test
    @Config(qualifiers = "w393dp-h800dp-xhdpi")
    fun portraitAndWideCoversFillBothEdgesAt393Dp() {
        val portrait = catalogPhoto("edge-portrait", 90, 160)
        val landscape = catalogPhoto("edge-landscape", 160, 90)
        showCatalog(listOf(portrait, landscape), feed = true)
        val grid = compose.onNodeWithTag("material-grid")
        for (entry in listOf(portrait, landscape)) {
            grid.performScrollToKey(entry.id)
            assertCoverPixels(entry, android.graphics.Color.BLUE)
        }
    }

    @Test fun catalogFramingClampsLegacyFitAndResetRestoresCenteredCrop() {
        val original = catalogPhoto("catalog-framing", 90, 160)
        val asset = original.attachments.single()
        val id = store.saveSharedContent("Ручной ракурс", JSONArray().put(asset))
        store.setImageFraming(id, asset, ImageFraming(scale = .4f, y = 1f))
        val row = mutableStateOf(checkNotNull(store.find(id)))
        compose.setContent {
            RecoveryTheme {
                val entry = row.value
                MaterialTile(entry, store, 1, feedView = true, adaptiveMedia = entry.catalogCoverMedia(store),
                    fixedCoverRatio = CatalogWideRatio, catalogLayout = CatalogLayout.Feed, onEdit = {}) {}
            }
        }
        assertCoverPixels(row.value, android.graphics.Color.BLUE)
        compose.onNodeWithTag("material-edit-$id", useUnmergedTree = true).performClick()
        compose.onNodeWithText("Настроить кадр обложки").performClick()
        compose.onNodeWithTag("image-framing-viewport").assertIsDisplayed()
        compose.onNodeWithText("Сбросить").performClick()
        compose.onNodeWithText("Сохранить ракурс").performClick()
        compose.waitUntil(5_000) { store.find(id)?.imageFraming(asset) == null }
        compose.runOnIdle { row.value = checkNotNull(store.find(id)) }
        assertCoverPixels(row.value, android.graphics.Color.BLUE)
    }

    @Test fun automaticGivesTheSameFullWidthFrameToPortraitAndSquarePhotos() {
        val temp = java.io.File.createTempFile("catalog-exif-", ".jpg", store.mediaRoot)
        Bitmap.createBitmap(160, 90, Bitmap.Config.ARGB_8888).apply {
            eraseColor(android.graphics.Color.RED)
            temp.outputStream().use { assertTrue(compress(Bitmap.CompressFormat.JPEG, 95, it)) }
            recycle()
        }
        android.media.ExifInterface(temp.path).apply {
            setAttribute(android.media.ExifInterface.TAG_ORIENTATION, "6")
            saveAttributes()
        }
        val digest = hash(temp)
        val local = store.mediaRoot.resolve(digest)
        check(temp.renameTo(local))
        val asset = JSONObject().put("id", "catalog-exif-image").put("role", "CONTENT").put("mimeType", "image/jpeg")
            .put("sha256", digest).put("fileName", "$digest.jpg").put("byteSize", local.length())
            .put("width", 160).put("height", 90)
        val portrait = LibraryEntry(JSONObject().put("id", "catalog-exif").put("title", "Кадр с EXIF")
            .put("attachments", JSONArray().put(asset)))
        val square = catalogPhoto("square-cover", 160, 160)
        showCatalog(listOf(portrait, square), feed = false)
        settledPreview(portrait)
        assertEquals(CatalogAutomaticPhotoRatio, previewRatio(portrait), .02f)
        val p = previewBounds(portrait)
        compose.onNodeWithTag("material-grid").performScrollToKey(square.id)
        val q = previewBounds(square)
        assertEquals(CatalogAutomaticPhotoRatio, previewRatio(square), .02f)
        assertEquals(q.left, p.left)
        assertEquals(q.right, p.right)
        assertEquals(q.bottom - q.top, p.bottom - p.top)
    }

    @Test fun feedUsesOneWideHeightForPhotosAndReels() {
        val portrait = catalogPhoto("first", 120, 160)
        val reel = catalogReel("portrait-reel", 90, 160)
        val wide = catalogPhoto("wide", 160, 90)
        showCatalog(listOf(portrait, reel, wide), feed = true)
        val left = previewBounds(portrait)
        val grid = compose.onNodeWithTag("material-grid")
        for (entry in listOf(portrait, reel, wide)) {
            grid.performScrollToKey(entry.id)
            assertEquals(16f / 9f, previewRatio(entry), .02f)
            assertEquals(left.left, previewBounds(entry).left)
            assertEquals(left.right, previewBounds(entry).right)
            assertCoverPixels(entry, if (entry.isReel()) android.graphics.Color.GREEN else android.graphics.Color.BLUE)
        }
    }

    @Test fun byTypeUsesVerticalReelPairsAndWideHorizontalCovers() {
        val first = catalogReel("auto-first", 90, 160)
        val second = catalogReel("auto-second", 160, 90)
        val wide = catalogPhoto("auto-photo", 160, 90)
        val carousel = carousel()
        showCatalog(listOf(first, wide, second, carousel), feed = false)
        val left = previewBounds(first)
        val right = previewBounds(second)
        assertEquals(left.top, right.top)
        assertEquals(left.bottom, right.bottom)
        assertTrue(left.right < right.left)
        assertEquals(9f / 16f, previewRatio(first), .02f)
        assertEquals(9f / 16f, previewRatio(second), .02f)
        compose.onRoot().captureRoboImage("recovery-auto-by-kind.png")
        compose.onNodeWithTag("material-grid").performScrollToKey(wide.id)
        val photo = previewBounds(wide)
        assertEquals(CatalogAutomaticPhotoRatio, previewRatio(wide), .02f)
        assertEquals(left.left, photo.left)
        assertEquals(right.right, photo.right)
        assertEquals((left.bottom - left.top).value, (photo.bottom - photo.top).value, 1f)
        compose.onNodeWithTag("material-grid").performScrollToKey(carousel.id)
        val carouselCover = previewBounds(carousel)
        assertEquals(photo.left, carouselCover.left)
        assertEquals(photo.right, carouselCover.right)
        assertEquals((photo.bottom - photo.top).value, (carouselCover.bottom - carouselCover.top).value, 1f)
        val pager = compose.onNodeWithTag("feed-carousel-${carousel.id}", useUnmergedTree = true)
        pager.performTouchInput { swipeLeft() }
        assertEquals(carouselCover.bottom - carouselCover.top, previewBounds(carousel).bottom - previewBounds(carousel).top)
        compose.onRoot().captureRoboImage("recovery-auto-full-width-carousel.png")
    }

    private fun catalogReel(id: String, width: Int, height: Int): LibraryEntry = LibraryEntry(JSONObject()
        .put("id", id).put("title", "Ролик $id").put("state", "PARTIAL")
        .put("sourceUrl", "https://www.instagram.com/reel/${id.replace("-", "")}/")
        .put("attachments", JSONArray().put(image(id, android.graphics.Color.GREEN, "POSTER", width, height))))

    @Test fun catalogUsesLocalCoverGeometryForLandscapeShorts() {
        val cover = image("wide-short", android.graphics.Color.GREEN, "POSTER", width = 160, height = 90)
        val entry = LibraryEntry(JSONObject().put("id", "wide-short").put("state", "PARTIAL")
            .put("sourceUrl", "https://www.youtube.com/shorts/dQw4w9WgXcQ").put("attachments", JSONArray().put(cover)))
        assertEquals(16f / 9f, entry.catalogCoverMedia(store).knownRatio ?: 0f, .01f)
    }

    @Test fun feedCarouselKeepsTheWideFrameAndOpensTheSettledSlide() {
        val landscape = image("wide-slide", android.graphics.Color.GREEN, width = 160, height = 90)
        val portrait = image("tall-slide", android.graphics.Color.RED, width = 90, height = 160) { bitmap ->
            val canvas = android.graphics.Canvas(bitmap)
            val paint = android.graphics.Paint().apply { color = android.graphics.Color.YELLOW }
            canvas.drawRect(0f, 0f, 90f, 48f, paint)
            canvas.drawRect(0f, 112f, 90f, 160f, paint)
        }
        val carousel = LibraryEntry(JSONObject().put("id", "mixed-feed-carousel").put("state", "READY")
            .put("title", "Карусель двух форматов").put("attachments", JSONArray().put(landscape).put(portrait)))
        var selected: String? = null
        showCatalog(listOf(carousel), feed = true, onOpenSlide = { _, id -> selected = id })
        val pager = compose.onNodeWithTag("feed-carousel-${carousel.id}", useUnmergedTree = true)
        assertEquals(16f / 9f, previewRatio(carousel), .02f)
        pager.performTouchInput { swipeLeft() }
        pager.assert(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription, "Слайд 2 из 2"))
        assertEquals(16f / 9f, previewRatio(carousel), .02f)
        assertCoverPixels(carousel, android.graphics.Color.RED)
        compose.onNodeWithTag("feed-carousel-slide-tall-slide", useUnmergedTree = true)
            .assertContentDescriptionEquals("Изображение, слайд 2 из 2").performClick()
        compose.runOnIdle { assertEquals("tall-slide", selected) }
    }

    @Test fun framingMenuResetsOnlyTheVisibleCarouselSlide() {
        val first = image("edit-first", android.graphics.Color.WHITE)
        val second = image("edit-second", android.graphics.Color.BLUE)
        val id = store.saveSharedContent("Два ракурса", JSONArray().put(first).put(second))
        store.setImageFraming(id, first, ImageFraming(scale = 1.4f, x = .1f))
        store.setImageFraming(id, second, ImageFraming(scale = 1.6f, x = .2f))
        val entry = checkNotNull(store.find(id))
        compose.setContent {
            RecoveryTheme {
                MaterialTile(entry, store, 1, feedView = true, adaptiveMedia = entry.catalogCoverMedia(store),
                    fixedCoverRatio = CatalogWideRatio, catalogLayout = CatalogLayout.Feed, onEdit = {}) {}
            }
        }
        val pager = compose.onNodeWithTag("feed-carousel-$id", useUnmergedTree = true)
        pager.performTouchInput { swipeLeft() }
        pager.assert(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription, "Слайд 2 из 2"))
        compose.onNodeWithTag("material-edit-$id", useUnmergedTree = true).performClick()
        compose.onNodeWithText("Настроить кадр изображения").performClick()
        compose.onNodeWithText("Сбросить").performClick()
        compose.onNodeWithText("Сохранить ракурс").performClick()
        compose.waitUntil(5_000) { store.find(id)?.imageFraming(second) == null }
        assertEquals(entry.imageFraming(first), store.find(id)?.imageFraming(first))
        assertNotNull(store.find(id)?.imageFraming(first))
    }

    @Test
    @Config(qualifiers = "w320dp-h760dp-xhdpi")
    fun largeTextMovesGridCaptionsBelowTheCover() {
        val entry = catalogPhoto("large-grid", 90, 160)
        val scale = mutableStateOf(1.5f)
        compose.setContent {
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(2f, scale.value)
            ) {
                RecoveryTheme {
                    LibraryCatalog(listOf(entry), listOf(entry), store, emptyList(), null, 2, false,
                        MaterialFilters(), null, "", "", false, null,
                        onAdd = {}, onSource = {}, onTopic = {}, onFilters = {}, onOpen = {},
                        sourceDisplayMode = SourceDisplayMode.ICONS, onSourceSettings = {})
                }
            }
        }
        for (fontScale in listOf(1.5f, 2f)) {
            compose.runOnIdle { scale.value = fontScale }
            assertEquals(CatalogWideRatio, previewRatio(entry), .02f)
            val cover = compose.onNodeWithTag("material-preview-${entry.id}", useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
            val title = compose.onNodeWithTag("title-${entry.id}", useUnmergedTree = true).getUnclippedBoundsInRoot()
            assertTrue(title.top >= cover.bottom)
        }
        compose.onRoot().captureRoboImage("recovery-catalog-grid-large-text.png")
    }

    @Test
    @Config(qualifiers = "w320dp-h760dp-xhdpi")
    fun mixedCatalogAlignsAdjacentCoversAndShowsEveryModeOnOneLine() = verifyMixedModes(320)

    @Test
    fun mixedCatalogFillsCoversAt360Dp() = verifyMixedModes(360)

    @Test
    @Config(qualifiers = "w393dp-h800dp-xhdpi")
    fun mixedCatalogFillsCoversAt393Dp() = verifyMixedModes(393)

    @Test
    @Config(qualifiers = "w412dp-h850dp-xhdpi")
    fun mixedCatalogFillsCoversAt412Dp() = verifyMixedModes(412)

    private fun verifyMixedModes(width: Int) {
        val first = catalogPhoto("mixed-first", 90, 160)
        val second = catalogPhoto("mixed-second", 120, 160)
        val third = catalogPhoto("mixed-third", 100, 150)
        val wide = catalogPhoto("mixed-wide", 160, 90)
        val wideSecond = catalogPhoto("mixed-wide-second", 145, 90)
        val link = LibraryEntry(JSONObject().put("id", "mixed-link").put("state", "PARTIAL")
            .put("sourceUrl", "https://max.ru/c/-78461781216518/catalog-link"))
        val materials = listOf(first, second, wide, third, link, wideSecond)
        val columns = mutableIntStateOf(AutomaticCatalogColumns)
        val feed = mutableStateOf(false)
        compose.setContent {
            RecoveryTheme {
                LibraryCatalog(materials, materials, store, emptyList(), null, columns.intValue, feed.value,
                    MaterialFilters(), null, "", "", false, null, onAdd = {}, onSource = {}, onTopic = {},
                    onFilters = {}, onOpen = {}, onLayoutSelect = { count, asFeed ->
                        columns.intValue = count
                        feed.value = asFeed
                    }, sourceDisplayMode = SourceDisplayMode.ICONS, onSourceSettings = {})
            }
        }
        val modeTags = listOf("catalog-mode-0", "catalog-mode-1", "catalog-mode-2", "catalog-mode-3",
            "catalog-mode-auto", "catalog-mode-project")
        val filter = compose.onNodeWithTag("catalog-filter").assertIsDisplayed().assertWidthIsEqualTo(48.dp)
        val filterBounds = filter.getUnclippedBoundsInRoot()
        val buttons = listOf(4, 0, 2, 3, 1, 5).map { modeTags[it] }.map { tag ->
            compose.onNodeWithTag(tag).assertWidthIsEqualTo(48.dp)
                .assertHeightIsEqualTo(48.dp).getUnclippedBoundsInRoot()
        }
        assertTrue(buttons.all { it.top == buttons.first().top && it.bottom == buttons.first().bottom })
        assertTrue(buttons.zipWithNext().all { (left, right) -> left.right <= right.left })
        assertEquals(buttons.first().top, filterBounds.top)
        if (width <= 320) {
            compose.onNodeWithTag("catalog-layout-modes").performTouchInput { swipeLeft() }
            compose.waitForIdle()
            assertTrue(compose.onNodeWithTag("catalog-mode-project").getUnclippedBoundsInRoot().right <= filterBounds.left)
            assertEquals(filterBounds, filter.getUnclippedBoundsInRoot())
        } else {
            assertTrue(buttons.last().right <= filterBounds.left)
            modeTags.forEach { compose.onNodeWithTag(it).assertIsDisplayed() }
        }

        for ((mode, tag) in modeTags.withIndex()) {
            compose.onNodeWithTag(tag).performScrollTo().performClick().assertIsSelected()
            compose.onNodeWithTag("material-grid").performScrollToIndex(0)
            when (mode) {
                1 -> assertEquals(1f, previewRatio(first), .02f)
                2, 3 -> {
                    assertEquals(if (mode == 2) 2f / 3f else 3f / 4f, previewRatio(first), .02f)
                    val a = previewBounds(first)
                    val b = previewBounds(second)
                    assertEquals(a.top, b.top)
                    assertEquals(a.bottom, b.bottom)
                    assertEquals(3f, (b.left - a.right).value, .5f)
                    if (mode == 3) assertEquals(a.top, previewBounds(wide).top)
                }
                5 -> compose.onNodeWithTag("project-material-${link.id}").assertExists()
                4 -> {
                    assertEquals(CatalogAutomaticPhotoRatio, previewRatio(first), .02f)
                }
                else -> assertEquals(16f / 9f, previewRatio(first), .02f)
            }
            if (mode != 5) assertCoverPixels(first, android.graphics.Color.BLUE)
            compose.onRoot().captureRoboImage("recovery-covers-$width-$mode.png")
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h760dp-xhdpi")
    fun sourceResetOnlyShowsARedArrowWhileSourcesAreSelected() {
        val selected = mutableStateOf(emptyList<String>())
        val materials = listOf(catalogPhoto("source-reset-photo", 90, 160))
        compose.setContent {
            RecoveryTheme {
                LibraryCatalog(materials, materials, store, selected.value, null, 1, true,
                    MaterialFilters(), null, "", "", false, null,
                    onAdd = {}, onSource = { selected.value = toggleCatalogSource(selected.value, it) },
                    onTopic = {}, onFilters = {}, onOpen = {}, sourceDisplayMode = SourceDisplayMode.ICONS,
                    onSourceSettings = {})
            }
        }
        val reset = compose.onNodeWithTag("catalog-source-Все", useUnmergedTree = true)
        val slot = reset.getUnclippedBoundsInRoot()
        fun color(): Int {
            val bitmap = reset.captureToImage().asAndroidBitmap()
            return bitmap.getPixel(bitmap.width / 2, bitmap.height / 7)
        }
        reset.assertHasNoClickAction()
        val clearColor = color()
        compose.onRoot().captureRoboImage("recovery-sources-reset-inactive.png")
        for (source in listOf("Instagram", "YouTube")) {
            compose.onNodeWithTag("catalog-source-$source").performClick().assertIsSelected()
        }
        assertEquals(2, selected.value.size)
        assertEquals(slot, reset.getUnclippedBoundsInRoot())
        reset.assertContentDescriptionEquals("Сбросить выбор источников").assertHasClickAction()
        assertEquals(clearColor, color())
        reset.assertWidthIsEqualTo(48.dp).assertHeightIsEqualTo(48.dp)
        val pixels = reset.captureToImage().asAndroidBitmap()
        val redPixels = (0 until pixels.height).sumOf { y ->
            (0 until pixels.width).count { x -> pixels.getPixel(x, y) == HubPalette.Danger.toArgb() }
        }
        assertTrue(redPixels in 1 until pixels.width * pixels.height / 12)
        compose.onRoot().captureRoboImage("recovery-sources-reset-active.png")
        reset.performClick().assertHasNoClickAction()
        assertEquals(clearColor, color())
        assertTrue(selected.value.isEmpty())
    }

    @Test
    @Config(qualifiers = "w320dp-h760dp-xhdpi")
    fun rowPlacesSourceAndDateAtOppositeEndsOfTheFooterWithLargeText() {
        val entry = catalogPhoto("row-footer", 128, 128).let {
            LibraryEntry(it.json.put("savedAt", System.currentTimeMillis()).put("sourceUrl", "https://www.youtube.com/watch?v=abcdefghijk"))
        }
        compose.setContent {
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(2f, 2f)
            ) {
                RecoveryTheme {
                    MaterialTile(entry, store, 1, adaptiveMedia = entry.catalogCoverMedia(store),
                        catalogLayout = CatalogLayout.Rows, onEdit = {}) {}
                }
            }
        }
        val footer = compose.onNodeWithTag("material-row-footer-${entry.id}", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val source = compose.onNodeWithContentDescription(entry.sourceLabel(), useUnmergedTree = true).getUnclippedBoundsInRoot()
        val date = compose.onNodeWithTag("material-date-${entry.id}", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val cover = previewBounds(entry)
        assertEquals(footer.left, source.left)
        assertEquals(footer.right, date.right)
        assertTrue(source.right < date.left && source.top >= cover.bottom)
        assertEquals((source.top + source.bottom).value, (date.top + date.bottom).value, 1f)
        compose.onRoot().captureRoboImage("recovery-row-footer-large-text.png")
    }

    @Test fun recordFiveCatalogLayoutsWithPhotographicCovers() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        fun photo(id: String, title: String, resource: Int, width: Int, height: Int): LibraryEntry {
            val source = android.graphics.BitmapFactory.decodeResource(context.resources, resource)
            val asset = try {
                image(id, android.graphics.Color.BLACK, width = width, height = height) { bitmap ->
                    val scale = maxOf(width.toFloat() / source.width, height.toFloat() / source.height)
                    val left = (width - source.width * scale) / 2f
                    val top = (height - source.height * scale) / 2f
                    android.graphics.Canvas(bitmap).drawBitmap(source, null,
                        android.graphics.RectF(left, top, width - left, height - top),
                        android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
                }
            } finally { source.recycle() }
            return LibraryEntry(JSONObject().put("id", id).put("title", title).put("state", "READY")
                .put("savedAt", System.currentTimeMillis()).put("attachments", JSONArray().put(asset)))
        }
        val materials = listOf(
            photo("workspace", "Рабочее пространство", com.inspira.app.R.drawable.saved_workspace, 300, 450),
            photo("mountains", "Поездка в горы", com.inspira.app.R.drawable.saved_mountains, 300, 450),
            photo("good-design", "Подборка по дизайну", com.inspira.app.R.drawable.home_good_design, 480, 270),
            photo("sketches", "Эскизы для проекта", com.inspira.app.R.drawable.saved_sketches, 300, 450),
            photo("morning", "Утренний кофе", com.inspira.app.R.drawable.saved_morning_coffee, 300, 450),
        )
        val columns = mutableIntStateOf(1)
        val feed = mutableStateOf(true)
        compose.setContent {
            RecoveryTheme {
                LibraryCatalog(materials, materials, store, emptyList(), null, columns.intValue, feed.value,
                    MaterialFilters(), null, "", "", false, null, onAdd = {}, onSource = {}, onTopic = {},
                    onFilters = {}, onOpen = {}, onEditMaterial = {}, onLayoutSelect = { count, asFeed ->
                        columns.intValue = count
                        feed.value = asFeed
                    }, sourceDisplayMode = SourceDisplayMode.ICONS, onSourceSettings = {})
            }
        }
        for (mode in listOf("2", "1", "0", "auto", "3")) {
            compose.onNodeWithTag("catalog-mode-$mode").performClick().assertIsSelected()
            compose.onNodeWithTag("material-grid").performScrollToIndex(0)
            if (mode == "auto") compose.waitUntil(5_000) {
                kotlin.math.abs(previewRatio(materials.first()) - CatalogAutomaticPhotoRatio) < .02f
            }
            if (mode != "3") settledPreview(materials.first())
            compose.onNodeWithTag("material-edit-workspace", useUnmergedTree = true)
                .assertWidthIsEqualTo(48.dp).assertHeightIsEqualTo(48.dp)
            compose.waitForIdle()
            compose.onRoot().captureRoboImage("recovery-reference-layout-$mode.png")
        }
    }

    private fun assertCoverPixels(entry: LibraryEntry, color: Int) {
        settledPreview(entry)
        val node = compose.onNodeWithTag("material-preview-${entry.id}", useUnmergedTree = true)
        val bounds = node.getUnclippedBoundsInRoot()
        val stickyBottom = compose.onAllNodesWithTag("catalog-controls", useUnmergedTree = true)
            .fetchSemanticsNodes().takeIf { it.isNotEmpty() }?.let {
                compose.onNodeWithTag("catalog-controls", useUnmergedTree = true).getUnclippedBoundsInRoot().bottom
            }
        // When an item is scrolled to the top, the sticky toolbar overlays its upper pixels.
        val unobscured = (stickyBottom ?: bounds.top).coerceIn(bounds.top, bounds.bottom)
        val fraction = if (unobscured > bounds.top) .68f else .33f
        var sampled = 0 to 0
        try {
            compose.waitUntil(5_000) {
                val image = node.captureToImage().asAndroidBitmap()
                val y = (image.height * fraction).toInt().coerceIn(0, image.height - 1)
                sampled = image.getPixel(3, y) to image.getPixel(image.width - 4, y)
                sampled == (color to color)
            }
        } catch (_: ComposeTimeoutException) {
            assertEquals("Frame ${entry.id} must reach both edges", color to color, sampled)
        }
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
