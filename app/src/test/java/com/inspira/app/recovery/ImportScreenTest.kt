package com.inspira.app.recovery

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "ru-rRU-w393dp-h820dp-xhdpi")
class ImportScreenTest {
    @get:Rule val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val sample = "https://example.invalid/field-notes"
    private var saved = emptyList<String>()

    private fun open(store: LibraryStore, share: Intent? = null, files: List<String> = emptyList(),
        onOpenAiSettings: () -> Unit = {}, previewWait: (() -> Unit)? = null,
        aiSender: (suspend (RecoveryAiConfig, String, org.json.JSONObject) -> String)? = null,
        previewForUrl: ((String) -> ImportPreview?)? = null,
    ) {
        compose.setContent {
            RecoveryTheme {
                AddMaterialSheet(share, null, store, listOf("Наука", "Путешествия"),
                    TagAliases(), store.collections.value,
                    null, null, null, files, {}, {}, {}, {}, {},
                    { ids, _, _, _ -> saved = ids },
                    previewLoader = { _, url ->
                        previewWait?.invoke()
                        if (previewForUrl != null) previewForUrl(url) else ImportPreview("example.invalid", "Статья", "Наблюдения в полевых условиях",
                            "Лаборатория", "Как вести журнал наблюдений и организовать результаты исследования. #наблюдения",
                            hashtags = listOf("#наблюдения"))
                    }, onOpenAiSettings = onOpenAiSettings, aiSender = aiSender)
            }
        }
    }

    private fun capture(name: String) {
        val directory = System.getProperty("kh.import.captureDir") ?: return
        File(directory).mkdirs()
        compose.onRoot().captureRoboImage(File(directory, "$name.png").absolutePath)
    }

    @Test fun manualDestinationWinsOverACollectionSuggestion() {
        LibraryStore(context).use { store ->
            store.createCollection("Travel inspiration")
            val share = Intent(Intent.ACTION_SEND).apply { putExtra(Intent.EXTRA_TEXT, sample) }
            open(store, share, previewForUrl = {
                ImportPreview("example.invalid", "Статья", description = "Travel inspiration from the Andes")
            })
            compose.waitUntil(12_000) {
                compose.onAllNodesWithText("Подходит к коллекции «Travel inspiration»").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("capture-destination-Collections").assertIsSelected()
            compose.onNodeWithTag("capture-destination-Library").performScrollTo().performClick()
            compose.onNodeWithTag("capture-destination-Library").assertIsSelected()
            compose.onNodeWithText("Сохранить").performClick()
            compose.waitUntil(12_000) { saved.isNotEmpty() }
            val id = saved.single()
            assertTrue(store.collectionsFor(id).isEmpty())
            assertTrue(!requireNotNull(store.find(id)).captureOutsideLibrary)
        }
    }

    @Test fun automaticCollectionSavesToTheMatchedCollection() {
        LibraryStore(context).use { store ->
            val collection = store.createCollection("Travel inspiration")
            val share = Intent(Intent.ACTION_SEND).apply { putExtra(Intent.EXTRA_TEXT, sample) }
            open(store, share, previewForUrl = {
                ImportPreview("example.invalid", "Статья", description = "Travel inspiration from the Andes")
            })
            compose.waitUntil(12_000) {
                compose.onAllNodesWithText("Подходит к коллекции «Travel inspiration»").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Сохранить").performClick()
            compose.waitUntil(12_000) { saved.isNotEmpty() }
            assertEquals(setOf(collection), store.collectionsFor(saved.single()))
            assertTrue(requireNotNull(store.find(saved.single())).captureOutsideLibrary)
        }
    }

    @Test fun explicitPersonalIntentCreatesALinkedNote() {
        LibraryStore(context).use { store ->
            val share = Intent(Intent.ACTION_SEND).apply { putExtra(Intent.EXTRA_TEXT, sample) }
            open(store, share)
            compose.onNodeWithTag("import-note").performScrollTo().performTextInput("Заметка для себя: проверить факты")
            compose.onNodeWithTag("capture-destination-Notes").assertIsSelected()
            compose.onNodeWithText("Сохранить").performClick()
            compose.waitUntil(12_000) { saved.isNotEmpty() }
            val linked = store.entries.value.single { saved.single() in it.noteMaterialIds }
            assertTrue(linked.savedInNotes)
        }
    }

    @Test fun chooserAndQuickSaveHaveSingleEntryAndAnIndependentPreview() {
        LibraryStore(context).use { store ->
            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("URL", sample))
            open(store)
            compose.onNodeWithText("Выбрать файлы").assertIsDisplayed()
            compose.onNodeWithText("Создать карусель").assertIsDisplayed()
            capture("ADD-01-entry")
            compose.onNodeWithTag("paste-link").performClick()
            compose.onNodeWithText("Выбрать файлы").assertDoesNotExist()
            compose.waitUntil(12_000) { compose.onAllNodesWithText("Наблюдения в полевых условиях").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("capture-destination-Library").assertIsSelected()
            compose.onNodeWithText("AI недоступен", substring = true).assertExists()
            compose.onNodeWithText("Сохранить").assertIsDisplayed()
            capture("ADD-03-quick")
            compose.onNodeWithText("Сохранить").performClick()
            compose.waitUntil(12_000) { saved.isNotEmpty() }
            val entry = requireNotNull(store.find(saved.single()))
            assertEquals(sample, entry.url)
            assertEquals("Наблюдения в полевых условиях", entry.title)
            assertEquals("fallback", entry.json.text("recoveryTitleOrigin"))
            assertEquals("Как вести журнал наблюдений и организовать результаты исследования. #наблюдения",
                entry.json.optJSONObject("recoveryPreviewMetadata")?.text("description"))
            assertEquals(emptyList<String>(), entry.manualTags)
        }
    }

    @Test
    @Config(qualifiers = "ru-rRU-w320dp-h620dp-xhdpi")
    fun unifiedFormKeepsNoteTopicCollectionsAndConfirmedTags() {
        LibraryStore(context).use { store ->
            val a = store.createCollection("Работа")
            val b = store.createCollection("Архив")
            val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, sample)
            open(store, share)
            compose.waitUntil(12_000) { compose.onAllNodesWithText("Наблюдения в полевых условиях").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Дополнительные параметры").assertDoesNotExist()
            compose.onNodeWithText("Сохранить").assertIsDisplayed()
            compose.onNodeWithTag("import-note").performScrollTo().performTextInput("Заметка из окна импорта")
            compose.onNodeWithTag("import-note").assertTextContains("Заметка из окна импорта")
            capture("ADD-form-note-320dp")
            compose.onNodeWithContentDescription("Название материала").performScrollTo().performClick()
            compose.onNodeWithTag("import-title").performScrollTo().performTextReplacement("Мой полевой дневник")
            compose.onNodeWithText("Основная тема").performScrollTo().performClick()
            compose.onNodeWithText("Создать тему").assertIsDisplayed()
            capture("ADD-04-topic-picker")
            compose.onNodeWithText("Наука").performScrollTo().performClick()
            compose.onNodeWithText("Готово").assertIsDisplayed().performClick()
            compose.onNodeWithText("Также добавить…").performScrollTo().performClick()
            compose.onNodeWithTag("capture-collections").performScrollTo().performClick()
            compose.onNodeWithText("Создать коллекцию").assertIsDisplayed()
            capture("ADD-04-collection-picker")
            compose.onNodeWithText("Работа").performScrollTo().performClick()
            compose.onNodeWithText("Архив").performScrollTo().performClick()
            compose.onNodeWithText("Готово").assertIsDisplayed().performClick()
            compose.onNodeWithTag("import-tags-action").performScrollTo().performClick()
            compose.onNodeWithTag("tag-picker-input").performScrollTo().performTextInput("Полевой дневник наблюдений")
            capture("ADD-tags-manual-entry-320dp")
            compose.onNodeWithTag("tag-picker-input").performImeAction()
            capture("ADD-tags-confirmed-320dp")
            compose.onNodeWithText("Готово").assertIsDisplayed().performClick()
            compose.onNodeWithText("Сохранить").assertIsDisplayed().performClick()
            compose.waitUntil(12_000) { saved.isNotEmpty() }
            val id = saved.single()
            assertEquals("Наука", store.find(id)?.topic)
            assertEquals("Мой полевой дневник", store.find(id)?.title)
            assertEquals("Заметка из окна импорта", store.find(id)?.note)
            assertEquals(setOf(a, b), store.collectionsFor(id))
            assertEquals(listOf("Полевой дневник наблюдений"), store.find(id)?.tags)
        }
    }

    @Test fun systemBackFromTagPickerReturnsToTheSameImport() {
        LibraryStore(context).use { store ->
            val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, sample)
            open(store, share)
            compose.onNodeWithTag("import-tags-action").performScrollTo().performClick()
            compose.onNodeWithText("Теги материала").assertIsDisplayed()
            androidx.test.espresso.Espresso.pressBack()
            compose.onNodeWithText("Сохранить").assertIsDisplayed()
            compose.onNodeWithTag("import-url").assertTextContains(sample)
        }
    }

    @Test
    @Config(qualifiers = "ru-rRU-w320dp-h640dp-xhdpi")
    fun returnFromTagsKeepsTheFormScrollAndTheSaveButton() {
        LibraryStore(context).use { store ->
            val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, sample)
            open(store, share)
            val tags = compose.onNodeWithTag("import-tags-action")
            val scroll = compose.onNodeWithTag("import-panel-scroll")
            fun position() = scroll.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
            compose.onNodeWithText("Также добавить…").performScrollTo().performClick()
            tags.performScrollTo()
            val before = position()
            assertTrue(before > 0)
            tags.performClick()
            compose.onNodeWithText("Теги материала").assertIsDisplayed()
            compose.onNodeWithContentDescription("Назад к материалу").performClick()
            assertEquals(before, position(), 2f)
            compose.onNodeWithText("Закрыть дополнительные направления").assertExists()
            compose.onNodeWithText("Сохранить").assertIsDisplayed()
            capture("MOTION-form-return-320dp")
        }
    }

    @Test fun emptyAndInvalidLinkDoNotEnableSave() {
        LibraryStore(context).use { store ->
            context.getSystemService(ClipboardManager::class.java).clearPrimaryClip()
            open(store)
            compose.onNodeWithTag("paste-link").performClick()
            compose.onNodeWithText("Сохранить").assertIsNotEnabled()
            capture("ADD-02-empty")
            compose.onNodeWithText("Вставить").performClick()
            compose.onNodeWithText("В буфере обмена нет ссылки").assertExists()
            compose.onNodeWithTag("import-url").performTextInput("сырой текст")
            compose.onNodeWithText("Введите полную ссылку", substring = true).assertExists()
            compose.onNodeWithText("Сохранить").assertIsNotEnabled()
        }
    }
    @Test fun originalLongLinkStaysCompactAndCopiesThenClears() {
        LibraryStore(context).use { store ->
            val clipboard = context.getSystemService(ClipboardManager::class.java)
            val longLink = "$sample?original=" + "mixed-case_123".repeat(18)
            clipboard.clearPrimaryClip()
            open(store)
            compose.onNodeWithTag("paste-link").performClick()
            compose.onNodeWithContentDescription("Копировать").assertDoesNotExist()
            capture("ADD-02-empty")
            val field = compose.onNodeWithTag("import-url")
            val emptyBounds = field.getUnclippedBoundsInRoot()
            clipboard.setPrimaryClip(ClipData.newPlainText("URL", longLink))
            compose.onNodeWithText("Вставить").performClick()
            compose.onNodeWithText("Вставить").assertDoesNotExist()
            field.assertTextContains(longLink)
            val filledBounds = field.getUnclippedBoundsInRoot()
            assertTrue(filledBounds.bottom - filledBounds.top > emptyBounds.bottom - emptyBounds.top + 4.dp)
            compose.onNodeWithContentDescription("Копировать").performScrollTo().performClick()
            assertEquals(longLink, clipboard.primaryClip?.getItemAt(0)?.text?.toString())
            capture("ADD-02-long-original")
            compose.onNodeWithContentDescription("Очистить ссылку").performScrollTo().performClick()
            compose.onNodeWithText("Вставить").assertExists()
            compose.onNodeWithContentDescription("Копировать").assertDoesNotExist()
            compose.onNodeWithText("Сохранить").assertIsNotEnabled()
        }
    }

    @Test fun switchesDestinationAndAttachesTheSameMaterialToAnExistingNote() {
        LibraryStore(context).use { store ->
            val reference = store.saveSharedContent("План поездки", org.json.JSONArray(), saveInNotes = true)
            val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, sample)
            open(store, share, previewForUrl = {
                ImportPreview("Instagram", "Reels", description = "Юмор: танцевальный ролик")
            })
            val collection = compose.onNodeWithTag("capture-destination-Collections")
            compose.waitUntil(12_000) { compose.onAllNodes(hasTestTag("capture-destination-Collections") and isSelected())
                .fetchSemanticsNodes().isNotEmpty() }
            collection.assertIsSelected()
            capture("CAPTURE-collections")
            compose.onNodeWithTag("import-note").performScrollTo().performTextInput("Личная пометка")
            compose.onNodeWithTag("capture-destination-Notes").performScrollTo().performClick().assertIsSelected()
            capture("CAPTURE-notes")
            compose.onNodeWithText("Запись").performScrollTo().performClick()
            compose.onNodeWithText("План поездки").performScrollTo().performClick()
            compose.onNodeWithText("Готово").performClick()
            compose.onNodeWithTag("import-note").performScrollTo().assertTextContains("Личная пометка")
            compose.onNodeWithText("Сохранить").performClick()
            compose.waitUntil(12_000) { saved.isNotEmpty() }
            val id = saved.single()
            assertEquals(listOf(id), store.find(reference)?.noteMaterialIds)
            assertEquals("Личная пометка", store.find(id)?.note)
            assertEquals(2, store.entries.value.size)
        }
    }

    @Test fun previewCardsShowRealisticFixtureMetadataAndExpandOriginalCaption() {
        LibraryStore(context).use { store ->
            val instagram = "https://www.instagram.com/p/ExampleFixture/"
            val youtube = "https://www.youtube.com/watch?v=fixture1234"
            val plain = "https://example.invalid/"
            val photo = createPhoto("roborazzi-preview")
            val full = List(7) { "Оригинальное описание публикации с наблюдениями и подробным контекстом." }
                .joinToString(" ") + " Финальная строка. #наблюдения"
            try {
                open(store, previewForUrl = { url ->
                    when (url) {
                        instagram -> ImportPreview("Instagram", "Карусель", "Три полевых наблюдения", "Лаборатория",
                            full, 3, hashtags = listOf("#наблюдения"), image = photo, publishedAt = "2026-10-14",
                            imageCount = 2, videoCount = 1, originalCaption = full)
                        youtube -> ImportPreview("YouTube", "Видео", "Как сохранить полевые данные", "Научный канал",
                            image = photo, durationMs = 132_000)
                        sample -> ImportPreview("example.invalid", "Статья", "Полевой журнал", "Автор",
                            description = full, publishedAt = "2026-08-03")
                        plain -> ImportPreview("example.invalid", title = "Лаборатория")
                        else -> null
                    }
                })
                context.getSystemService(ClipboardManager::class.java).clearPrimaryClip()
                compose.onNodeWithTag("paste-link").performClick()
                fun changeLink(url: String, title: String, name: String) {
                    compose.onNodeWithTag("import-url").performScrollTo().performTextReplacement(url)
                    compose.waitUntil(12_000) { compose.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty() }
                    if (System.getProperty("kh.import.captureDir") != null && url in setOf(instagram, youtube)) {
                        compose.waitUntil(12_000) {
                            compose.onAllNodesWithContentDescription("Обложка публикации", useUnmergedTree = true)
                                .fetchSemanticsNodes().isNotEmpty()
                        }
                    }
                    capture(name)
                }
                changeLink(instagram, "Три полевых наблюдения", "ADD-preview-instagram-fixture")
                compose.onNodeWithText("Фото: 2", substring = true).assertExists()
                compose.onNodeWithText("Полное описание").performScrollTo().performClick()
                compose.onNodeWithText(full).assertExists()
                capture("ADD-preview-expanded")
                compose.onNodeWithText("К материалу").performClick()
                compose.onNodeWithTag("import-tags-action").performScrollTo().performClick()
                compose.onNodeWithText("#наблюдения").performScrollTo().assertExists()
                capture("ADD-tags-source-hashtags")
                compose.onNodeWithContentDescription("Назад к материалу").performClick()
                changeLink(youtube, "Как сохранить полевые данные", "ADD-preview-youtube-fixture")
                compose.onNodeWithText("2:12", substring = true).assertExists()
                compose.onNodeWithText("Три полевых наблюдения").assertDoesNotExist()
                changeLink(sample, "Полевой журнал", "ADD-preview-article-fixture")
                changeLink(plain, "Лаборатория", "ADD-preview-link-fixture")
                compose.onNodeWithTag("import-url").performScrollTo().performTextReplacement("https://offline.invalid/preview")
                compose.waitUntil(12_000) {
                    compose.onAllNodesWithText("Сведения о публикации недоступны", substring = true).fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithText("Сохранить").assertIsEnabled()
                capture("ADD-preview-unavailable")
            } finally { photo.delete() }
        }
    }

    @Test fun localFilePreviewRetainsOriginalBytes() {
        LibraryStore(context).use { store ->
            val photo = createPhoto("preview")
            try {
                open(store, files = listOf(android.net.Uri.fromFile(photo).toString()))
                compose.waitUntil(12_000) { compose.onAllNodesWithText("Сохранить").fetchSemanticsNodes().any {
                    !it.config.contains(androidx.compose.ui.semantics.SemanticsProperties.Disabled)
                } }
                compose.waitUntil(12_000) {
                    compose.onAllNodesWithContentDescription("Предпросмотр ${photo.name}").fetchSemanticsNodes().isNotEmpty() ||
                        compose.onAllNodesWithText("Предпросмотр недоступен").fetchSemanticsNodes().isNotEmpty()
                }
                capture("ADD-06-files")
                compose.onNodeWithText("Сохранить").performClick()
                compose.waitUntil(12_000) { saved.isNotEmpty() }
                val asset = requireNotNull(store.find(saved.single())).attachments.single()
                assertEquals(hash(photo), asset.text("sha256"))
            } finally { photo.delete() }
        }
    }

    @Test fun carouselKeepsSourcesAndAllowsChoosingCoverAndOrder() {
        LibraryStore(context).use { store ->
            val first = createPhoto("first")
            val second = createPhoto("second")
            try {
                val assets = readSharedAttachments(context, store, listOf(first, second).map(android.net.Uri::fromFile), "image/png")
                val original = store.saveSharedContent("Наблюдения", assets)
                var selection = emptyList<CarouselPhotoSelection>()
                var organization = CarouselImportOrganization()
                compose.setContent {
                    RecoveryTheme {
                        PhotoCarouselSheet(store.entries.value, store, null, null, false, null, emptyList(),
                            listOf("Наука"), TagAliases(), onClose = {},
                            onSave = { photos, _, _, _, extras -> selection = photos; organization = extras })
                    }
                }
                val tile = hasContentDescription("Фото из «Наблюдения»")
                compose.waitUntil(12_000) { compose.onAllNodes(tile).fetchSemanticsNodes().size >= 2 }
                compose.onNodeWithText("Далее").assertIsNotEnabled()
                compose.onNodeWithText("Карусели").performClick()
                compose.onNodeWithContentDescription("Найти фотографии").performTextInput("Наблюдения")
                compose.onAllNodes(tile)[0].performClick()
                compose.onNodeWithText("Далее").assertIsNotEnabled()
                compose.onAllNodes(tile)[1].performClick()
                compose.onNodeWithText("Выбрано 2 из 50").assertExists()
                if (System.getProperty("kh.import.captureDir") != null) {
                    compose.waitUntil(12_000) {
                        compose.onAllNodesWithContentDescription("Миниатюра", useUnmergedTree = true)
                            .fetchSemanticsNodes().size >= 2
                    }
                    capture("ADD-07-carousel-selection")
                }
                compose.onNodeWithText("Далее").performClick()
                compose.onNodeWithTag("carousel-preview").assertIsDisplayed()
                compose.onNodeWithTag("carousel-preview").performTouchInput { swipeLeft() }
                compose.onNodeWithText("2 / 2").assertIsDisplayed()
                compose.onNodeWithContentDescription("К выбору фотографий").performClick()
                compose.onNodeWithText("Выбрано 2 из 50").assertExists()
                compose.onNode(hasContentDescription("Найти фотографии") and hasText("Наблюдения")).assertExists()
                compose.onNodeWithText("Карусели").assertIsSelected()
                compose.onNodeWithText("Далее").performClick()
                compose.onNodeWithTag("carousel-photo-order")
                    .performScrollToNode(hasContentDescription("Переместить слайд 2 выше"))
                compose.onNodeWithContentDescription("Переместить слайд 2 выше").performScrollTo().performClick()
                compose.onNodeWithContentDescription("Сделать обложкой слайд 2").performScrollTo().performClick()
                compose.onNodeWithContentDescription("Обложка слайда 2").assertExists()
                if (System.getProperty("kh.import.captureDir") != null) {
                    compose.onNodeWithTag("carousel-photo-order").performScrollToIndex(0)
                    compose.waitUntil(12_000) {
                        compose.onAllNodesWithContentDescription("Предпросмотр слайда", substring = true, useUnmergedTree = true)
                            .fetchSemanticsNodes().isNotEmpty()
                    }
                    capture("ADD-07-carousel")
                }
                compose.onNodeWithText("Создать карусель").performClick()
                compose.runOnIdle {
                    val id = store.savePhotoCarousel(selection, "Полевые фото", "Наука", organization = organization)
                    assertEquals(hash(first), store.find(id)?.cover?.text("sha256"))
                    assertEquals(hash(second), store.find(id)?.attachments?.first()?.text("sha256"))
                    assertEquals("Наблюдения", store.find(original)?.readerTitle)
                }
            } finally { first.delete(); second.delete() }
        }
    }

    @Test fun duplicateRemainsDistinctFromMetadataAndAi() {
        LibraryStore(context).use { store ->
            store.saveLinks(listOf(sample), importEdits = ImportEdits(title = "Ранее сохранённый материал"))
            val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, sample)
            open(store, share)
            compose.waitUntil(12_000) { compose.onAllNodesWithText("Материал уже в библиотеке").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Открыть материал").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Сохранить").assertDoesNotExist()
            capture("ADD-03-duplicate")
        }
    }

    @Test fun statusesDistinguishPreviewLoadingAndModelSetup() {
        LibraryStore(context).use { store ->
            val preview = java.util.concurrent.CountDownLatch(1)
            var settings = false
            val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, sample)
            try {
                open(store, share, onOpenAiSettings = { settings = true },
                    previewWait = { preview.await(10, java.util.concurrent.TimeUnit.SECONDS) })
                compose.onNodeWithText("Получаем сведения о публикации").assertExists()
                capture("ADD-02-loading")
                compose.onNodeWithText("Настроить").performScrollTo().performClick()
                compose.runOnIdle { org.junit.Assert.assertTrue(settings) }
            } finally { preview.countDown() }
            compose.waitUntil(12_000) { compose.onAllNodesWithText("Наблюдения в полевых условиях").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Предпросмотр получен").assertDoesNotExist()
            compose.onNodeWithText("AI недоступен").assertExists()
            compose.onNodeWithText("#наблюдения", substring = true).assertExists()
            capture("ADD-03-no-ai")
        }
    }

    @Test fun confirmedTestProviderShowsResultAndManualTopicWins() {
        val settings = RecoveryAiSettings(context)
        val old = settings.config()
        settings.save(RecoveryAiConfig(RecoveryAiProvider.Custom, "classifier", "https://example.com/v1/chat/completions"), "", false)
        val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, sample)
        try {
            LibraryStore(context).use { store ->
                var sends = 0
                open(store, share, aiSender = { _, _, _ ->
                    sends++
                    """{"title":"Оптический эксперимент","topic":0,"collections":[],"tags":["оптика"]}"""
                })
                compose.waitUntil(12_000) { compose.onAllNodesWithText("Предложить с AI").fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithText("Предложить с AI").performScrollTo().performClick()
                compose.onNodeWithText("Разрешить запрос").performClick()
                compose.waitUntil(12_000) { compose.onAllNodesWithText("Теги: 1", substring = true).fetchSemanticsNodes().isNotEmpty() }
                capture("ADD-03-ai-fixture")
                compose.onNodeWithText("Основная тема").performScrollTo().performClick()
                compose.onNodeWithText("Путешествия").performScrollTo().performClick()
                compose.onNodeWithText("Готово").assertIsDisplayed().performClick()
                compose.onNodeWithText("Сохранить").performClick()
                compose.waitUntil(12_000) { saved.isNotEmpty() }
                assertEquals(1, sends)
                assertEquals("Путешествия", store.find(saved.single())?.topic)
                assertEquals(emptyList<String>(), store.find(saved.single())?.tags)
            }
        } finally { settings.save(old, "", false) }
    }

    private fun createPhoto(name: String): File {
        val file = File.createTempFile(name, ".png", context.cacheDir)
        val bitmap = android.graphics.Bitmap.createBitmap(60, 80, android.graphics.Bitmap.Config.ARGB_8888)
        try {
            val color = 0xFF000000.toInt() or ((0x112233 xor name.hashCode()) and 0x00FFFFFF)
            bitmap.eraseColor(color)
            file.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            return file
        } finally { bitmap.recycle() }
    }

}
