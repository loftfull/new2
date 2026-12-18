package com.inspira.app.recovery

import android.graphics.Bitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.ByteArrayOutputStream
import java.util.UUID

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h800dp-xhdpi")
class NotesRuntimeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun autoGridFillsRowsAndMovesUnmatchedPortraitsBelow() {
        for (size in 1..10) {
            val portraits = (1..size).map { CatalogPackingInput("portrait-$it", .65f) }
            val items = listOf(CatalogPackingInput("landscape-1", 1.8f)) + portraits +
                listOf(CatalogPackingInput("landscape-2", 1.8f), CatalogPackingInput("unusual", .2f))
            for (columns in 2..3) {
                val plan = packCatalogCovers(items, columns)
                assertEquals(items.map { it.id }.toSet(), plan.map { it.id }.toSet())
                assertEquals(items.size, plan.size)
                var occupied = 0
                plan.forEach { item ->
                    occupied += item.span
                    assertTrue(occupied <= CatalogSpan)
                    if (occupied == CatalogSpan) occupied = 0
                }
                assertEquals(0, occupied)
                assertEquals("unusual", plan.last().id)
            }
        }
    }

    @Test fun compatiblePortraitsFillARowAcrossAnInterveningWideCover() {
        val plan = packCatalogCovers(listOf(
            CatalogPackingInput("portrait", .62f),
            CatalogPackingInput("wide", 1.77f),
            CatalogPackingInput("portrait-nearby", .71f),
            CatalogPackingInput("substitute", null, substitute = true),
            CatalogPackingInput("extra-long", .25f),
        ), 2)
        assertEquals(listOf("portrait", "portrait-nearby", "wide", "substitute", "extra-long"), plan.map { it.id })
        assertEquals(CatalogSpan, plan[0].span + plan[1].span)
        assertTrue(plan[3].centered)
    }

    @Test fun feedCarouselSwipesAndOpensTheCurrentSlideWithoutAFallbackCaption() {
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        val photos = listOf(image(store, "first", android.graphics.Color.RED), image(store, "second", android.graphics.Color.BLUE))
        val entry = LibraryEntry(JSONObject().put("id", "feed-carousel").put("title", "Публикация Instagram")
            .put("sourceUrl", "https://www.instagram.com/p/FeedCarouselTest/").put("state", "READY")
            .put("attachments", JSONArray(photos)))
        var opened: String? = null
        var edits = 0
        compose.setContent { RecoveryTheme { MaterialTile(entry, store, 1, feedView = true,
            onEdit = { edits++ }, onOpenSlide = { opened = it }) {} } }
        val pager = compose.onNodeWithTag("feed-carousel-${entry.id}", useUnmergedTree = true)
        pager.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Слайд 1 из 2"))
        compose.onNodeWithTag("title-${entry.id}", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("material-edit-${entry.id}", useUnmergedTree = true).performClick()
        compose.onNodeWithText("Изменить название, тему или раздел").performClick()
        val image = compose.onNodeWithTag("feed-carousel-slide-first", useUnmergedTree = true)
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("feed-carousel-slide-first", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        image.performTouchInput { swipeLeft() }
        pager.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Слайд 2 из 2"))
        compose.onNodeWithTag("feed-carousel-slide-second", useUnmergedTree = true).performClick()
        compose.runOnIdle { assertEquals("second", opened); assertEquals(1, edits) }
        compose.onRoot().captureRoboImage("notes-feed-carousel.png")
    }

    @Test fun notesTabCreatesAndEditsTextAndOpensSearchInTheHeader() {
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        compose.setContent { RecoveryApp() }
        compose.waitUntil(15_000) { compose.onAllNodesWithTag("unified-catalog").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Заметки").performClick()
        compose.onNodeWithTag("notes-screen").assertIsDisplayed()
        compose.onNodeWithContentDescription("Новая заметка").performClick()
        compose.onNode(hasSetTextAction() and hasText("Название")).performTextInput("План поездки")
        compose.onNodeWithTag("notes-body-field").performTextInput("Билеты и маршрут")
        compose.onNodeWithText("Сохранить заметку").performClick()
        compose.waitUntil(15_000) { store.entries.value.any { it.savedInNotes && it.title == "План поездки" } }
        val id = store.entries.value.single { it.savedInNotes && it.title == "План поездки" }.id
        compose.onNodeWithTag("material-edit-$id", useUnmergedTree = true).performClick()
        compose.onNodeWithText("Редактировать заметку").performClick()
        compose.onNodeWithTag("notes-body-field").performTextReplacement("Маршрут обновлён")
        compose.onNodeWithText("Сохранить заметку").performClick()
        compose.waitUntil(15_000) { store.entries.value.any { it.id == id && "Маршрут обновлён" in it.readerBody } }
        compose.onNodeWithContentDescription("Поиск в библиотеке").performClick()
        compose.onNodeWithTag("library-search").assertIsDisplayed()
        compose.onNodeWithContentDescription("Закрыть поиск").performClick()
        compose.onNodeWithTag("notes-screen").assertIsDisplayed()
        compose.onRoot().captureRoboImage("notes-tab.png")
        compose.onNodeWithContentDescription("Библиотека").performClick()
        compose.onNodeWithTag("material-$id").assertDoesNotExist()
    }

    @Test fun notesKeepPhotoOrderAndSavePartsWithProvenanceAndWithoutACollection() {
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        val photos = listOf(image(store, "b", android.graphics.Color.BLUE), image(store, "a", android.graphics.Color.RED))
        val note = store.saveSharedContent("Поездка", JSONArray(photos), saveInNotes = true)
        val entry = checkNotNull(store.find(note))
        assertEquals("Карусель", entry.format)
        assertEquals(listOf("b", "a"), galleryAssets(entry, null).map { it.text("id") })
        val notePhoto = checkNotNull(store.find(store.savePartToNotes(note, PostPart.Media(photos[0]))))
        val noteText = checkNotNull(store.find(store.savePartToNotes(note, PostPart.Text("Выдержка из заметки"))))
        assertTrue(notePhoto.savedInNotes && noteText.savedInNotes)
        assertEquals(note, notePhoto.json.getJSONObject("recoveryPartOrigin").text("materialId"))
        assertEquals(photos[0].text("sha256"), notePhoto.attachments.single().text("sha256"))
        assertEquals("Выдержка из заметки", noteText.readerBody)
        assertTrue(store.collections.value.isEmpty())
        assertTrue(noteText.id in store.search("Выдержка"))
        assertTrue(note in store.search("Поездка"))
        val archive = ByteArrayOutputStream().also(store::exportArchive).toByteArray()
        LibraryStore(ApplicationProvider.getApplicationContext(), projectId = UUID.randomUUID().toString()).use { profile ->
            assertNull(profile.find(note))
            profile.importPortableArchive(archive.inputStream())
            val restored = checkNotNull(profile.find(note))
            assertTrue(restored.savedInNotes)
            assertEquals(listOf("b", "a"), galleryAssets(restored, null).map { it.text("id") })
            val copied = checkNotNull(profile.find(notePhoto.id))
            assertEquals(note, copied.json.getJSONObject("recoveryPartOrigin").text("materialId"))
            assertEquals(photos[0].text("sha256"), hash(checkNotNull(profile.localFile(copied.attachments.single()))))
        }
    }

    private fun image(store: LibraryStore, id: String, color: Int): JSONObject {
        val file = File.createTempFile("test-note-", ".png", store.mediaRoot)
        val bitmap = Bitmap.createBitmap(48, 32, Bitmap.Config.ARGB_8888)
        try { bitmap.eraseColor(color); file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        finally { bitmap.recycle() }
        val sha = hash(file)
        val stored = File(store.mediaRoot, sha)
        if (!stored.isFile) check(file.renameTo(stored)) else file.delete()
        return JSONObject().put("id", id).put("sha256", sha).put("role", "CONTENT").put("fileName", "$sha.png")
            .put("mimeType", "image/png").put("width", 48).put("height", 32).put("byteSize", stored.length())
    }
}
