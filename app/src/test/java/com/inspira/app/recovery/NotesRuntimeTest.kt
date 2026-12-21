package com.inspira.app.recovery

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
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

    @Test fun byTypeUsesWideCardsExceptForReelsAndGridsKeepFixedSlots() {
        fun material(id: String, reel: Boolean = false, savedAt: Long = 1) = LibraryEntry(JSONObject().put("id", id).put("savedAt", savedAt)
            .put("sourceUrl", if (reel) "https://www.instagram.com/reel/$id/" else "https://example.com/$id"))
        val entries = listOf(material("reel1", true), material("article"), material("reel2", true),
            material("video"), material("scan"), material("reel3", true, 0))
        val automatic = catalogPlacements(entries, CatalogLayout.Automatic, largeText = false)
        assertEquals(listOf("article", "reel2", "reel3", "video", "scan", "reel1"), automatic.map { it.entry.id })
        assertTrue(automatic.subList(1, 3).all { it.coverRatio == CatalogReelRatio && it.span == CatalogSpan / 2 })
        assertEquals(CatalogSpan, automatic.last().span)
        assertEquals(CatalogAutomaticPhotoRatio, automatic.last().coverRatio)
        val backlog = List(12) { material("photo$it") }
        val oldReel = material("old", true, 1)
        val newReel = material("new", true, 2)
        assertEquals(oldReel, catalogPlacements(listOf(oldReel) + backlog, CatalogLayout.Automatic, false).last().entry)
        val paired = catalogPlacements(listOf(newReel) + backlog + oldReel, CatalogLayout.Automatic, false)
        assertEquals(listOf(newReel, oldReel), paired.take(2).map(CatalogPlacement::entry))
        assertTrue(automatic.filterNot { it.entry.isReel() }.all { it.coverRatio == 3f / 2f && it.span == CatalogSpan })
        for (mode in listOf(CatalogLayout.TwoColumns, CatalogLayout.ThreeColumns)) {
            val plan = catalogPlacements(entries, mode, largeText = false)
            assertEquals(entries, plan.map { it.entry })
            val ratio = if (mode == CatalogLayout.TwoColumns) 2f / 3f else 3f / 4f
            assertTrue(plan.all { it.coverRatio == ratio && it.span == CatalogSpan / mode.columns })
        }
        assertTrue(catalogPlacements(entries, CatalogLayout.Automatic, largeText = true).all { it.span == CatalogSpan })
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
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("notes-body-field").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("note-editor-screen").assertDoesNotExist()
        compose.onNode(hasSetTextAction() and hasText("Название")).performTextInput("План поездки")
        compose.onNodeWithTag("notes-body-field").performTextInput("Билеты и маршрут")
        compose.onNodeWithText("Сохранить заметку").performClick()
        compose.waitUntil(15_000) { store.entries.value.any { it.savedInNotes && it.title == "План поездки" } }
        val id = store.entries.value.single { it.savedInNotes && it.title == "План поездки" }.id
        compose.onNodeWithTag("material-edit-$id", useUnmergedTree = true).performClick()
        compose.onNodeWithText("Редактировать заметку").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("notes-body-field").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("note-editor-screen").assertIsDisplayed()
        compose.onNodeWithContentDescription("Библиотека").assertDoesNotExist()
        compose.onNodeWithTag("notes-body-field").performTextReplacement("Маршрут обновлён")
        compose.onNodeWithText("Сохранить заметку").performClick()
        compose.waitUntil(15_000) { store.entries.value.any { it.id == id && "Маршрут обновлён" in it.readerBody } }
        compose.onNodeWithContentDescription("Поиск в заметках").performClick()
        compose.onNodeWithTag("notes-query").performTextInput("Маршрут")
        compose.onNodeWithTag("material-$id").assertIsDisplayed()
        compose.onNodeWithContentDescription("Закрыть поиск заметок").performClick()
        compose.onNodeWithContentDescription("Действия с заметками").performClick()
        compose.onNodeWithText("Поиск в библиотеке").performClick()
        compose.onNodeWithTag("library-search").assertIsDisplayed()
        compose.onNodeWithContentDescription("Закрыть поиск").performClick()
        compose.onNodeWithTag("notes-screen").assertIsDisplayed()
        compose.onRoot().captureRoboImage("notes-tab.png")
        compose.onNodeWithContentDescription("Библиотека").performClick()
        compose.onNodeWithTag("material-$id").assertDoesNotExist()
    }

    @Test fun formattedPasteAndProofreadingCanBeAppliedUndoneAndSaved() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = LibraryStore.get(context)
        val note = store.saveSharedContent("Старая заметка", JSONArray(), saveInNotes = true)
        compose.setContent { RecoveryApp() }
        compose.waitUntil(15_000) { compose.onAllNodesWithTag("unified-catalog").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Заметки").performClick()
        compose.onNodeWithTag("material-edit-$note", useUnmergedTree = true).performClick()
        compose.onNodeWithText("Редактировать заметку").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("notes-body-field").fetchSemanticsNodes().isNotEmpty() }
        val field = compose.onNodeWithTag("notes-body-field")
        field.performTextClearance()
        compose.runOnIdle {
            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(
                ClipData.newHtmlText("Текст", "зделать сайт", "<b>зделать</b> сайт"),
            )
        }
        fun editorAction(label: String) {
            compose.onNodeWithContentDescription("Действия редактора").performClick()
            compose.onNodeWithText(label).performClick()
        }
        editorAction("Вставить с форматированием")
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("зделать сайт")).fetchSemanticsNodes().isNotEmpty() }
        fun applyCorrection() {
            editorAction("Корректура текста")
            compose.onNodeWithText("Проверить текст").performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithText("Предлагаемые правки").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Применить правки").performClick()
        }
        applyCorrection()
        field.assertTextContains("сделать сайт")
        editorAction("Отменить корректуру")
        field.assertTextContains("зделать сайт")
        editorAction("Повторить правку")
        field.assertTextContains("сделать сайт")
        compose.onNodeWithTag("note-mode-Ai").performClick()
        compose.onNodeWithTag("note-ai-Improve").assertIsDisplayed()
        compose.onRoot().captureRoboImage("workspace-note-ai-toolbar.png")
        compose.onNodeWithText("Сохранить заметку").performClick()
        compose.waitUntil(15_000) { store.find(note)?.readerBody == "сделать сайт" }
        val saved = checkNotNull(store.find(note))
        val span = formattedNoteText(saved.readerBody, saved.json.text(NoteFormattingKey)).spanStyles.single()
        assertEquals(FontWeight.Bold, span.item.fontWeight)
        assertEquals("сделать", saved.readerBody.substring(span.start, span.end))
        assertEquals(listOf("Старая заметка"), saved.aiNoteVersions().map { it.text.body })
    }

    @Test fun aiNoteHistoryPreviewsPastTextAndRestoresOnlyAfterSaving() {
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        val origin = store.saveSharedContent("Материал", JSONArray())
        val source = aiCenterSource(checkNotNull(store.find(origin)), "Текст", "Материал")
        val result = AiCenterResult(AiCenterTask.Summary, "Исходный конспект", listOf(source), "test")
        val id = store.saveAiCenterResult(result, result.text)
        compose.setContent { RecoveryApp() }
        compose.waitUntil(15_000) { compose.onAllNodesWithTag("unified-catalog").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Заметки").performClick()
        fun editNote() {
            compose.onNodeWithTag("material-edit-$id", useUnmergedTree = true).performClick()
            compose.onNodeWithText("Редактировать заметку").performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithTag("notes-body-field").fetchSemanticsNodes().isNotEmpty() }
        }
        editNote()
        compose.onNodeWithTag("notes-body-field").performTextReplacement("Мои уточнения")
        compose.onNodeWithText("Сохранить заметку").performClick()
        compose.waitUntil(15_000) { store.find(id)?.readerBody == "Мои уточнения" &&
            compose.onAllNodesWithTag("note-editor-screen").fetchSemanticsNodes().isEmpty() }
        editNote()
        compose.onNodeWithContentDescription("Действия редактора").performClick()
        compose.onNodeWithText("История версий").performClick()
        compose.onNodeWithTag("ai-note-version-0").performClick()
        compose.onNodeWithText("Выбранная версия").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Восстановить в черновик").performClick()
        compose.onNodeWithTag("notes-body-field").assertTextContains(result.text)
        assertEquals("Мои уточнения", store.find(id)?.readerBody)
        compose.onNodeWithText("Сохранить заметку").performClick()
        compose.waitUntil(15_000) { store.find(id)?.readerBody == result.text }
        val restored = checkNotNull(store.find(id))
        assertEquals(listOf("Мои уточнения", result.text), restored.aiNoteVersions().map { it.text.body })
        assertEquals(listOf(origin), restored.noteMaterialIds)
    }

    @Test fun editorKeepsDraftAndBuildsMarkdownChecklistAndMaterialLinks() {
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        val reference = store.saveSharedContent("Руководство к выпуску", JSONArray())
        val note = store.saveSharedContent("Черновик редактора", JSONArray(), saveInNotes = true, configureNote = {
            it.applyNoteOrganization("Работа", false, NoteView.Instructions)
            it.put(NoteMarkdownKey, true)
        })
        compose.setContent { RecoveryApp() }
        compose.waitUntil(15_000) { compose.onAllNodesWithTag("unified-catalog").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Заметки").performClick()
        fun editNote() {
            compose.onNodeWithTag("material-edit-$note", useUnmergedTree = true).performClick()
            compose.onNodeWithText("Редактировать заметку").performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithTag("notes-body-field").fetchSemanticsNodes().isNotEmpty() }
        }
        editNote()
        compose.onNodeWithTag("notes-body-field").performTextReplacement("- [ ] Проверить документы")
        compose.onNodeWithContentDescription("Закрыть заметку").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("notes-body-field").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithTag("material-edit-$note", useUnmergedTree = true).performClick()
        compose.onNodeWithText("Закрепить").performClick()
        compose.waitUntil(10_000) { store.find(note)?.notePinned == true }
        editNote()
        compose.onNodeWithTag("notes-body-field").assertTextContains("- [ ] Проверить документы")
        compose.onNodeWithContentDescription("Предпросмотр").performClick()
        compose.onNodeWithText("Проверить документы").performScrollTo().performClick()
        compose.onNodeWithTag("note-markdown-preview").performScrollTo()
        compose.onRoot().captureRoboImage("workspace-note-editor.png")
        compose.onNodeWithContentDescription("Добавить вложение").performClick()
        compose.onNodeWithText("Материал из библиотеки").performClick()
        compose.onNodeWithText("Руководство к выпуску").performClick()
        compose.onNodeWithText("Готово").performClick()
        compose.onNodeWithText("Сохранить заметку").performClick()
        compose.waitUntil(15_000) { store.find(note)?.noteMaterialIds == listOf(reference) }
        assertEquals("- [x] Проверить документы", store.find(note)?.readerBody)
        assertTrue(store.find(note)?.notePinned == true)
        assertEquals("Работа", store.find(note)?.noteFolder)
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("notes-screen").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Закреплённые").assertIsDisplayed()
        compose.onNodeWithText("Проверить документы").assertIsDisplayed()
        compose.onNodeWithText("- [x] Проверить документы").assertDoesNotExist()
        compose.onRoot().captureRoboImage("workspace-notes.png")
        editNote()
        compose.onNodeWithContentDescription("Действия редактора").performClick()
        compose.onNodeWithText("В корзину").performClick()
        compose.onNodeWithText("Переместить заметку в корзину?").assertIsDisplayed()
        compose.onNodeWithText("В корзину").performClick()
        compose.waitUntil(15_000) { store.find(note) == null }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("note-editor-screen").fetchSemanticsNodes().isEmpty() }
        assertNotNull(store.find(reference))
        assertTrue(store.deletedEntries().any { it.entry.id == note })
        compose.onNodeWithTag("notes-screen").assertIsDisplayed()
        compose.onNodeWithTag("material-$note").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun quickNoteExpandsWithItsDraftAndCanUseTheFullscreenToolbar() {
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        val fontScale = mutableFloatStateOf(1f)
        compose.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, fontScale.floatValue)) { RecoveryApp() }
        }
        compose.waitUntil(15_000) { compose.onAllNodesWithTag("unified-catalog").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Заметки").performClick()
        compose.onNodeWithTag("notes-category-Documents").assertDoesNotExist()
        compose.onNodeWithContentDescription("Новая заметка").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("notes-body-field").fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasSetTextAction() and hasText("Название")).performTextInput("Важная запись")
        compose.onNodeWithTag("notes-body-field").performTextInput("Проверить вложения")
        compose.onNodeWithText("Открыть редактор").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("note-editor-screen").fetchSemanticsNodes().isNotEmpty() &&
            compose.onAllNodesWithTag("notes-body-field").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("notes-body-field").assertTextContains("Проверить вложения")
        compose.onNodeWithContentDescription("Название").assertTextContains("Важная запись")
        compose.onRoot().captureRoboImage("workspace-note-editor-320.png")
        compose.runOnIdle { fontScale.floatValue = 2f }
        compose.onNodeWithContentDescription("Добавить вложение").assertIsDisplayed()
        compose.onNodeWithContentDescription("Форматирование").performClick()
        compose.onNodeWithText("Заголовок").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Список").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Чек-лист").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithTag("notes-body-field").assertTextContains("- [ ] Проверить вложения")
        compose.onNodeWithContentDescription("Закрепить заметку").performClick()
        compose.onRoot().captureRoboImage("workspace-note-editor-320-large.png")
        compose.onNodeWithText("Сохранить заметку").assertIsDisplayed().performClick()
        compose.waitUntil(15_000) { store.entries.value.any { it.savedInNotes && it.title == "Важная запись" } }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("notes-screen").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(store.entries.value.single { it.title == "Важная запись" }.notePinned)
        compose.onNodeWithTag("notes-screen").assertIsDisplayed()
        compose.onNodeWithText("Закреплённые").assertIsDisplayed()
    }

    @Test fun maxAndVkReferencesHaveTheirOwnTabAndKeepOriginalRecords() {
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        val max = "https://max.ru/c/-78461781216518/AaJo8FyrBfg"
        val vk = "https://vk.com/wall-23946501_9796"
        val maxId = store.saveUrl(max)
        val vkId = store.saveUrl(vk)
        store.edit(maxId) {
            val serviceLogo = image(store, "old-max-logo", android.graphics.Color.BLUE)
                .put("role", "POSTER").put("originUrl", "https://max.ru/s/img/og-logo.png")
            it.put("state", "PARTIAL").put("attachments", JSONArray().put(serviceLogo)).put("note", "Ссылка на встречу")
        }
        store.edit(vkId) { it.put("state", "PARTIAL") }
        val real = store.saveUrl("https://vk.com/wall-23946501_9797")
        store.edit(real) {
            it.put("state", "READY").put("attachments", JSONArray().put(image(store, "vk-photo", android.graphics.Color.GREEN)))
        }
        assertFalse(checkNotNull(store.find(real)).isNotesLink())
        val broken = store.saveUrl("https://example.com/failed-import")
        store.edit(broken) { it.put("state", "FAILED") }
        val emptyNote = store.saveSharedContent("Временная заметка", JSONArray(), saveInNotes = true)
        store.edit(emptyNote) { it.put("title", "").put("originalText", "") }
        assertTrue(checkNotNull(store.find(maxId)).isNotesLink())
        assertTrue(checkNotNull(store.find(vkId)).isNotesLink())
        assertFalse(checkNotNull(store.find(vkId)).let {
            LibraryEntry(JSONObject(it.json.toString()).put("state", "PROCESSING"))
        }.isNotesLink())
        assertFalse(checkNotNull(store.find(vkId)).let {
            LibraryEntry(JSONObject(it.json.toString()).put("originalText", "Текст публикации"))
        }.isNotesLink())

        compose.setContent { RecoveryApp() }
        compose.waitUntil(15_000) { compose.onAllNodesWithTag("unified-catalog").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("material-$real").assertExists()
        compose.onNodeWithTag("material-$maxId").assertDoesNotExist()
        compose.onNodeWithTag("material-$vkId").assertDoesNotExist()
        compose.onNodeWithTag("catalog-mode-project").performClick().assertIsSelected()
        compose.onNodeWithTag("project-material-$maxId").assertIsDisplayed()
        compose.onNodeWithTag("project-material-$vkId").assertIsDisplayed()
        compose.onNodeWithTag("project-material-$real").assertDoesNotExist()
        compose.onNodeWithTag("material-grid").performScrollToKey(emptyNote)
        compose.onNodeWithTag("project-material-$emptyNote").assertExists()
        compose.onNodeWithTag("project-material-$broken").assertExists()
        compose.onNodeWithContentDescription("Редактировать заметку").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("notes-body-field").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("notes-body-field").performTextInput("Заметка восстановлена")
        compose.onNodeWithText("Сохранить заметку").performClick()
        compose.waitUntil(5_000) { store.find(emptyNote)?.sourceReaderBody == "Заметка восстановлена" }
        compose.onNodeWithTag("project-material-$emptyNote").assertDoesNotExist()
        compose.onRoot().captureRoboImage("recovery-catalog-project.png")
        compose.onNodeWithTag("catalog-mode-auto").performClick()
        compose.onNodeWithContentDescription("Заметки").performClick()
        compose.onNodeWithTag("notes-link-$maxId").assertDoesNotExist()
        compose.onNodeWithTag("material-$emptyNote").assertExists()
        compose.onNodeWithTag("notes-links-tab").performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithTag("notes-link-$maxId").assertIsDisplayed()
        compose.onNodeWithTag("notes-link-$vkId").assertIsDisplayed()
        compose.onNodeWithTag("notes-link-$real").assertDoesNotExist()
        compose.onRoot().captureRoboImage("recovery-notes-links.png")
        compose.onNodeWithTag("notes-link-$maxId").performClick()
        compose.onNodeWithText("Материал").assertIsDisplayed()
        compose.onNodeWithContentDescription("Назад").performClick()
        compose.onNodeWithTag("notes-links-tab").assertIsSelected()
        assertTrue(maxId in store.search("Ссылка на встречу"))
        assertEquals(max, store.find(maxId)?.url)
        assertEquals(vk, store.find(vkId)?.url)
        store.edit(vkId) { it.put("state", "READY").put("originalText", "Доступное содержимое публикации") }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("notes-link-$vkId").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithContentDescription("Библиотека").performClick()
        compose.onNodeWithTag("material-$vkId").assertExists()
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
