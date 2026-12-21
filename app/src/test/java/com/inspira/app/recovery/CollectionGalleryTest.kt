package com.inspira.app.recovery

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w384dp-h740dp-xhdpi")
class CollectionGalleryTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var store: LibraryStore
    private lateinit var context: Context

    @Before fun setup() {
        context = ApplicationProvider.getApplicationContext()
        store = LibraryStore(context)
    }

    @After fun close() { store.close() }

    @Test fun starterBoardShowsRealCountsAndRecentCanOpenTheSameCollection() {
        store.ensureStarterCollections()
        val starters = store.collections.value
        var showingRecent by mutableStateOf(false)
        var opened = ""
        compose.setContent { RecoveryTheme {
            CollectionBoard(starters, 0, store, {}, { opened = it }, {}, {}, onSettings = {},
                recent = listOf(starters.first()), showingRecent = showingRecent, onRecent = { showingRecent = it })
        } }
        compose.onNodeWithText("Мои коллекции").assertIsDisplayed()
        compose.onNodeWithText("Юмор").assertIsDisplayed()
        compose.onAllNodesWithText("0 материалов", useUnmergedTree = true).onFirst().assertExists()
        compose.onRoot().captureRoboImage("collection-starter-board.png")
        compose.onNodeWithContentDescription("Список коллекций").performClick()
        compose.onNodeWithText("Недавние").performClick()
        compose.onNodeWithText("Музыка и танцы").assertDoesNotExist()
        compose.onNodeWithTag("collection-card-${starters.first().id}").performClick()
        compose.runOnIdle { assertEquals(starters.first().id, opened) }
        compose.onNodeWithContentDescription("Все коллекции").performClick()
        compose.onNodeWithText("Мои коллекции").assertIsDisplayed()
    }

    @Test fun manualOrderAndBatchRemovalWorkOnDirectMembership() {
        val folder = store.createCollection("Подборка")
        val other = store.createCollection("Другая")
        val first = store.saveSharedContent("Первый материал", JSONArray(), collectionIds = setOf(folder, other))
        val last = store.saveSharedContent("Второй материал", JSONArray(), collectionIds = setOf(folder))
        store.edit(first) { it.put("savedAt", 1) }
        store.edit(last) { it.put("savedAt", 2) }
        val note = store.saveSharedContent("Заметка", JSONArray(), saveInNotes = true, configureNote = { it.putNoteMaterials(listOf(first)) })
        var order by mutableStateOf(emptyList<String>())
        var members by mutableStateOf(listOf(store.find(first)!!, store.find(last)!!))
        compose.setContent { RecoveryTheme {
            CollectionGallery("Подборка", members, store, false, null, CollectionMediaFilter.All, false, {}, {}, {}, { _, _, _ -> },
                manualOrder = order, onMoveMember = { id, direction ->
                    store.moveCollectionMaterial(folder, id, direction)
                    order = store.collections.value.single { it.id == folder }.settings.materialOrder
                }, onRemoveMembers = { ids ->
                    store.removeCollectionMembers(folder, ids)
                    members = members.filterNot { it.id in ids }
                })
        } }
        compose.onNodeWithContentDescription("Действия в коллекции").performClick()
        compose.onNodeWithText("Изменить ручной порядок").performClick()
        compose.onNodeWithTag("collection-manual-order").assertIsDisplayed()
        compose.onNodeWithContentDescription("Выше: Первый материал").performClick()
        compose.runOnIdle { assertEquals(listOf(first, last), order) }
        compose.onNodeWithContentDescription("Назад").performClick()
        compose.onNodeWithTag("collection-list").assertIsDisplayed()
        compose.onNodeWithContentDescription("Фильтры коллекции").performClick()
        compose.onNodeWithTag("filter-tab-Sort").performClick()
        compose.onNodeWithText("Действует ручной порядок коллекции").assertIsDisplayed()
        compose.onNodeWithText(SortNewest).assertIsNotSelected().performClick()
        compose.onNodeWithTag("apply-material-filters").performClick()
        compose.onNodeWithTag("material-$first").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnLongClick) { it() }
        compose.onNodeWithTag("collection-select-$first").assertIsOn()
        compose.onNodeWithContentDescription("Убрать из коллекции").performClick()
        compose.onNodeWithText("Убрать").performClick()
        compose.runOnIdle {
            assertEquals(setOf(last), store.memberIds(folder))
            assertEquals(setOf(first), store.memberIds(other))
            assertEquals(listOf(first), store.find(note)?.noteMaterialIds)
            assertNotNull(store.find(first))
        }
    }

    private fun photo(id: String, color: Int, width: Int = 160, height: Int = 90): JSONObject {
        val file = context.cacheDir.resolve("$id.png")
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(color)
            file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally {
            bitmap.recycle()
        }
        val digest = hash(file)
        file.copyTo(store.mediaRoot.resolve(digest), overwrite = true)
        return JSONObject().put("id", id).put("mimeType", "image/png").put("sha256", digest)
            .put("role", "CONTENT").put("width", width).put("height", height)
    }

    private fun entry(id: String, title: String, timestamp: Long, vararg assets: JSONObject) =
        LibraryEntry(JSONObject().put("id", id).put("title", title).put("savedAt", timestamp)
            .put("attachments", JSONArray(assets.toList())))

    @Test @Config(qualifiers = "w320dp-h740dp-xhdpi")
    fun boardSearchFindsNestedCollectionsAndKeepsFavoritesSeparate() {
        val parent = store.createCollection("Работа")
        val child = store.createCollection("Исследования", parentId = parent)
        val other = store.createCollection("Путешествия")
        val collections = store.collections.value
        var opened: String? = null
        var favoritesOpened = false
        compose.setContent { RecoveryTheme {
            CollectionBoard(collections.filter { it.settings.parentId == null }, 2, store,
                onFavorite = { favoritesOpened = true }, onOpen = { opened = it }, onCreate = {}, onEdit = {},
                searchableCollections = collections)
        } }
        compose.onNodeWithTag("collection-card-$child").assertDoesNotExist()
        compose.onNodeWithText("Избранное").performClick()
        compose.runOnIdle { assertTrue(favoritesOpened) }
        compose.onRoot().captureRoboImage("workspace-collections-320.png")
        compose.onNodeWithContentDescription("Поиск коллекций").performClick()
        compose.onNodeWithTag("collection-board-query").performTextInput("исследования")
        compose.onNodeWithTag("collection-card-$other").assertDoesNotExist()
        compose.onNodeWithText("Работа").assertIsDisplayed()
        compose.onRoot().captureRoboImage("workspace-collections-search-320.png")
        compose.onNodeWithTag("collection-card-$child").performClick()
        compose.runOnIdle { assertEquals(child, opened) }
        compose.onNodeWithContentDescription("Закрыть поиск коллекций").performClick()
        compose.onNodeWithTag("collection-card-$other").assertIsDisplayed()
    }

    @Test fun flatGalleryIncludesNestedMembersOnceAndUsesCurrentCarouselAssets() {
        val first = photo("gallery-first", 0xFF476E76.toInt())
        val second = photo("gallery-second", 0xFFA47165.toInt())
        val obsolete = photo("gallery-obsolete", 0xFF8C9BB0.toInt())
        val carousel = entry("gallery-carousel", "Ремесло", 5, obsolete, first, second)
        carousel.json.put("sourceUrl", "https://www.instagram.com/p/CollectionCarouselFixture/")
        carousel.json.put("webPublication", JSONObject().put("instagramOriginalIds",
            JSONArray().put(first.text("id")).put(second.text("id"))))
        val duplicate = entry("gallery-fragment", "Кадр", 3,
            JSONObject(second.toString()).put("id", "gallery-duplicate"))
        val note = entry("gallery-note", "Заметка о ремесле", 1)
        val folder = LibraryCollection("folder", "Подборка", 1, visibleMembers = setOf(carousel.id))
        val nested = LibraryCollection("nested", "Вложенная", 2, visibleMembers = setOf(duplicate.id, note.id))
        val members = combinedCollectionEntries(listOf(carousel), listOf(folder), mapOf(folder.id to listOf(nested)),
            listOf(carousel, duplicate, note).associateBy(LibraryEntry::id))

        assertEquals(listOf(carousel, duplicate, note), members)
        val flat = collectionGalleryContent(members, store, acrossFolders = true)
        assertEquals(listOf("gallery-first", "gallery-second"), flat.tiles.map { it.asset.text("id") })
        assertEquals(listOf(note), flat.otherMaterials)
        val grouped = collectionGalleryContent(members, store, acrossFolders = false)
        assertEquals(listOf("gallery-first", "gallery-second", "gallery-duplicate"), grouped.tiles.map { it.asset.text("id") })
    }

    @Test fun articlesAndPdfsRemainFullItemsInOtherEvenWhenTheyHavePreviews() {
        val hero = photo("article-preview", 0xFF476E76.toInt()).put("role", "COVER")
        val article = entry("article", "Статья с обложкой", 3, hero)
        article.json.put("webPublication", JSONObject().put("readableText", "Содержание статьи"))
        val documentPreview = photo("document-preview", 0xFFA47165.toInt())
        val pdf = JSONObject().put("id", "pdf").put("mimeType", "application/pdf").put("role", "CONTENT")
        val document = entry("document", "Документ с превью", 2, pdf, documentPreview)
        val still = entry("still", "Фото", 1, photo("still-preview", 0xFF8C9BB0.toInt()))

        val flat = collectionGalleryContent(listOf(article, document, still), store, acrossFolders = true)
        assertEquals(listOf(hero, documentPreview, still.content.single()).map { it.text("id") }, flat.tiles.map { it.asset.text("id") })
        assertEquals(listOf(article, document), flat.otherMaterials)
        assertTrue(flat.tiles.none(CollectionMediaFilter.Other::matches))
    }

    @Test fun cardsAndListKeepSeparatePostsWithIdenticalMediaAndFilterArticles() {
        val shared = photo("same-collection-preview", 0xFF496673.toInt())
        val original = entry("post-1", "Первый пост", 4, shared)
        val other = entry("post-2", "Второй пост", 3, shared)
        val article = entry("post-3", "Статья о поездке", 2)
        article.json.put("webPublication", JSONObject().put("readableText", "Текст статьи"))
        val entries = listOf(original, other, article)
        var filter by mutableStateOf(CollectionMediaFilter.All)
        var opened: Pair<String, List<String>>? = null
        fun filter(label: String) = compose.onNode(hasText(label) and hasAnyAncestor(hasTestTag("collection-filters")))
        compose.setContent { RecoveryTheme {
            CollectionGallery("Поездки", entries, store, false, null, filter, false, { filter = it }, {}, {},
                { id, _, scope -> opened = id to scope })
        } }
        compose.onNodeWithContentDescription("Вид и сортировка коллекции").performClick()
        compose.onNodeWithText("Карточки").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("material-${other.id}").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("material-${original.id}").assertIsDisplayed()
        compose.onNodeWithTag("material-${other.id}").assertIsDisplayed()
        compose.onNodeWithContentDescription("Вид и сортировка коллекции").performClick()
        compose.onNodeWithText("Порядок").performClick().assertIsSelected()
        compose.onNodeWithText("Карточки").assertDoesNotExist()
        compose.onNodeWithText(SortOldest).performClick()
        filter("Фото").performClick()
        compose.onNodeWithTag("material-${article.id}").assertDoesNotExist()
        compose.onNodeWithContentDescription("Вид и сортировка коллекции").performClick()
        compose.onNodeWithText("3 в ряд").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Вид и сортировка коллекции").assert(
            SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription, "3 в ряд")
        )
        compose.onNodeWithTag("material-${original.id}").assertIsDisplayed()
        compose.onNodeWithContentDescription("Вид и сортировка коллекции").performClick()
        compose.onNodeWithText("Список").performScrollTo().performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("material-${other.id}").fetchSemanticsNodes().isNotEmpty() }
        filter("Фото").assertIsSelected()
        compose.onNodeWithTag("material-${other.id}").performClick()
        compose.runOnIdle { assertEquals(other.id to listOf(other.id, original.id), opened) }
        compose.onNodeWithTag("collection-filters").performScrollToIndex(2)
        filter("Статьи").performClick()
        compose.onNodeWithText("Статья о поездке").assertIsDisplayed()
        compose.onNodeWithTag("material-${original.id}").assertDoesNotExist()
        compose.onRoot().captureRoboImage("recovery-collection-list.png")
    }

    @Test fun wallKeepsPortraitAndLandscapeRatiosAndBoundsExtremeMedia() {
        assertEquals(9f / 16f, collectionMediaRatio(9f / 16f), .0001f)
        assertEquals(2.6f, collectionMediaRatio(2.6f), .0001f)
        assertEquals(1f / 3f, collectionMediaRatio(.05f), .0001f)
        assertEquals(3f, collectionMediaRatio(9f), .0001f)
        assertEquals(1f, collectionMediaRatio(Float.NaN), .0001f)
    }

    @Test fun reelWithIncompleteLocalClipUsesItsCoverWithoutCreatingAPlayableAttachment() {
        val cover = photo("reel-poster", 0xFF486C80.toInt(), width = 90, height = 160).put("role", "POSTER")
        val incomplete = store.mediaRoot.resolve("a".repeat(64)).apply { writeText("truncated") }
        val clip = JSONObject().put("id", "incomplete-reel").put("mimeType", "video/mp4")
            .put("sha256", incomplete.name).put("byteSize", incomplete.length() + 9).put("role", "CONTENT")
        val reel = entry("source-reel", "Reels с обложкой", 1, cover, clip)
        reel.json.put("sourceUrl", "https://www.instagram.com/reel/CollectionReelFixture/")
        val flat = collectionGalleryContent(listOf(reel), store, acrossFolders = true)
        val tile = flat.tiles.single()
        assertEquals("image/png", tile.asset.text("mimeType"))
        assertTrue(CollectionMediaFilter.Videos.matches(tile))
        assertFalse(CollectionMediaFilter.Photos.matches(tile))
        assertEquals(tile.file, tile.poster)
        assertTrue(flat.otherMaterials.isEmpty())
    }

    @Test fun posterOnlySourceVideoRemainsInVideosAndOpensItsMaterial() {
        val poster = photo("reel-cover-only", 0xFF476E76.toInt(), 90, 160).put("role", "POSTER")
        val item = entry("reel-cover-record", "Ролик у источника", 1, poster)
        item.json.put("sourceUrl", "https://www.instagram.com/reel/CoverOnlyFixture/")
        val tile = collectionGalleryContent(listOf(item), store, acrossFolders = true).tiles.single()
        assertTrue(CollectionMediaFilter.Videos.matches(tile))
        assertFalse(CollectionMediaFilter.Photos.matches(tile))
        var opened: Pair<String, String?>? = null
        compose.setContent { RecoveryTheme {
            CollectionGallery("Ролики", listOf(item), store, false, null, CollectionMediaFilter.Videos,
                false, {}, {}, {}, { id, attachment, _ -> opened = id to attachment })
        } }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("collection-media-${item.id}", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("collection-media-${item.id}", useUnmergedTree = true).onParent().performClick()
        compose.runOnIdle { assertEquals(item.id to null, opened) }
    }

    @Test fun textOnlyWallOpensNotesDirectlyEvenInFlatMode() {
        val note = entry("notes-only", "План поездки", 1)
        var opened: String? = null
        compose.setContent { RecoveryTheme {
            CollectionGallery("Заметки", listOf(note), store, false, null, CollectionMediaFilter.All,
                false, {}, {}, {}, { id, _, _ -> opened = id })
        } }
        compose.waitForIdle()
        compose.onNodeWithTag("material-notes-only").assertIsDisplayed().performClick()
        assertEquals(note.id, opened)
    }

    @Test fun advancedFiltersCountTheActiveFolderScopeAndOnlyCommitOnApply() {
        val direct = entry("filter-direct", "Материал без заметки", 1)
        val nested = entry("filter-nested", "Материал с заметкой", 2).apply { json.put("note", "Есть заметка") }
        val child = LibraryCollection("filter-folder", "Вложенная папка", 1, visibleMembers = setOf(nested.id))
        var folders by mutableStateOf(false)
        compose.setContent { RecoveryTheme {
            CollectionGallery("Поездки", listOf(direct), store, false, null, CollectionMediaFilter.All,
                folders, {}, { folders = it }, {}, { _, _, _ -> }, children = listOf(child),
                materialById = mapOf(nested.id to nested))
        } }
        fun openFilters() {
            val filterButton = hasContentDescription("Фильтры коллекции") and isEnabled()
            compose.waitUntil(10_000) { compose.onAllNodes(filterButton).fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(filterButton).performClick()
        }
        fun shows(count: Int) = compose.onNodeWithTag("apply-material-filters").assertTextContains("Показать $count")

        openFilters()
        shows(2)
        compose.onNodeWithTag("filter-tab-Notes").performClick()
        compose.onNodeWithTag("filter-note-$FilterWithNote").performClick()
        shows(1)
        compose.onNodeWithContentDescription("Закрыть фильтры").performClick()
        compose.onNodeWithTag("material-${direct.id}").assertIsDisplayed()

        openFilters()
        shows(2)
        compose.onNodeWithTag("filter-tab-Notes").performClick()
        compose.onNodeWithTag("filter-note-$FilterWithNote").performClick()
        compose.onNodeWithTag("apply-material-filters").performClick()
        compose.onNodeWithTag("material-${direct.id}").assertDoesNotExist()
        compose.onNodeWithTag("material-${nested.id}").assertIsDisplayed()

        compose.runOnIdle { folders = true }
        openFilters()
        shows(0)
    }

    @Test fun filtersStayAboveMediaAndGroupedModeAddsContext() {
        val first = photo("gallery-ui-first", 0xFF466E76.toInt(), width = 100, height = 150)
        val second = photo("gallery-ui-second", 0xFFA47166.toInt())
        val carousel = entry("gallery-ui-carousel", "Мастерская керамики", 4, first, second)
        val videoFile = context.cacheDir.resolve("gallery-video-stub").apply { writeText("Video fixture for gallery projection") }
        val digest = hash(videoFile)
        videoFile.copyTo(store.mediaRoot.resolve(digest), overwrite = true)
        val video = JSONObject().put("id", "gallery-ui-video").put("mimeType", "video/mp4").put("sha256", digest)
            .put("role", "CONTENT").put("width", 160).put("height", 90).put("durationMs", 15_000)
        val poster = photo("gallery-ui-poster", 0xFF8792B8.toInt()).put("role", "POSTER")
        val clip = entry("gallery-ui-clip", "Видео из мастерской", 2, video, poster)
        val note = entry("gallery-ui-note", "Текстовый материал", 1)
        var filter by mutableStateOf(CollectionMediaFilter.All)
        var folders by mutableStateOf(false)
        var opened: Pair<String, String?>? = null
        var scope = emptyList<String>()
        var videoSequence: Triple<String, String, List<String>>? = null
        val entries = listOf(carousel, clip, note)
        val media = { id: String -> compose.onNodeWithTag("collection-tile-$id", useUnmergedTree = true) }
        fun waitForTile(id: String) {
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("collection-tile-$id", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
        }
        compose.setContent {
            RecoveryTheme {
                CollectionGallery("Медиатека", entries, store, false, null, filter, folders, { filter = it },
                    { folders = it }, {}, { id, attachment, ids -> opened = id to attachment; scope = ids },
                    onWatchVideos = { id, attachment, ids -> videoSequence = Triple(id, attachment, ids) })
            }
        }

        val filters = compose.onNodeWithTag("collection-filters").assertIsDisplayed()
        compose.onNodeWithText("Все").assertIsSelected()
        waitForTile("gallery-ui-second")
        val tall = media("gallery-ui-first").getUnclippedBoundsInRoot()
        val wide = media("gallery-ui-second").getUnclippedBoundsInRoot()
        assertNotEquals(tall.left, wide.left)
        assertTrue(tall.bottom - tall.top > wide.bottom - wide.top)
        assertTrue(tall.top >= filters.getUnclippedBoundsInRoot().bottom)
        compose.onNodeWithText("Мастерская керамики").assertDoesNotExist()
        compose.onNodeWithTag("material-${note.id}").assertExists()
        compose.onRoot().captureRoboImage("recovery-collection-flat.png")
        media("gallery-ui-second").performTouchInput { longClick() }
        compose.onNodeWithText("Ракурс изображения").assertIsDisplayed()
        compose.onNodeWithContentDescription("Закрыть настройку ракурса").performClick()
        media("gallery-ui-second").performTouchInput { click() }
        compose.runOnIdle {
            assertEquals(carousel.id to "gallery-ui-second", opened)
            assertEquals(listOf(carousel.id, clip.id, note.id), scope)
        }

        compose.onNodeWithText("Видео").performClick()
        media("gallery-ui-video").assertIsDisplayed()
        compose.onNodeWithContentDescription("Действия в коллекции").performClick()
        compose.onNodeWithText("Видео на весь экран").performClick()
        compose.runOnIdle { assertEquals(Triple(clip.id, "gallery-ui-video", listOf(clip.id)), videoSequence) }
        compose.onNodeWithTag("material-cover-kind-collection-gallery-ui-video", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("media-play-mark", useUnmergedTree = true).assertDoesNotExist()
        media("gallery-ui-first").assertDoesNotExist()
        compose.onNodeWithText("Фото").performClick()
        media("gallery-ui-first").assertIsDisplayed()
        media("gallery-ui-video").assertDoesNotExist()
        compose.onNodeWithText("Другие").performClick()
        compose.onNodeWithTag("material-${note.id}").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(note.id to null, opened)
            assertEquals(listOf(note.id), scope)
        }
        compose.onNodeWithText("Все").performClick()
        filters.performScrollToIndex(1)
        compose.onNodeWithText("По папкам").performClick()
        waitForTile("gallery-ui-first")
        assertTrue(compose.onAllNodesWithText("Мастерская керамики").fetchSemanticsNodes().isNotEmpty())
        compose.onNodeWithTag("material-${note.id}").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(note.id to null, opened) }
        compose.onRoot().captureRoboImage("recovery-collection-grouped.png")
    }
}
