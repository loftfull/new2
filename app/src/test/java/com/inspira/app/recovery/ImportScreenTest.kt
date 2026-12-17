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

    private fun open(store: LibraryStore, share: Intent? = null, files: List<String> = emptyList()) {
        compose.setContent {
            RecoveryTheme {
                AddMaterialSheet(share, null, store, listOf("Наука", "Путешествия"),
                    listOf("наблюдения", "полевые исследования"), TagAliases(), store.collections.value,
                    null, null, null, files, {}, {}, {}, {}, {},
                    { ids, _, _, _ -> saved = ids },
                    previewLoader = { _, _ -> ImportPreview("example.invalid", "Статья", "Наблюдения в полевых условиях",
                        "Лаборатория", "Как вести журнал наблюдений и организовать результаты исследования.") })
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
            compose.onNodeWithText("Выбрать файлы на устройстве").assertIsDisplayed()
            compose.onNodeWithText("Собрать карусель из библиотеки").assertIsDisplayed()
            capture("ADD-01-entry")
            compose.onNodeWithTag("paste-link").performClick()
            compose.onNodeWithText("Выбрать файлы на устройстве").assertDoesNotExist()
            compose.waitUntil(12_000) { compose.onAllNodesWithText("Наблюдения в полевых условиях").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Не выбраны", substring = true).assertExists()
            compose.onNodeWithText("AI недоступен", substring = true).assertExists()
            compose.onNodeWithText("Сохранить").assertIsDisplayed()
            capture("ADD-03-quick")
            compose.onNodeWithText("Сохранить").performClick()
            compose.waitUntil(12_000) { saved.isNotEmpty() }
            assertEquals(sample, store.find(saved.single())?.url)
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
            compose.onNodeWithText("Скорректировать").performClick()
            compose.onNodeWithText("Сохранить").assertIsDisplayed()
            capture("ADD-04-review-320dp")
            compose.onNodeWithText("Тема").performScrollTo().performClick()
            compose.onNodeWithText("Наука").performScrollTo().performClick()
            compose.onNodeWithText("Коллекции").performScrollTo().performClick()
            compose.onNodeWithText("Работа").performScrollTo().performClick()
            compose.onNodeWithText("Архив").performScrollTo().performClick()
            compose.onNodeWithText("Готово").assertIsDisplayed().performClick()
            compose.onNodeWithText("Теги").performScrollTo().performClick()
            compose.onNodeWithTag("tag-picker-input").performScrollTo().performTextInput("Полевой дневник наблюдений")
            compose.onNodeWithTag("tag-picker-input").assertTextContains("Полевой дневник наблюдений")
            capture("ADD-05-tags-320dp")
            compose.onNodeWithText("Готово").assertIsDisplayed().performClick()
            compose.onNodeWithText("Сохранить").assertIsDisplayed().performClick()
            compose.waitUntil(12_000) { saved.isNotEmpty() }
            val id = saved.single()
            assertEquals("Наука", store.find(id)?.topic)
            assertEquals(setOf(a, b), store.collectionsFor(id))
            assertEquals(listOf("Полевой дневник наблюдений"), store.find(id)?.tags)
        }
    }

    @Test fun emptyAndInvalidLinkDoNotEnableSave() {
        LibraryStore(context).use { store ->
            context.getSystemService(ClipboardManager::class.java).clearPrimaryClip()
            open(store)
            compose.onNodeWithTag("paste-link").performClick()
            compose.onNodeWithText("Сохранить").assertIsNotEnabled()
            capture("ADD-02-link")
            compose.onNodeWithText("Вставить ссылку").performClick()
            compose.onNodeWithText("В буфере обмена нет ссылки").assertExists()
            compose.onNodeWithText("Ссылка").performTextInput("сырой текст")
            compose.onNodeWithText("Введите полную ссылку", substring = true).assertExists()
            compose.onNodeWithText("Сохранить").assertIsNotEnabled()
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
                compose.onAllNodes(tile)[0].performClick()
                compose.onAllNodes(tile)[1].performClick()
                compose.onNodeWithText("Порядок слайдов").performClick()
                compose.onNodeWithContentDescription("Переместить слайд 2 выше").performClick()
                compose.onAllNodesWithText("На обложку")[1].performClick()
                compose.onNodeWithText("Обложка").assertExists()
                compose.waitForIdle()
                capture("ADD-07-carousel")
                compose.onNodeWithText("Создать пост").performClick()
                compose.runOnIdle {
                    val id = store.savePhotoCarousel(selection, "Полевые фото", "Наука", organization = organization)
                    assertEquals(hash(first), store.find(id)?.cover?.text("sha256"))
                    assertEquals(hash(second), store.find(id)?.attachments?.first()?.text("sha256"))
                    assertEquals("Наблюдения", store.find(original)?.readerTitle)
                }
            } finally { first.delete(); second.delete() }
        }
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
