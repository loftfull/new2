package com.inspira.app.recovery

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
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
        aiSender: (suspend (RecoveryAiConfig, String, org.json.JSONObject) -> String)? = null) {
        compose.setContent {
            RecoveryTheme {
                AddMaterialSheet(share, null, store, listOf("Наука", "Путешествия"),
                    listOf("наблюдения", "полевые исследования"), TagAliases(), store.collections.value,
                    null, null, null, files, {}, {}, {}, {}, {},
                    { ids, _, _, _ -> saved = ids },
                    previewLoader = { _, _ ->
                        previewWait?.invoke()
                        ImportPreview("example.invalid", "Статья", "Наблюдения в полевых условиях",
                            "Лаборатория", "Как вести журнал наблюдений и организовать результаты исследования. #наблюдения")
                    }, onOpenAiSettings = onOpenAiSettings, aiSender = aiSender)
            }
        }
    }

    private fun capture(name: String) {
        val directory = System.getProperty("kh.import.captureDir") ?: return
        File(directory).mkdirs()
        compose.onRoot().captureRoboImage(File(directory, "$name.png").absolutePath)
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
            compose.onNodeWithText("Не выбраны", substring = true).assertExists()
            compose.onNodeWithText("AI недоступен", substring = true).assertExists()
            compose.onNodeWithText("Сохранить материал").assertIsDisplayed()
            capture("ADD-03-quick")
            compose.onNodeWithText("Сохранить материал").performClick()
            compose.waitUntil(12_000) { saved.isNotEmpty() }
            val entry = requireNotNull(store.find(saved.single()))
            assertEquals(sample, entry.url)
            assertEquals("Наблюдения в полевых условиях", entry.title)
            assertEquals("fallback", entry.json.text("recoveryTitleOrigin"))
        }
    }

    @Test
    @Config(qualifiers = "ru-rRU-w320dp-h620dp-xhdpi")
    fun reviewAddsTopicCollectionsAndTagWithReachableActions() {
        LibraryStore(context).use { store ->
            val a = store.createCollection("Работа")
            val b = store.createCollection("Архив")
            val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, sample)
            open(store, share)
            compose.waitUntil(12_000) { compose.onAllNodesWithText("Наблюдения в полевых условиях").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Дополнительные параметры").performClick()
            compose.onNodeWithText("Сохранить материал").assertIsDisplayed()
            compose.onNodeWithText("Название материала").performScrollTo().assertTextContains("Наблюдения в полевых условиях")
            capture("ADD-04-review-320dp")
            compose.onNodeWithText("Название материала").performTextReplacement("Мой полевой дневник")
            compose.onNodeWithText("К быстрому сохранению").performClick()
            compose.onNodeWithText("Тема").performScrollTo().performClick()
            compose.onNodeWithText("Создать тему").assertIsDisplayed()
            capture("ADD-04-topic-picker")
            compose.onNodeWithText("Наука").performScrollTo().performClick()
            compose.onNodeWithText("Готово").assertIsDisplayed().performClick()
            compose.onNodeWithText("Коллекции").performScrollTo().performClick()
            compose.onNodeWithText("Создать коллекцию").assertIsDisplayed()
            capture("ADD-04-collection-picker")
            compose.onNodeWithText("Работа").performScrollTo().performClick()
            compose.onNodeWithText("Архив").performScrollTo().performClick()
            compose.onNodeWithText("Готово").assertIsDisplayed().performClick()
            compose.onNodeWithText("Теги").performScrollTo().performClick()
            compose.onNodeWithTag("tag-picker-input").performScrollTo().performTextInput("Полевой дневник наблюдений")
            compose.onNodeWithTag("tag-picker-input").assertTextContains("Полевой дневник наблюдений")
            capture("ADD-05-tags-320dp")
            compose.onNodeWithText("Готово").assertIsDisplayed().performClick()
            compose.onNodeWithText("Сохранить материал").assertIsDisplayed().performClick()
            compose.waitUntil(12_000) { saved.isNotEmpty() }
            val id = saved.single()
            assertEquals("Наука", store.find(id)?.topic)
            assertEquals("Мой полевой дневник", store.find(id)?.title)
            assertEquals(setOf(a, b), store.collectionsFor(id))
            assertEquals(listOf("Полевой дневник наблюдений"), store.find(id)?.tags)
        }
    }

    @Test fun systemBackFromTagPickerReturnsToTheSameImport() {
        LibraryStore(context).use { store ->
            val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, sample)
            open(store, share)
            compose.onNodeWithText("Теги").performScrollTo().performClick()
            compose.onNodeWithText("Выбор тегов").assertIsDisplayed()
            androidx.test.espresso.Espresso.pressBack()
            compose.onNodeWithText("Сохранить материал").assertIsDisplayed()
            compose.onNodeWithText("Ссылка").assertTextContains(sample)
        }
    }

    @Test fun emptyAndInvalidLinkDoNotEnableSave() {
        LibraryStore(context).use { store ->
            context.getSystemService(ClipboardManager::class.java).clearPrimaryClip()
            open(store)
            compose.onNodeWithTag("paste-link").performClick()
            compose.onNodeWithText("Сохранить материал").assertIsNotEnabled()
            capture("ADD-02-link")
            compose.onNodeWithText("Вставить").performClick()
            compose.onNodeWithText("В буфере обмена нет ссылки").assertExists()
            compose.onNodeWithText("Ссылка").performTextInput("сырой текст")
            compose.onNodeWithText("Введите полную ссылку", substring = true).assertExists()
            compose.onNodeWithText("Сохранить материал").assertIsNotEnabled()
        }
    }
    @Test fun localFilePreviewRetainsOriginalBytes() {
        LibraryStore(context).use { store ->
            val photo = createPhoto("preview")
            try {
                open(store, files = listOf(android.net.Uri.fromFile(photo).toString()))
                compose.waitUntil(12_000) { compose.onAllNodesWithText("Сохранить материал").fetchSemanticsNodes().any {
                    !it.config.contains(androidx.compose.ui.semantics.SemanticsProperties.Disabled)
                } }
                compose.waitUntil(12_000) {
                    compose.onAllNodesWithContentDescription("Предпросмотр ${photo.name}").fetchSemanticsNodes().isNotEmpty() ||
                        compose.onAllNodesWithText("Предпросмотр недоступен").fetchSemanticsNodes().isNotEmpty()
                }
                capture("ADD-06-files")
                compose.onNodeWithText("Сохранить материал").performClick()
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
            compose.onNodeWithText("Сохранить материал").assertDoesNotExist()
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
                compose.onNodeWithText("Получаем предпросмотр").assertExists()
                capture("ADD-02-loading")
                compose.onNodeWithText("Настроить").performScrollTo().performClick()
                compose.runOnIdle { org.junit.Assert.assertTrue(settings) }
            } finally { preview.countDown() }
            compose.waitUntil(12_000) { compose.onAllNodesWithText("Предпросмотр получен").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("AI недоступен").assertExists()
            compose.onNodeWithText("#наблюдения", substring = true).assertDoesNotExist()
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
                compose.waitUntil(12_000) { compose.onAllNodesWithText("AI предложил тему и теги").fetchSemanticsNodes().isNotEmpty() }
                capture("ADD-03-ai-fixture")
                compose.onNodeWithText("Тема").performScrollTo().performClick()
                compose.onNodeWithText("Путешествия").performScrollTo().performClick()
                compose.onNodeWithText("Готово").assertIsDisplayed().performClick()
                compose.onNodeWithText("Сохранить материал").performClick()
                compose.waitUntil(12_000) { saved.isNotEmpty() }
                assertEquals(1, sends)
                assertEquals("Путешествия", store.find(saved.single())?.topic)
            }
        } finally { settings.save(old, "", false) }
    }

    private fun createPhoto(name: String): File {
        val file = File.createTempFile(name, ".png", context.cacheDir)
        val bitmap = android.graphics.Bitmap.createBitmap(60, 80, android.graphics.Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(0xFF112233.toInt() xor name.hashCode() and 0x00FFFFFF)
            file.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            return file
        } finally { bitmap.recycle() }
    }

}
