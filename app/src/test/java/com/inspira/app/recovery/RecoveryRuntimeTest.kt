package com.inspira.app.recovery

import android.content.Intent

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.*
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.Assert.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.TextLayoutResult
import org.json.JSONArray
import org.json.JSONObject
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk=[35],qualifiers="w384dp-h740dp-xhdpi")
class RecoveryRuntimeTest {
    @get:Rule val compose=createComposeRule()
    private fun start() {
        val store=LibraryStore.get(ApplicationProvider.getApplicationContext())
        SyntheticRecoveryLibrary.seed(store)
        compose.setContent { RecoveryApp() }
        compose.waitUntil(15000){compose.onAllNodesWithTag("unified-catalog").fetchSemanticsNodes().isNotEmpty()}
        compose.waitForIdle()
    }
    private fun selectAdditionalSource(key: String) {
        compose.onNodeWithTag("catalog-source-more").performClick()
        val source = "source-expansion-$key"
        compose.onNodeWithTag("source-expansion-grid").performScrollToNode(hasTestTag(source))
        compose.onNodeWithTag(source).assertIsDisplayed().performClick()
        compose.onNodeWithTag("catalog-source-$key").assertIsDisplayed().assertIsSelected()
    }

    private fun settledImages() {
        compose.waitForIdle()
        val entries=LibraryStore.get(ApplicationProvider.getApplicationContext()).entries.value
        for(e in entries.filterNot { it.collectionOnly }.take(2).filter{it.cover!=null})compose.waitUntil(10000){compose.onAllNodesWithContentDescription(e.title).fetchSemanticsNodes().isNotEmpty()}
    }
    private fun openSettings() {
        val header = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions) and
            hasAnyAncestor(hasTestTag("library-brand")), useUnmergedTree = true).fetchSemanticsNode()
        val open = header.config[SemanticsActions.CustomActions].single { it.label == "Настройки приложения" }
        compose.runOnIdle { check(open.action()) }
    }

    private fun openLayoutOptions() {
        openSettings()
        compose.onNodeWithText("Вид каталога").performScrollTo().performClick()
    }

    private fun chooseLayout(label: String) {
        openLayoutOptions()
        compose.onNode(hasText(label) and hasAnyAncestor(hasTestTag("catalog-layout-choices"))).performClick()
        compose.waitForIdle()
    }

    @Test fun edgeOpensSettingsAndRenamingKeepsTheActiveProfile() {
        start()
        compose.onRoot().performTouchInput {
            val y = 22.dp.toPx()
            swipe(Offset(width * .35f, y), Offset(width * .85f, y), 240)
        }
        compose.onRoot().performTouchInput {
            val x = 6.dp.toPx()
            swipe(Offset(x, height * .45f), Offset(x, height * .70f), 240)
        }
        compose.onNodeWithText("Профили").assertDoesNotExist()
        compose.onNodeWithTag("unified-catalog").assertIsDisplayed()
        compose.onRoot().performTouchInput {
            val y = 22.dp.toPx()
            swipe(Offset(6.dp.toPx(), y), Offset(width * .64f, y), 240)
        }
        compose.onNodeWithText("Профили").assertIsDisplayed()
        compose.onNodeWithText("Knowledge Hub · ${com.inspira.app.BuildConfig.VERSION_NAME}").assertExists()
        compose.onNodeWithContentDescription("Изменить профиль Дом").performClick()
        compose.onNode(hasSetTextAction()).performSemanticsAction(SemanticsActions.SetText) {
            it(androidx.compose.ui.text.AnnotatedString("Домашняя библиотека"))
        }
        compose.onNodeWithText("Сохранить").performClick()
        compose.onNodeWithText("Домашняя библиотека").assertIsDisplayed()
        assertEquals(LibraryProject("", "Домашняя библиотека"), LibraryProjectSettings(
            ApplicationProvider.getApplicationContext(),
        ).active())
        compose.onNodeWithContentDescription("Закрыть настройки").performClick()
        compose.onNodeWithTag("unified-catalog").assertIsDisplayed()
        openSettings()
        compose.onRoot().captureRoboImage("recovery-settings-drawer.png")
        compose.onRoot().performTouchInput { click(Offset(width * .98f, height * .48f)) }
        compose.onNodeWithText("Профили").assertDoesNotExist()
    }

    @Test fun backupOpensAsAScreenAndBackReturnsToTheLibrary() {
        start()
        openSettings()
        compose.onNodeWithText("Резервная копия и перенос").performScrollTo().performClick()
        compose.onNodeWithTag("library-backup").assertIsDisplayed()
        compose.onNodeWithText("Сохранить копию проекта").assertIsDisplayed()
        compose.onNodeWithText("Восстановить или объединить из ZIP").assertIsDisplayed()
        compose.onNode(isDialog()).assertDoesNotExist()
        androidx.test.espresso.Espresso.pressBack()
        compose.onNodeWithTag("unified-catalog").assertIsDisplayed()
    }

    @Test fun drawerSourceModeUpdatesMountedCatalogAndProfileSwitchOpensSeparateLibrary() {
        start()
        selectAdditionalSource("Telegram")
        compose.onNodeWithTag("catalog-count", useUnmergedTree = true).assertTextEquals("2 материала")
        openSettings()
        compose.onNodeWithText("Настройки источников").performClick()
        compose.onNodeWithTag("source-mode-ICONS_AND_NAMES").performClick()
        compose.onNodeWithTag("source-shape-ROUNDED_SQUARE").performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithContentDescription("Закрыть настройки источников").performClick()
        compose.onNodeWithTag("source-round-Telegram", useUnmergedTree = true).assertDoesNotExist()
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        assertEquals(SourceIconShape.ROUNDED_SQUARE, CatalogSourcePreferences(context).shape)
        compose.onNode(hasText("Telegram") and hasAnyAncestor(hasTestTag("catalog-source-rail"))).assertIsDisplayed()

        openSettings()
        compose.onNodeWithText("Новый профиль").performClick()
        compose.onNodeWithText("Работа").performClick()
        compose.onNodeWithText("Создать").performClick()
        compose.onNodeWithText("Работа").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Библиотека пока пуста").fetchSemanticsNodes().isNotEmpty() }
        assertEquals("Работа", LibraryProjectSettings(ApplicationProvider.getApplicationContext()).active().name)
        openSettings()
        compose.onNodeWithText("Дом").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("catalog-source-rail").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("catalog-source-more").performClick()
        compose.onNodeWithTag("source-expansion-Telegram").assertIsDisplayed()
        compose.onNodeWithTag("catalog-source-more").performClick()
    }

    @Test fun addSheetHasVisibleCloseAction() {
        start()
        compose.onNodeWithContentDescription("Добавить").performClick()
        compose.onNodeWithContentDescription("Закрыть добавление").assertIsDisplayed()
        compose.onRoot().captureRoboImage("recovery-add-close.png")
        compose.onNodeWithContentDescription("Закрыть добавление").performClick()
        compose.onNodeWithContentDescription("Закрыть добавление").assertDoesNotExist()
    }

    @Test fun libraryMenuOpensDownloadHistoryWithASeparateQueueAndRestoresFromTrash() {
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        val previouslyDeleted = store.deletedEntries().mapTo(hashSetOf()) { it.entry.id }
        val deleted = store.saveSharedContent("Материал для восстановления", org.json.JSONArray())
        store.setDeleted(deleted, true)
        start()
        openSettings()
        compose.onNodeWithText("История загрузок").performClick()
        compose.onNodeWithTag("import-history").assertIsDisplayed()
        compose.onNodeWithTag("open-import-queue").performClick()
        compose.onNodeWithTag("import-queue").assertIsDisplayed()
        compose.onRoot().captureRoboImage("recovery-import-queue.png")
        compose.onNodeWithContentDescription("Назад").performClick()
        compose.onNodeWithTag("import-history").assertIsDisplayed()
        compose.onNodeWithContentDescription("Назад").performClick()
        openSettings()
        compose.onNodeWithText("Корзина").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Материал для восстановления").fetchSemanticsNodes().isNotEmpty() }
        compose.onRoot().captureRoboImage("recovery-trash.png")
        compose.onNodeWithTag("restore-$deleted").performClick()
        compose.waitUntil(10_000) { store.find(deleted) != null }
        assertEquals(previouslyDeleted, store.deletedEntries().mapTo(hashSetOf()) { it.entry.id })
        compose.onNodeWithContentDescription("Назад").performClick()
        compose.onNodeWithTag("unified-catalog").assertIsDisplayed()
    }

    @Test fun bulkTrashRestoreConfirmsTheSnapshotAndShowsTheRestoredCount() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        LibraryStore(context, projectId = "930ec351-87ce-4a56-92c7-ea08aec1c70a").use { store ->
            val a = store.saveSharedContent("Первый удалённый", JSONArray())
            val b = store.saveSharedContent("Второй удалённый", JSONArray())
            store.setDeleted(a, true)
            store.setDeleted(b, true)
            var shown by mutableStateOf(Result.success(store.deletedEntries()))
            compose.setContent { RecoveryTheme {
                LibraryTrashScreen(shown, {}, { shown = Result.success(store.deletedEntries()) }, store::restoreDeleted)
            } }
            compose.onNodeWithText("Восстановить все").performClick()
            compose.onNodeWithText("Восстановить все материалы?").assertIsDisplayed()
            compose.onNodeWithText("Отмена").performClick()
            assertEquals(2, store.deletedEntries().size)
            compose.onNodeWithText("Восстановить все").performClick()
            compose.onNodeWithText("Восстановить все материалы?").assertIsDisplayed()
            compose.onNode(hasText("Восстановить") and hasAnyAncestor(isDialog())).performClick()
            compose.waitUntil(10_000) { store.deletedEntries().isEmpty() }
            compose.onNodeWithText("Восстановлено: 2 материала").assertIsDisplayed()
            compose.onNodeWithText("Корзина пуста").assertIsDisplayed()
            compose.onRoot().captureRoboImage("recovery-trash-restored.png")
        }
    }

    @Test fun downloadHistoryOpensSavedPhotoDirectlyAndReturnsToHistory() {
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        val id = store.saveUrl("https://example.org/history-photo")
        val png = store.mediaRoot.resolve("9".repeat(64))
        val bitmap = android.graphics.Bitmap.createBitmap(72, 96, android.graphics.Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(android.graphics.Color.BLUE)
            png.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        } finally {
            bitmap.recycle()
        }
        val asset = JSONObject().put("id", "history-photo").put("sha256", png.name)
            .put("mimeType", "image/png").put("role", "CONTENT").put("width", 72).put("height", 96)
        store.edit(id) { it.put("state", "READY").put("title", "Фото в истории").put("attachments", JSONArray().put(asset)) }
        start()
        openSettings()
        compose.onNodeWithText("История загрузок").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Фото в истории").fetchSemanticsNodes().isNotEmpty() }
        compose.onRoot().captureRoboImage("recovery-download-history.png")
        compose.onNodeWithText("Фото в истории").performClick()
        compose.onNodeWithTag("fullscreen-media").assertIsDisplayed()
        compose.onNodeWithTag("top-gap").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithContentDescription("Закрыть", useUnmergedTree = true).performClick()
        compose.onNodeWithTag("import-history").assertIsDisplayed()
    }

    @Test fun addSheetPastesOnlyTheCopiedArticleAndShowsItsSource() {
        start()
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val url = "https://practicum.yandex.ru/blog/prompty-dlya-deepseek/"
        context.getSystemService(android.content.ClipboardManager::class.java)
            .setPrimaryClip(android.content.ClipData.newPlainText("Article", "Заголовок\n$url"))
        compose.onNodeWithContentDescription("Добавить").performClick()
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
        compose.onNodeWithTag("paste-link").assertIsDisplayed().performClick()
        compose.onNodeWithTag("paste-link").assertDoesNotExist()
        compose.onNodeWithText("Теги через запятую").assertDoesNotExist()
        compose.onNode(hasSetTextAction() and hasText(url)).assertExists()
        compose.onNode(hasText("practicum.yandex.ru") and !hasSetTextAction()).assertExists()
        compose.onNodeWithText("Основная тема").assertExists()
    }

    @Test fun xLinkFromAndroidShareIsSavedUnderItsSource() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val store = LibraryStore.get(context)
        val url = "https://x.com/user/status/123456/photo/1?s=46&t=tracking"
        val share = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
            .putExtra(android.content.Intent.EXTRA_TEXT, "Посмотрите публикацию\n$url")
        compose.setContent { RecoveryApp(share) }
        compose.onNode(hasSetTextAction() and hasText(url)).assertExists()
        compose.onNodeWithText("Сохранить").performClick()
        compose.waitUntil(10_000) { store.entries.value.any { it.url == url } }
        val saved = store.entries.value.single { it.url == url }
        assertEquals("X", saved.catalogSourceKey())
        assertEquals(saved.id, store.saveUrl("https://twitter.com/user/status/123456"))
    }

    @Test fun textSharedWithoutALinkCanBeSavedWithAnAutomaticTopic() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val store = LibraryStore.get(context)
        val body = "Нейросети и ChatGPT\n\nПодборка примеров для резюме. #Промпты"
        val share = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
            .putExtra(android.content.Intent.EXTRA_TEXT, body)
        compose.setContent { RecoveryApp(share) }
        compose.onNodeWithText("Основная тема").assertExists()
        compose.onNodeWithText("Сохранить").performClick()
        compose.waitUntil(10000) { store.entries.value.any { it.readerBody == body && it.format == "Текст" } }
        val material = store.entries.value.single { it.readerBody == body }
        assertEquals(TopicCoverPreset.Prompts.label, material.topic)
        assertTrue(store.collectionsFor(material.id).isEmpty())
    }

    @Test fun savesToTopicsAndChangesTheTopicFromTheMaterialFooter() {
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        val body = "Материал для проверки маршрута в темы"
        val share = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
            .putExtra(android.content.Intent.EXTRA_TEXT, body)
        var pendingShare by mutableStateOf<Intent?>(share)
        compose.setContent { RecoveryApp(pendingShare) { pendingShare = null } }
        compose.onNodeWithText(GENERAL_COLLECTION_NAME).assertDoesNotExist()
        compose.onNodeWithText("Основная тема").performScrollTo().performClick()
        compose.onNodeWithText("Создать тему").performScrollTo().performClick()
        compose.onNodeWithText("Название").performTextInput("Импорт из буфера")
        compose.onNodeWithText("Создать").performClick()
        compose.onNodeWithText("Готово").performClick()
        compose.onNodeWithText("Сохранить").performClick()
        compose.waitUntil(10_000) { store.entries.value.any { it.readerBody == body && it.topic == "Импорт из буфера" } }
        val saved = store.entries.value.single { it.readerBody == body }
        assertTrue(store.collectionsFor(saved.id).isEmpty())
        System.getProperty("kh.import.captureDir")?.let { dir ->
            compose.onRoot().captureRoboImage(java.io.File(dir, "ADD-saved.png").absolutePath)
        }
        compose.onNodeWithText("Открыть").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("import-form").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("Тема", substring = false).performClick()
        compose.onAllNodesWithText("Новая тема").onLast().performClick()
        compose.onNodeWithText("Название темы").performTextInput("Личная библиотека")
        compose.onNodeWithText("Добавить тему").performClick()
        compose.onNodeWithTag("material-topic-save").performClick()
        compose.waitUntil(10_000) { store.find(saved.id)?.topic == "Личная библиотека" }
    }

    @Test fun newTopicIsASelectableEmptyCategory() {
        start()
        compose.onNodeWithContentDescription("Прочее · темы").performClick()
        compose.onNodeWithText("Новая тема").performClick()
        compose.onNodeWithText("Название темы").performTextInput("Архитектура интерфейсов")
        compose.onNodeWithText("Создать тему").performClick()
        compose.onNodeWithTag("topic-tile-Архитектура интерфейсов").assertIsSelected()
        compose.onNodeWithTag("catalog-count", useUnmergedTree = true).assertTextEquals("0 материалов")
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        assertTrue("Архитектура интерфейсов" in context.getSharedPreferences("catalog", 0)
            .getStringSet("named-topics", emptySet()).orEmpty())
    }

    @Test fun topicPresetAndCompactAppearanceWorkThroughLibrarySettings() {
        start()
        compose.onNodeWithContentDescription("Прочее · темы").performClick()
        compose.onNodeWithText("Новая тема").performClick()
        compose.onNodeWithTag("topic-preset-AI").performClick()
        compose.onNodeWithText("Создать тему").performClick()
        compose.onNodeWithTag("topic-tile-AI и разработка").assertIsSelected()
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        assertEquals(TopicCoverPreset.AI, context.getSharedPreferences("catalog", 0).readTopicCovers()["AI и разработка"])
        compose.onNodeWithContentDescription("Прочее · темы").performClick()
        compose.onNodeWithText("Оформление тем").performClick()
        compose.onNodeWithText("Компактные плитки с пиктограммами").performClick()
        compose.onNodeWithTag("topic-icon-AI-AI и разработка", useUnmergedTree = true).assertExists()
    }

    @Test fun libraryExposesSearchAndRecognizableTopicAndSourceIndexes() {
        start()
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        val first = store.entries.value.first { !it.collectionOnly }
        val catalog = compose.onNodeWithTag("unified-catalog").getUnclippedBoundsInRoot()
        val post = compose.onNodeWithTag("material-${first.id}").getUnclippedBoundsInRoot()
        val firstMaterialFraction = (post.top - catalog.top) / (catalog.bottom - catalog.top)
        println("First material starts at ${firstMaterialFraction * 100}% of the catalog")
        assertTrue("First material starts at ${firstMaterialFraction * 100}% of the catalog",
            post.top <= catalog.top + (catalog.bottom - catalog.top) * .40f + 1.dp)
        compose.onNodeWithContentDescription("Поиск в библиотеке").assertIsDisplayed().performClick()
        compose.onNodeWithTag("library-search").assertIsDisplayed()
        compose.onNodeWithContentDescription("Закрыть поиск").performClick()
        compose.onNodeWithContentDescription("Прочее · темы").performClick()
        compose.onNode(hasText("Все темы") and hasAnyAncestor(isPopup())).performClick()
        compose.onNodeWithTag("topic-index-cover-Design", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Закрыть Темы").performClick()
        compose.onNodeWithTag("catalog-source-more").performClick()
        compose.onNodeWithTag("source-expansion-Telegram").assertIsDisplayed()
        compose.onNodeWithTag("catalog-source-more").performClick()
        val layouts = compose.onNodeWithTag("catalog-layout-trigger")
        val filter = compose.onNodeWithContentDescription("Фильтры")
        layouts.assertHeightIsEqualTo(48.dp)
        filter.assertWidthIsEqualTo(48.dp).assertHeightIsEqualTo(48.dp)
        val layoutBounds = layouts.getUnclippedBoundsInRoot()
        val filterBounds = filter.getUnclippedBoundsInRoot()
        assertEquals(filterBounds.top, layoutBounds.top)
        assertTrue(layoutBounds.right <= filterBounds.left)
        layouts.performClick()
        compose.onNode(hasText("3 в ряд") and hasAnyAncestor(hasTestTag("catalog-layout-choices"))).performClick()
        compose.onNodeWithContentDescription("Вид каталога: 3 в ряд").assertIsDisplayed()
        openLayoutOptions()
        compose.onNodeWithText("3 в ряд").assertIsDisplayed()
        compose.onNodeWithTag("catalog-layout-reels").assertIsDisplayed()
    }

    private fun filterBodyItem(tag: String): SemanticsNodeInteraction {
        compose.onNodeWithTag("filter-panel-body").performScrollToNode(hasTestTag(tag))
        return compose.onNodeWithTag(tag)
    }

    private fun awaitFilterPreview(count: Int) {
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Показать $count").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("apply-material-filters").assertTextEquals("Показать $count")
    }

    @Test fun formatCountsRespectDraftNotesAndKeepReelsSeparateFromVideo() {
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        SyntheticRecoveryLibrary.seed(store)
        fun save(id: String, url: String, withNote: Boolean) {
            store.upsert(LibraryEntry(JSONObject().put("id", id).put("title", "Тест $id")
                .put("sourceUrl", url).put("state", "READY").put("savedAt", 1_800_000_000_000L)
                .put("recoveryHiddenMedia", JSONArray().put(JSONObject().put("id", "hidden-original")))
                .put("note", if (withNote) "Заметка" else "").put("topic", "Проверка форматов")))
        }
        save("audit-reel", "https://www.instagram.com/reel/CxFormat123/", true)
        save("audit-reel-no-note", "https://www.instagram.com/reel/CxFormat456/", false)
        save("audit-video", "https://www.youtube.com/watch?v=dQw4w9WgXcQ", true)
        compose.setContent { RecoveryApp() }
        compose.waitUntil(15_000) { compose.onAllNodesWithTag("topics-row-0").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("topics-row-0").performScrollToNode(hasTestTag("topic-tile-Проверка форматов"))
        compose.onNodeWithTag("topic-tile-Проверка форматов").performClick()
        compose.onNodeWithContentDescription("Фильтры").performClick()
        awaitFilterPreview(3)
        val reels = filterBodyItem("filter-format-Reels")
        val videos = filterBodyItem("filter-format-Видео")
        reels.assertContentDescriptionEquals("2 материала")
        videos.assertContentDescriptionEquals("1 материал")
        compose.onNodeWithTag("filter-tab-Notes").performClick()
        filterBodyItem("filter-note-С заметкой").performClick().assertIsSelected()
        compose.onNodeWithTag("filter-tab-Format").performClick()
        awaitFilterPreview(2)
        reels.assertContentDescriptionEquals("1 материал")
        videos.assertContentDescriptionEquals("1 материал")
        reels.performScrollTo().performClick().assertIsOn()
        awaitFilterPreview(1)
        compose.onNodeWithTag("apply-material-filters").performClick()
        compose.onNodeWithTag("material-audit-reel").assertIsDisplayed()
        compose.onNodeWithTag("material-audit-video").assertDoesNotExist()
    }

    @Test fun formatFacetsRefreshOnStoreUpdatesAndTopicSwitches() {
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        val linkTopic = "Ссылки для проверки"
        val textTopic = "Тексты для проверки"
        fun saveLink(id: String) = store.upsert(LibraryEntry(JSONObject()
            .put("id", id).put("title", id).put("sourceUrl", "https://example.org/$id")
            .put("state", "READY").put("topic", linkTopic)))
        saveLink("linked-before")
        val text = store.saveSharedContent("Запись из другой темы", JSONArray(), textTopic)
        compose.setContent { RecoveryApp() }
        fun selectTopic(topic: String) {
            compose.waitUntil(15_000) { compose.onAllNodesWithTag("topics-row-0").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("topics-row-0").performScrollToNode(hasTestTag("topic-tile-$topic"))
            compose.onNodeWithTag("topic-tile-$topic").performClick()
        }
        selectTopic(linkTopic)
        compose.onNodeWithContentDescription("Фильтры").performClick()
        awaitFilterPreview(1)
        filterBodyItem("filter-format-Ссылка").assertContentDescriptionEquals("1 материал")
        compose.runOnIdle { saveLink("linked-after") }
        awaitFilterPreview(2)
        filterBodyItem("filter-format-Ссылка").assertContentDescriptionEquals("2 материала")
        compose.runOnIdle {
            store.setDeleted("linked-before", true)
            store.setDeleted("linked-after", true)
        }
        awaitFilterPreview(0)
        compose.onNodeWithTag("filter-format-empty").assertIsDisplayed()
        compose.runOnIdle { assertEquals(1, store.restoreDeleted(setOf("linked-after"))) }
        awaitFilterPreview(1)
        filterBodyItem("filter-format-Ссылка").assertContentDescriptionEquals("1 материал")
        compose.runOnIdle {
            store.edit("linked-after") { it.put("webPublication", JSONObject().put("readableText", "Текст публикации")) }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("filter-format-Статья").fetchSemanticsNodes().isNotEmpty() }
        awaitFilterPreview(1)
        filterBodyItem("filter-format-Статья").assertContentDescriptionEquals("1 материал")
        compose.onNodeWithTag("filter-format-Ссылка").assertDoesNotExist()
        compose.onNodeWithContentDescription("Закрыть фильтры").performClick()
        selectTopic(textTopic)
        compose.onNodeWithContentDescription("Фильтры").performClick()
        awaitFilterPreview(1)
        filterBodyItem("filter-format-${requireNotNull(store.find(text)).filterFormat()}").assertContentDescriptionEquals("1 материал")
        compose.onNodeWithTag("filter-format-Статья").assertDoesNotExist()
    }

    @Test fun filtersExpandCalendarAndOfferDistinctReelsAndVideoFormats() {
        start()
        compose.onNodeWithContentDescription("Вид каталога: Авторежим").assertIsDisplayed()
        compose.onNodeWithContentDescription("Фильтры").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("filter-other-formats").fetchSemanticsNodes().isNotEmpty() }
        filterBodyItem("filter-other-formats").performClick()
        filterBodyItem("filter-format-Reels").assertIsOff()
        filterBodyItem("filter-format-Видео").assertIsOff()
        filterBodyItem("filter-format-Текст").assertIsDisplayed().assertIsOff()
        compose.onNodeWithTag("filter-tab-Period").performClick()
        compose.onNodeWithTag("filter-period-toggle").performScrollTo().performClick()
        val calendar = compose.onNodeWithTag("inline-filter-calendar")
        compose.onNodeWithContentDescription("Предыдущий месяц").performScrollTo().performClick()
        calendar.assertExists()
        compose.onNodeWithTag("filter-period-toggle").performScrollTo().performClick()
        calendar.assertDoesNotExist()
        compose.onNodeWithTag("filter-tab-Format").performClick()
        filterBodyItem("filter-format-Reels").performClick().assertIsOn()
        awaitFilterPreview(0)
    }

    @Test fun catalogQuickEditSavesTitleAndMovesTheMaterialWithoutLosingOtherFields() {
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        val id = "quick-edit-fixture"
        val record = JSONObject().put("id", id).put("sourceUrl", "https://www.instagram.com/p/CxQuickEdit/")
            .put("title", "Account on Instagram: «Исходная подпись»").put("topic", "Дизайн").put("state", "READY")
            .put("savedAt", 1_900_000_000_000L).put("note", "Моя заметка")
            .put("tags", JSONArray(listOf("Пример")))
        applyTopicSection(record, "Дизайн", "Референсы")
        store.upsert(LibraryEntry(record))
        start()
        val rail = compose.onNodeWithTag("topics-row-0")
        val railBounds = rail.getUnclippedBoundsInRoot()
        val firstTiles = listOf("topic-tile-all", "topic-tile-Дизайн", "topic-tile-Разработка", "topic-tile-Без темы")
        firstTiles.forEach { tag ->
            val tile = compose.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            assertTrue("Whole tile is visible in the initial rail: $tag", tile.left >= railBounds.left && tile.right <= railBounds.right)
        }
        compose.onNodeWithTag("topic-tile-Дизайн").performClick()
        compose.onNodeWithTag("catalog-scope", useUnmergedTree = true).assertTextEquals("Дизайн")
        val menu = compose.onNodeWithTag("material-edit-$id")
        menu.performClick()
        compose.onNodeWithText("Изменить название, тему или раздел").performClick()
        compose.onNodeWithTag("quick-material-title").assertIsDisplayed().performTextReplacement("Новое название")
        compose.onNodeWithTag("material-topic-save").performClick()
        compose.waitUntil(10_000) { store.find(id)?.readerTitle == "Новое название" }
        assertEquals("Референсы", store.find(id)?.topicSection)
        assertEquals("Исходная подпись", store.find(id)?.readerBody)
        assertEquals("Моя заметка", store.find(id)?.note)
        assertEquals(listOf("Пример"), store.find(id)?.tags)
        menu.performClick()
        compose.onNodeWithText("Изменить название, тему или раздел").performClick()
        compose.onNode(hasText("Разработка") and hasAnyAncestor(hasTestTag("organization-topics"))).performScrollTo().performClick()
        compose.onNodeWithTag("material-topic-save").performClick()
        compose.waitUntil(10_000) { store.find(id)?.topic == "Разработка" }
        assertNull(store.find(id)?.topicSection)
        assertEquals("Новое название", store.find(id)?.readerTitle)
        compose.onNodeWithTag("material-$id").assertDoesNotExist()
    }

    @Test fun topicsShowAllAndAllowChangingOnlyTheOverlayLabel() {
        start()
        val allTopics = compose.onNodeWithTag("topic-tile-all")
        allTopics.assertIsSelected()
        compose.onNodeWithTag("topic-selected-mark", useUnmergedTree = true).assertIsDisplayed()
        val allArtwork = compose.onNodeWithTag("topic-cover-all", useUnmergedTree = true)
        allArtwork.assertIsDisplayed()
        assertEquals(allTopics.getUnclippedBoundsInRoot(), allArtwork.getUnclippedBoundsInRoot())
        val topic = compose.onNodeWithTag("topic-tile-Дизайн")
        topic.performClick().assertIsSelected()
        compose.onNode(hasTestTag("topic-selected-mark") and hasAnyAncestor(hasTestTag("topic-tile-Дизайн")),
            useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("topic-cover-Design", useUnmergedTree = true).assertIsDisplayed()
        topic.performTouchInput { longClick() }
        compose.onNodeWithText("Изменить подпись").performClick()
        compose.onNodeWithTag("topic-label-field").performTextReplacement("Работы по дизайну")
        compose.onNodeWithText("Сохранить подпись").performClick()
        topic.assertTextContains("Работы по дизайну")
        compose.onNodeWithTag("topic-cover-Design", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("topics-row-0").performScrollToIndex(0)
        allTopics.performClick().assertIsSelected()
        topic.assertIsNotSelected()
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        assertEquals("Работы по дизайну", context.getSharedPreferences("catalog", 0).readTopicLabels()["Дизайн"])
    }

    @Test fun matchingTopicCoversHaveOneVisibleSelectedMark() {
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        listOf("Нейросети", "Бизнес").forEachIndexed { index, topic ->
            store.upsert(LibraryEntry(JSONObject().put("id", "topic-design-$index").put("title", "Выбор темы")
                .put("topic", topic).put("sourceUrl", "https://www.instagram.com/p/TopicDesign$index/").put("state", "PARTIAL")
                .put("webPublication", JSONObject().put("readableText", "Описание публикации"))))
        }
        compose.setContent { RecoveryApp() }
        compose.waitUntil(15_000) { compose.onAllNodesWithTag("topic-tile-Нейросети").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("topic-tile-Нейросети").performClick().assertIsSelected()
        compose.onAllNodesWithTag("topic-selected-mark", useUnmergedTree = true).assertCountEquals(1)
        compose.onNodeWithTag("topic-cover-AI", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("topic-cover-Finance", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("topic-cover-inbox", useUnmergedTree = true).assertIsDisplayed()
        compose.onRoot().captureRoboImage("topic-design-review-079.png")
    }

    @Test fun tagFiltersKeepManualAndAutomaticOriginsSeparate() {
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        SyntheticRecoveryLibrary.seed(store)
        store.upsert(LibraryEntry(JSONObject().put("id", "tag-origin").put("state", "READY")
            .put("title", "Проверка тегов").put("tags", JSONArray(listOf("Ручная метка")))
            .put("recoveryAutoTags", JSONArray(listOf("Автоматическая метка")))))
        store.upsert(LibraryEntry(JSONObject().put("id", "tag-origin-edited").put("state", "READY")
            .put("title", "Теги исправлены").put("tags", JSONArray())
            .put("recoveryAutoTags", JSONArray(listOf("Скрытая метка"))).put("recoveryTagsEdited", true)))
        start()
        compose.onNodeWithTag("topics-row-0").performScrollToNode(hasTestTag("topic-tile-Без темы"))
        compose.onNodeWithTag("topic-cover-inbox", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Фильтры").performClick()
        compose.onNodeWithTag("filter-tab-Tags").performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("filter-tag-Ручная метка").fetchSemanticsNodes().isNotEmpty()
        }
        filterBodyItem("filter-tag-Ручная метка").assertIsDisplayed().performClick().assertIsSelected()
        compose.onNodeWithTag("filter-tag-Автоматическая метка").assertDoesNotExist()
        compose.onNodeWithTag("filter-tag-Скрытая метка").assertDoesNotExist()
        awaitFilterPreview(1)
    }

    @Test fun materialSortingShowsFourChoicesAndOrdersBySavedDate() {
        start()
        compose.onNodeWithContentDescription("Фильтры").performClick()
        compose.onNodeWithText("Вид каталога").assertDoesNotExist()
        compose.onNodeWithText("Смотреть Reels").assertDoesNotExist()
        compose.onNodeWithTag("filter-tab-Sort").performClick()
        val newest = filterBodyItem("filter-sort-$SortNewest").assertIsSelected()
        filterBodyItem("filter-sort-$SortTitleAscending").assertIsNotSelected()
        filterBodyItem("filter-sort-$SortTitleDescending").assertIsNotSelected()
        filterBodyItem("filter-sort-$SortOldest").performClick().assertIsSelected()
        newest.assertIsNotSelected()
        compose.onNodeWithTag("material-filters").captureRoboImage("recovery-material-filters-sorting.png")
        compose.onNodeWithTag("apply-material-filters").performClick()
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        val firstId = store.entries.value.filterNot { it.collectionOnly }.minBy(LibraryEntry::savedAt).id
        compose.onNodeWithTag("material-$firstId").assertIsDisplayed()
        compose.onNodeWithContentDescription("Фильтры").performClick()
        compose.onNodeWithTag("filter-tab-Sort").performClick()
        filterBodyItem("filter-sort-$SortNewest").performClick().assertIsSelected()
    }

    @Test fun selectedTopicExposesSectionsAndGroupsMultiplePosts() {
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        val first = store.saveSharedContent("Перелёт в Таиланд", JSONArray(), "Поездки для теста")
        val second = store.saveSharedContent("Отель в Таиланде", JSONArray(), "Поездки для теста")
        store.saveSharedContent("Один день на Бали", JSONArray(), "Поездки для теста")
        compose.setContent { RecoveryApp() }
        compose.waitUntil(15_000) { compose.onAllNodesWithText("Поездки для теста").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Фильтры").performClick()
        compose.onNodeWithText("Разделы").assertDoesNotExist()
        compose.onNodeWithContentDescription("Закрыть фильтры").performClick()
        compose.onNodeWithText("Поездки для теста").performClick()
        compose.onNodeWithContentDescription("Фильтры").performClick()
        filterBodyItem("filter-sections").performClick()
        compose.onNodeWithText("Создать раздел").performClick()
        compose.onNodeWithText("Название раздела").performTextInput("Таиланд")
        val picker = hasAnyAncestor(hasTestTag("topic-section-materials"))
        compose.onNode(hasText("Перелёт в Таиланд") and picker).performClick()
        compose.onNode(hasText("Отель в Таиланде") and picker).performClick()
        compose.onNodeWithText("Сохранить раздел").performClick()
        compose.waitUntil(10_000) { store.find(first)?.topicSection == "Таиланд" && store.find(second)?.topicSection == "Таиланд" }
        compose.onNodeWithTag("apply-material-filters").performClick()
        compose.onNodeWithTag("catalog-count").assertTextEquals("2 материала")
        compose.onNodeWithContentDescription("Фильтры").performClick()
        filterBodyItem("filter-sections").performClick()
        compose.onNodeWithText("Все разделы").onParent().onParent().captureRoboImage("recovery-topic-sections.png")
        compose.onNodeWithText("Все разделы").performClick()
        compose.onNodeWithTag("apply-material-filters").performClick()
        compose.onNodeWithTag("catalog-count").assertTextEquals("3 материала")
    }

    @Test fun switchesAndClearsAnIndividualMaterialsSectionFromItsFooter() {
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        val topic = "Тема для назначения раздела"
        val first = store.saveSharedContent("Материал с изменяемым разделом", JSONArray(), topic)
        val peer = store.saveSharedContent("Материал из существующего раздела", JSONArray(), topic)
        store.saveTopicSection(topic, "Существующий раздел", setOf(peer))
        compose.setContent { RecoveryApp() }
        compose.waitUntil(15_000) { compose.onAllNodesWithTag("material-$first").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("material-$first").performClick()

        fun openTopicSheet() = compose.onNode(hasText("Тема") and hasAnyAncestor(hasTestTag("post-reader-$first")))
            .performScrollTo().performClick()
        fun sectionChoice(name: String): SemanticsNodeInteraction {
            compose.onNodeWithTag("organization-sections").performScrollToNode(hasText(name))
            return compose.onNode(hasText(name) and hasAnyAncestor(hasTestTag("organization-sections")))
        }
        fun saveTopic() = compose.onNodeWithTag("material-topic-save").performClick()
        openTopicSheet()
        sectionChoice("Существующий раздел").performClick()
        saveTopic()
        compose.waitUntil(10_000) { store.find(first)?.topicSection == "Существующий раздел" }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("material-topic-save").fetchSemanticsNodes().isEmpty() }

        openTopicSheet()
        sectionChoice("Новый раздел").performClick()
        compose.onNodeWithText("Название раздела").performTextInput("Новый маршрут")
        compose.onNodeWithText("Выбрать этот раздел").performScrollTo().performClick()
        saveTopic()
        compose.waitUntil(10_000) { store.find(first)?.topicSection == "Новый маршрут" }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("material-topic-save").fetchSemanticsNodes().isEmpty() }

        openTopicSheet()
        sectionChoice("Без раздела").performClick()
        saveTopic()
        compose.waitUntil(10_000) { store.find(first)?.topicSection == null }
        assertEquals(topic, store.find(first)?.topic)
        assertEquals("Существующий раздел", store.find(peer)?.topicSection)
    }

    @Test fun canBuildAnOrderedCarouselFromTheAddMenu() {
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        val destinationTopic = "Путешествия для фотокарусели"
        val destinationSection = "Отобранные фото"
        val existing = store.saveSharedContent("Ориентир для рубрики", JSONArray(), destinationTopic)
        store.saveTopicSection(destinationTopic, destinationSection, setOf(existing))
        val pictures = listOf("Исходное фото альфа" to android.graphics.Color.RED, "Исходное фото бета" to android.graphics.Color.GREEN)
        for ((caption, color) in pictures) {
            val bitmap = android.graphics.Bitmap.createBitmap(24, 24, android.graphics.Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(color)
            val file = java.io.File.createTempFile("carousel-runtime", ".png", store.mediaRoot.parentFile)
            file.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
            val digest = hash(file)
            if (!store.mediaRoot.resolve(digest).exists()) file.copyTo(store.mediaRoot.resolve(digest))
            file.delete()
            store.saveSharedContent(caption, JSONArray().put(JSONObject().put("id", digest)
                .put("sha256", digest).put("mimeType", "image/png").put("role", "CONTENT")))
        }
        compose.setContent { RecoveryApp() }
        compose.waitUntil(15_000) { compose.onAllNodesWithTag("unified-catalog").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Добавить").performClick()
        compose.onNodeWithText("Создать карусель").performClick()
        val second = "Фото из «Исходное фото бета»"
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription(second).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription(second).performClick()
        compose.onNodeWithContentDescription("Фото из «Исходное фото альфа»").performClick()
        compose.onNodeWithTag("carousel-photo-picker").onParent().captureRoboImage("recovery-photo-carousel-builder.png")
        compose.onNodeWithText("Далее").performClick()
        compose.onNodeWithText("Параметры").performClick()
        compose.onNodeWithText("Название карусели").performTextInput("Два снимка вместе")
        compose.onNodeWithText("Тема и раздел").performClick()
        compose.onNode(hasText(destinationTopic) and hasAnyAncestor(hasTestTag("organization-topics"))).performScrollTo().performClick()
        val sectionsRail = compose.onNodeWithTag("organization-sections")
        val section = hasText(destinationSection) and hasAnyAncestor(hasTestTag("organization-sections"))
        sectionsRail.performScrollTo().performScrollToNode(section)
        compose.onNode(section).assertIsDisplayed().performClick().assertIsSelected()
        compose.onNodeWithText("$destinationTopic · $destinationSection").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Слайды").performClick()
        compose.onNodeWithTag("carousel-photo-order").performScrollToNode(hasContentDescription("Переместить слайд 2 выше"))
        compose.onNodeWithContentDescription("Переместить слайд 2 выше").performScrollTo().performClick()
        compose.onNodeWithText("Создать карусель").performClick()
        compose.waitUntil(10_000) { store.entries.value.any { it.title == "Два снимка вместе" } }
        val carousel = store.entries.value.single { it.title == "Два снимка вместе" }
        assertEquals(destinationTopic, carousel.topic)
        assertEquals(destinationSection, carousel.topicSection)
        assertEquals(listOf("Исходное фото альфа", "Исходное фото бета"),
            carousel.content.map { carouselPhotoOrigin(it)?.title })
    }

    @Test fun linkedPublicationInReaderOpensAnExplicitSaveAction() {
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        val address = "https://example.org/linked"
        val blocks = JSONArray().put(JSONObject().put("kind", "LINK").put("linkUrl", address).put("label", "Статья по теме"))
        val entry = LibraryEntry(JSONObject().put("id", "parent").put("title", "Исходная статья")
            .put("sourceUrl", "https://example.org/post").put("webPublication", JSONObject().put("readerBlocks", blocks)))
        var saved: String? = null
        compose.setContent {
            RecoveryDetail(listOf(entry), entry.id, store, {}, {}, {}, {}, {}, {}, {},
                onSaveLinkedArticle = { saved = it })
        }
        compose.onNodeWithText("Статья по теме").performClick()
        compose.onNodeWithText("Сохранить в библиотеку").performClick()
        compose.runOnIdle { assertEquals(address, saved) }
    }

    @Test fun oldInstagramDetailShowsCaptionOnceAndOffersSourcePlayback() {
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        val url = "https://www.instagram.com/reel/ReaderLayoutExample/"
        val caption = "Сначала первая строка.\n\nЗатем вторая."
        val id = store.saveUrl(url)
        store.edit(id) { record ->
            record.put("title", "Автор on Instagram: \"$caption\"")
                .put("state", "PARTIAL")
                .put("webPublication", JSONObject().put("description", caption)
                    .put("previewKind", "METADATA_SNAPSHOT").put("previewAttachmentId", "snapshot"))
                .put("attachments", JSONArray().put(JSONObject().put("id", "snapshot").put("role", "POSTER")
                    .put("mimeType", "image/jpeg")))
        }
        compose.setContent {
            RecoveryDetail(listOf(store.find(id)!!), id, store, {}, {}, {}, {}, {}, {}, {})
        }
        compose.onNodeWithText("Автор").assertIsDisplayed()
        compose.onNodeWithText("Сначала первая строка.").assertIsDisplayed()
        compose.onNodeWithText("Затем вторая.").assertIsDisplayed()
        compose.onNodeWithText("Смотреть в источнике").assertIsDisplayed()
        compose.onNodeWithText("Автор on Instagram: \"$caption\"").assertDoesNotExist()
        compose.onNodeWithContentDescription("Открыть медиа").assertDoesNotExist()
    }

    @Test fun partialInstagramCarouselShowsOneStatusAndCanRetryOrOpenTheSource() {
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        val id = store.saveUrl("https://www.instagram.com/p/PartialCarousel/")
        val reason = "Сохранено медиа: 2 из 3."
        store.edit(id) { it.put("state", "PARTIAL").put("error", reason)
            .put("webPublication", JSONObject().put("description", "Описание сохранённой публикации")) }
        var retryId = ""
        compose.setContent {
            RecoveryDetail(listOf(store.find(id)!!), id, store, {}, {}, {}, {},
                onRetry = { retryId = it }, onSave = {}, onSend = {})
        }
        compose.onNodeWithTag("post-reader-$id").performScrollToNode(hasText(reason))
        compose.onAllNodesWithText(reason).assertCountEquals(1)
        compose.onNodeWithText("Открыть в Instagram").assertHasClickAction()
        compose.onNodeWithText("Повторить").performClick()
        compose.runOnIdle { assertEquals(id, retryId) }
    }

    @Test fun failedMaterialShowsRecoveryBeforeAiAndAttachesToTheSameEntry() {
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        val id = store.saveUrl("https://vk.com/wall-123456_9")
        store.edit(id) { it.put("state", "FAILED").put("error", "HTTP 403")
            .put(ImportAiStateKey, ImportAiState.UNAVAILABLE.name) }
        var retryId = ""
        var attachId = ""
        compose.setContent {
            RecoveryDetail(listOf(store.find(id)!!), id, store, {}, {}, {}, {},
                onRetry = { retryId = it }, onSave = {}, onSend = {}, onAttach = { attachId = it })
        }
        val reader = compose.onNodeWithTag("post-reader-$id")
        val recovery = compose.onNodeWithTag("material-import-recovery").assertIsDisplayed()
        compose.onNodeWithText("Не удалось загрузить материал").assertIsDisplayed()
        compose.onAllNodesWithText("Источник ограничил доступ").assertCountEquals(1)
        compose.onNodeWithText("Открыть в VK").assertHasClickAction()
        compose.onNodeWithText("Повторить загрузку").performClick()
        compose.onNodeWithText("Прикрепить файл").performClick()
        reader.performScrollToNode(hasText("Автоанализ при импорте недоступен"))
        val ai = compose.onNodeWithText("Автоанализ при импорте недоступен")
        assertTrue(recovery.getUnclippedBoundsInRoot().top < ai.getUnclippedBoundsInRoot().top)
        compose.runOnIdle {
            assertEquals(id, retryId)
            assertEquals(id, attachId)
        }
    }

    @Test fun standardYouTubeSourcePlaybackWithoutAPosterDoesNotShowRecovery() {
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        val url = "https://youtu.be/abcdefghijk"
        val id = store.saveUrl(url)
        store.edit(id) { it.put("state", "PARTIAL").put("error", "YouTube воспроизводит ролик в источнике.") }
        compose.setContent {
            RecoveryDetail(listOf(store.find(id)!!), id, store, {}, {}, {}, {}, {}, {}, {})
        }
        compose.onNodeWithText("Смотреть в источнике").assertHasClickAction()
        compose.onNodeWithTag("material-import-recovery").assertDoesNotExist()
    }

    @Test fun carouselSwipesInPlaceAndUsesToolsForTheSelectedSlide() {
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        val images = (1..2).map { index ->
            val digest = index.toString().repeat(64)
            val bitmap = android.graphics.Bitmap.createBitmap(320, 384, android.graphics.Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(if (index == 1) 0xff548486.toInt() else 0xff496481.toInt())
            android.graphics.Canvas(bitmap).drawText("SLIDE $index", 50f, 190f,
                android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    color = android.graphics.Color.WHITE
                    textSize = 48f
                })
            store.mediaRoot.resolve(digest).outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
            JSONObject().put("id", "slide-$index").put("sha256", digest)
                .put("mimeType", "image/png").put("role", "CONTENT").put("width", 320).put("height", 384)
        }
        val entry = LibraryEntry(JSONObject().put("id", "inline-carousel-test")
            .put("sourceUrl", "https://www.instagram.com/p/InlineCarousel/").put("title", "Карусель для проверки")
            .put("topic", "Фото").put("savedAt", 20)
            .put("attachments", JSONArray(images)))
        val next = LibraryEntry(JSONObject().put("id", "next-post").put("title", "Следующий пост")
            .put("topic", "Фото").put("savedAt", 10))
        var saved: String? = null
        compose.setContent {
            RecoveryDetail(listOf(entry, next), entry.id, store, {}, {}, {}, {}, {}, { saved = it.text("id") }, {})
        }
        compose.onNodeWithText("По теме").assertDoesNotExist()
        compose.onNodeWithTag("inline-media-counter").assertTextEquals("1 / 2")
        compose.onNodeWithTag("inline-media-${entry.id}").performTouchInput { swipeLeft() }
        compose.onNodeWithTag("inline-media-counter").assertTextEquals("2 / 2")
        val actions = listOf("Обрезать и редактировать фото", "Распознать текст на фото", "Только это фото в коллекцию",
            "Скачать фото", "Поделиться фото", "Действия со слайдом")
        val bounds = actions.map { compose.onNodeWithContentDescription(it).assertIsDisplayed().fetchSemanticsNode().boundsInRoot }
        assertEquals(1, bounds.map { it.top }.distinct().size)
        compose.waitUntil(5000) { compose.onAllNodesWithContentDescription("Карусель для проверки").fetchSemanticsNodes().isNotEmpty() }
        compose.onRoot().captureRoboImage("recovery-inline-carousel.png")
        compose.onNodeWithContentDescription("Скачать фото").performClick()
        compose.runOnIdle { assertEquals("slide-2", saved) }
    }

    @Test fun removesLastSlideAndCanRestoreItFromTheMaterialMenu() {
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        val id = store.saveUrl("https://www.instagram.com/p/RemoveCurrent/")
        val assets = (1..2).map { index ->
            val digest = ('a' + index).toString().repeat(64)
            val bitmap = android.graphics.Bitmap.createBitmap(160, 90, android.graphics.Bitmap.Config.ARGB_8888)
            store.mediaRoot.resolve(digest).outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
            JSONObject().put("id", "removed-$index").put("sha256", digest).put("mimeType", "image/png")
                .put("role", "CONTENT").put("width", 160).put("height", 90)
        }
        store.attachFiles(id, assets)
        compose.setContent {
            val data = store.entries.collectAsState().value.filter { it.id == id }
            RecoveryDetail(data, id, store, {}, {}, {}, {}, {}, {}, {})
        }
        compose.onNodeWithTag("inline-media-$id").performTouchInput { swipeLeft() }
        compose.onNodeWithTag("inline-media-counter").assertTextEquals("2 / 2")
        compose.onNodeWithContentDescription("Действия со слайдом").performClick()
        compose.onNodeWithText("Убрать из карусели").performClick()
        compose.onNodeWithText("Убрать").performClick()
        compose.waitUntil(10_000) { store.find(id)?.content?.size == 1 }
        compose.onNodeWithTag("inline-media-$id").assertIsDisplayed()
        compose.onNodeWithTag("inline-media-counter").assertDoesNotExist()
        compose.onNodeWithContentDescription("Действия с материалом").performClick()
        compose.onNodeWithText("Вернуть убранные вложения").performClick()
        compose.waitUntil(10_000) { store.find(id)?.content?.size == 2 }
        compose.onNodeWithTag("inline-media-counter").assertIsDisplayed()
    }

    @Test fun bookmarkAddsAndRemovesTheWholeMaterialFromACollection() {
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        val id = store.saveUrl("https://example.org/whole-material-flag")
        store.edit(id) { it.put("state", "READY").put("savedAt", Long.MAX_VALUE) }
        start()
        val entry = requireNotNull(store.find(id))
        val collection = store.createCollection("Через флажок")
        val second = store.createCollection("Ещё одна подборка")
        compose.onNodeWithTag("material-${entry.id}").performClick()
        compose.onNodeWithContentDescription("В коллекцию").performClick()
        compose.onNodeWithContentDescription("Закрыть окно «В коллекцию»").assertIsDisplayed()
        val collectionChoices = compose.onNode(hasScrollAction() and
            hasAnyAncestor(hasAnyDescendant(hasContentDescription("Закрыть окно «В коллекцию»"))),
            useUnmergedTree = true)
        collectionChoices.performScrollToNode(hasText("Через флажок"))
        compose.onNodeWithText("Через флажок").assertIsEnabled().performClick()
        collectionChoices.performScrollToNode(hasText("Ещё одна подборка"))
        compose.onNodeWithText("Ещё одна подборка").performClick()
        collectionChoices.performScrollToNode(hasText("Через флажок"))
        compose.onNodeWithText("Через флажок").assertIsOn()
        assertTrue(store.collectionsFor(entry.id).isEmpty())
        compose.onNodeWithText("Сохранить выбор").performClick()
        compose.waitUntil(10000) { store.collectionsFor(entry.id) == setOf(collection, second) }
    }

    @Test fun collectionBoardOpensNestedAndSmartCollectionsAndPinsTheParent() {
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        val parent = store.createCollection("Дневник путешествий")
        val child = store.createCollection("Пешие маршруты", parentId = parent)
        val saved = store.saveSharedContent("Прогулка по берегу", JSONArray(), tags = listOf("поход"))
        val smart = store.createCollection("Подборка походов", parentId = parent, rule = CollectionRule(tag = "поход"))
        start()
        compose.onNodeWithContentDescription("Коллекции").performClick()
        compose.onNodeWithTag("collection-card-$child").assertDoesNotExist()
        compose.onNodeWithContentDescription("Действия коллекции Дневник путешествий").performClick()
        compose.onNodeWithText("Закрепить").performClick()
        compose.waitUntil(10_000) { store.collections.value.firstOrNull { it.id == parent }?.settings?.pinned == true }
        compose.onNodeWithContentDescription("Закреплена").assertExists()
        compose.onNodeWithTag("collection-card-$parent").performClick()
        compose.onNodeWithTag("collection-card-$child").assertDoesNotExist()
        compose.onNodeWithText("По папкам").performClick()
        fun waitForChild() = compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("collection-card-$child").fetchSemanticsNodes().isNotEmpty()
        }
        waitForChild()
        compose.onNodeWithTag("collection-card-$child").assertIsDisplayed()
        compose.onNodeWithTag("collection-card-$smart").assertIsDisplayed().performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("material-$saved").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("По правилам · #поход").assertIsDisplayed()
        compose.onRoot().captureRoboImage("recovery-smart-collection.png")
        compose.onNodeWithTag("material-$saved").assertIsDisplayed()
        compose.onNodeWithContentDescription("К коллекциям").performClick()
        waitForChild()
        compose.onNodeWithTag("collection-card-$child").assertIsDisplayed()
        compose.onNodeWithContentDescription("К коллекциям").performClick()
        compose.onNodeWithTag("collection-board").assertIsDisplayed()
        compose.onNodeWithTag("collection-card-$child").assertDoesNotExist()
    }

    @Test fun switchingTabsPreservesTheCatalogAndOpenCollection() {
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        val parent = store.createCollection("Материалы поездки")
        val child = store.createCollection("Вложенная подборка", parentId = parent)
        start()
        selectAdditionalSource("Telegram")
        val counter = compose.onNodeWithTag("catalog-count", useUnmergedTree = true)
        counter.assertTextEquals("2 материала")

        compose.onNodeWithContentDescription("AI").performClick()
        compose.onNodeWithTag("ai-center").assertIsDisplayed()
        compose.onNodeWithContentDescription("Библиотека").performClick()
        counter.assertTextEquals("2 материала")
        compose.onNodeWithContentDescription("Библиотека").performClick()
        counter.assertTextEquals("2 материала")

        compose.onNodeWithContentDescription("Коллекции").performClick()
        compose.onNodeWithTag("collection-card-$parent").performClick()
        compose.onNodeWithText("По папкам").performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("collection-card-$child").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("collection-card-$child").performClick()
        compose.onNodeWithText("Другие").performClick()
        compose.onNodeWithContentDescription("Библиотека").performClick()
        counter.assertTextEquals("2 материала")

        compose.onNodeWithContentDescription("Коллекции").performClick()
        compose.onNodeWithText("Вложенная подборка").assertIsDisplayed()
        compose.onNodeWithText("Другие").assertIsSelected()
        compose.onNodeWithContentDescription("К коллекциям").performClick()
        compose.onNodeWithText("Материалы поездки").assertIsDisplayed()
    }

    @Test fun returningToThemesKeepsTheVisibleCatalogRow() {
        start()
        val grid = compose.onNodeWithTag("material-grid")
        grid.performScrollToKey("sample-12")
        compose.onNodeWithTag("material-sample-12").assertIsDisplayed()
        val before = compose.onNodeWithTag("material-sample-12").getUnclippedBoundsInRoot()
        compose.onNodeWithContentDescription("AI").performClick()
        compose.onNodeWithContentDescription("Библиотека").performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onRoot().captureRoboImage("audit-after-tab-return.png")
        compose.waitUntil(5_000) { compose.onNodeWithTag("material-sample-12").isDisplayed() }
        assertEquals("The same catalog row must retain its position after navigation", before.top,
            compose.onNodeWithTag("material-sample-12").getUnclippedBoundsInRoot().top)
        compose.onNodeWithTag("material-sample-12").assertIsDisplayed()
    }

    @Test fun catalogPinsControlsWhileTopicsScrollAway() {
        start()
        val grid = compose.onNodeWithTag("material-grid")
        val controls = compose.onNodeWithTag("catalog-controls")
        compose.onNodeWithTag("catalog-topics-and-sources").assertIsDisplayed()
        val expandedTop = controls.getUnclippedBoundsInRoot().top
        grid.performScrollToKey("sample-12")
        controls.assertIsDisplayed()
        assertTrue(controls.getUnclippedBoundsInRoot().top < expandedTop)
        compose.onNodeWithContentDescription("Фильтры").performClick()
        compose.onNodeWithTag("filter-tab-Tags").performClick()
        filterBodyItem("filter-tag-search").performTextInput("Пример")
        compose.onNodeWithContentDescription("Закрыть фильтры").performClick()
        compose.onNodeWithTag("material-sample-12").assertExists()
        grid.performScrollToIndex(0)
        compose.onNodeWithTag("catalog-topics-and-sources").assertIsDisplayed()
    }

    @Test fun horizontalReaderSwipeChangesPostsAndVerticalReaderSwipeKeepsTheCurrentPost() {
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        fun entry(index: Int) = LibraryEntry(JSONObject().put("id", "horizontal-$index")
            .put("title", "Чтение $index").put("topic", "Материалы")
            .put("originalText", (1..60).joinToString("\n") { "Абзац $it текста публикации $index." }))
        val entries = listOf(entry(0), entry(1))
        compose.setContent {
            RecoveryDetail(entries, entries.first().id, store, {}, {}, {}, {}, {}, {}, {})
        }
        val reader = compose.onNodeWithTag("detail-material-pages")
        compose.onNodeWithText("1/2").assertIsDisplayed()
        reader.performTouchInput { swipeUp() }
        compose.onNodeWithText("1/2").assertIsDisplayed()
        reader.performTouchInput { swipeLeft() }
        compose.onNodeWithText("2/2").assertIsDisplayed()
        reader.performTouchInput { swipeRight() }
        compose.onNodeWithText("1/2").assertIsDisplayed()
    }

    @Test fun fullscreenSwipesPastOtherTopicsAndKeepsHorizontalCarousel() {
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        fun entry(index: Int, topic: String, slides: Int): LibraryEntry {
            val list = (0 until slides).map { slide ->
                val digest = (3 + index * 2 + slide).toString().repeat(64)
                val bitmap = android.graphics.Bitmap.createBitmap(320, 420, android.graphics.Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(android.graphics.Color.BLUE + slide)
                store.mediaRoot.resolve(digest).outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                bitmap.recycle()
                JSONObject().put("id", "view-$index-$slide").put("sha256", digest).put("mimeType", "image/png")
                    .put("role", "CONTENT").put("width", 320).put("height", 420)
            }
            return LibraryEntry(JSONObject().put("id", "fullscreen-${index}").put("title", "Публикация $index")
                .put("topic", topic).put("attachments", JSONArray(list)))
        }
        val first = entry(0, "Дизайн", 2)
        val other = entry(1, "Бизнес", 1)
        val last = entry(2, "Дизайн", 1)
        var inCollection by androidx.compose.runtime.mutableStateOf(false)
        compose.setContent {
            RecoveryDetail(listOf(first, other, last), first.id, store, {}, {}, {}, {}, {}, {}, {}, fromCollection = inCollection)
        }
        compose.onNodeWithTag("inline-media-${first.id}").performTouchInput { click(center) }
        val viewer = compose.onNodeWithTag("fullscreen-media")
        viewer.assertIsDisplayed().performTouchInput { swipeLeft() }
        viewer.performTouchInput { click(center) }
        compose.mainClock.advanceTimeBy(350)
        compose.onNodeWithText("2 / 2").assertIsDisplayed()
        viewer.performTouchInput { swipeUp() }
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Публикация 2").fetchSemanticsNodes().isNotEmpty() }
        viewer.assertIsDisplayed().performTouchInput { swipeDown() }
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Публикация 0").fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle { inCollection = true }
        viewer.performTouchInput { swipeUp() }
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Публикация 1").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun collectionFragmentsStayOutOfThemesAndUseTwoMediaColumns() {
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        val id = store.saveUrl("https://example.org/collection-media-039")
        val photos = listOf(100 to 150, 160 to 90).mapIndexed { index, (width, height) ->
            val bitmap = android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(if (index == 0) 0xff548486.toInt() else 0xff496481.toInt())
            val file = store.mediaRoot.resolve(".grid-${index}.png")
            file.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
            val sha = hash(file)
            require(file.renameTo(store.mediaRoot.resolve(sha)))
            JSONObject().put("id", "grid-$index").put("sha256", sha).put("fileName", "$sha.png")
                .put("mimeType", "image/png").put("role", "CONTENT").put("width", width).put("height", height)
        }
        store.attachFiles(id, photos)
        val collection = store.createCollection("Кадры для доски")
        val fragments = photos.map { store.savePartToCollection(id, PostPart.Media(it), collection) }
        start()
        fragments.forEach { compose.onNodeWithTag("material-$it").assertDoesNotExist() }
        compose.onNodeWithContentDescription("Коллекции").performClick()
        compose.onNodeWithText("Кадры для доски").performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("collection-media-${fragments[0]}", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        val tall = compose.onNodeWithTag("collection-media-${fragments[0]}", useUnmergedTree = true).assertIsDisplayed()
        val wide = compose.onNodeWithTag("collection-media-${fragments[1]}", useUnmergedTree = true).assertIsDisplayed()
        assertNotEquals(tall.fetchSemanticsNode().boundsInRoot.left, wide.fetchSemanticsNode().boundsInRoot.left)
        assertTrue(tall.fetchSemanticsNode().boundsInRoot.height > wide.fetchSemanticsNode().boundsInRoot.height)
        compose.onRoot().captureRoboImage("recovery-collection-gallery.png")
        for ((label, mode) in listOf("Карточки" to "cards", "Список" to "list", "Мозаика" to "wall")) {
            compose.onNodeWithContentDescription("Вид и сортировка коллекции").performClick()
            compose.onNodeWithText(label).performClick()
            compose.waitUntil(10_000) {
                val tag = if (mode == "wall") "collection-media-${fragments[0]}" else "material-${fragments[0]}"
                compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("collection-$mode").assertIsDisplayed()
            compose.onRoot().captureRoboImage("recovery-collection-$mode.png")
        }
        compose.onNodeWithContentDescription("Библиотека").performClick()
        compose.onNodeWithTag("unified-catalog").assertIsDisplayed()
        fragments.forEach { compose.onNodeWithTag("material-$it").assertDoesNotExist() }
    }

    @Test fun verticalReadingScrollStaysOnTheCurrentMaterial() {
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        val blocks = JSONArray((1..35).map { index ->
            JSONObject().put("kind", "PARAGRAPH").put("runs",
                JSONArray(listOf(JSONObject().put("text", "Раздел $index. Длинный материал для проверки прокрутки."))))
        })
        val entry = LibraryEntry(JSONObject().put("id", "long").put("title", "Первый материал")
            .put("webPublication", JSONObject().put("readerBlocks", blocks)))
        val next = LibraryEntry(JSONObject().put("id", "second").put("title", "Второй материал"))
        compose.setContent { RecoveryDetail(listOf(entry, next), entry.id, store, {}, {}, {}, {}, {}, {}, {}) }
        val reader = compose.onNodeWithTag("post-reader-long")
        reader.performScrollToIndex(35)
        reader.performTouchInput { swipeUp() }
        compose.onNodeWithTag("post-reader-long").assertIsDisplayed()
        compose.onNodeWithText("Раздел 35. Длинный материал для проверки прокрутки.").assertIsDisplayed()
        compose.onNodeWithText("Второй материал").assertIsNotDisplayed()
    }

    @Test fun reelsViewerSwipesBetweenPostsAndOpensTheCurrentMaterial() {
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        val entries = (1..2).map { index ->
            LibraryEntry(JSONObject().put("id", "reel-$index").put("title", "Ролик $index")
                .put("sourceUrl", "https://www.instagram.com/reel/ViewExample$index/"))
        }
        var opened: String? = null
        var closed = false
        compose.setContent {
            ReelsViewer(entries, store, onClose = { closed = true }, onDetails = { opened = it })
        }
        compose.onNodeWithText("1 / 2").assertIsDisplayed()
        compose.onNodeWithText("Видео не загружено").assertIsDisplayed()
        compose.onNodeWithContentDescription("Фон Reels").performClick()
        compose.onNodeWithText("Графит").performClick()
        compose.runOnIdle {
            val context = ApplicationProvider.getApplicationContext<android.content.Context>()
            assertEquals("Gray", context.getSharedPreferences("fullscreen", 0).getString("reelsBackground", null))
        }
        compose.onRoot().captureRoboImage("recovery-reels.png")
        compose.onNodeWithTag("reels-pages").performTouchInput { swipeUp() }
        compose.onNodeWithText("2 / 2").assertIsDisplayed()
        compose.onNodeWithText("Материал").assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("Закрыть Reels").performClick()
        compose.runOnIdle {
            assertEquals("reel-2", opened)
            assertTrue(closed)
        }
    }

    @Test fun catalogShowsReelsPreviewAndKeepsTheSelectedLayout() {
        start()
        chooseLayout("В строку")
        openLayoutOptions()
        compose.onNodeWithText("В строку").assertIsSelected()
        compose.onNodeWithTag("catalog-layout-reels-preview", useUnmergedTree = true)
            .assertWidthIsEqualTo(52.dp).assertHeightIsEqualTo(34.dp)
            .onParent().captureRoboImage("recovery-catalog-layout-reels.png")
        compose.onNodeWithTag("catalog-layout-reels").performScrollTo().performClick()
        compose.onNodeWithTag("reels-viewer").assertIsDisplayed()
        compose.onNodeWithContentDescription("Закрыть Reels").performClick()
        openLayoutOptions()
        compose.onNodeWithText("В строку").assertIsSelected()
    }

    @Test @Config(qualifiers = "w420dp-h800dp-xhdpi")
    fun wideCatalogOpensAllLayoutsAndReelsFromItsToolbar() {
        start()
        val trigger = compose.onNodeWithTag("catalog-layout-trigger").assertIsDisplayed()
        trigger.assertHeightIsEqualTo(48.dp)
        (0..3).forEach {
            compose.onNodeWithTag("catalog-mode-$it").assertIsDisplayed()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, androidx.compose.ui.semantics.Role.RadioButton))
        }
        trigger.performClick()
        val choices = hasAnyAncestor(hasTestTag("catalog-layout-choices"))
        CatalogLayout.entries.forEach { layout ->
            compose.onNode(hasText(layout.label) and choices).performScrollTo().assertIsDisplayed()
        }
        compose.onNode(hasText("Авторежим") and choices).performScrollTo().assertIsSelected()
        compose.onNode(hasText("3 в ряд") and choices).performScrollTo().performClick()
        compose.onNodeWithTag("catalog-mode-3").assertIsSelected()
        trigger.performClick()
        compose.onNode(hasText("Reels") and choices).performScrollTo().performClick()
        compose.onNodeWithTag("reels-viewer").assertIsDisplayed()
        compose.onNodeWithContentDescription("Закрыть Reels").performClick()
        compose.onNodeWithTag("catalog-mode-3").assertIsSelected()
        trigger.performClick()
        compose.onNode(hasText("Авторежим") and choices).performScrollTo().performClick()
        trigger.assertContentDescriptionEquals("Вид каталога: Авторежим")
        compose.onRoot().captureRoboImage("recovery-catalog-wide-toolbar.png")
    }

    @Test fun youtubeMaterialCanAttachMediaWithoutTheDownloaderPicker() {
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        val id = "youtube-material"
        val entry = LibraryEntry(JSONObject().put("id", id).put("sourceUrl", "https://youtu.be/abcdefghijk?si=test"))
        var attachmentTarget: String? = null
        compose.setContent {
            RecoveryDetail(listOf(entry), id, store, {}, {}, {}, {}, {}, {}, {},
                onAttach = { attachmentTarget = it })
        }
        compose.onNodeWithContentDescription("Действия с материалом").performClick()
        compose.onNodeWithText("Другой способ загрузки").assertDoesNotExist()
        compose.onNodeWithText("Скачать фото или видео").assertDoesNotExist()
        compose.onNodeWithText("Прикрепить скачанные файлы").performClick()
        compose.runOnIdle { assertEquals(id, attachmentTarget) }
    }

    @Test fun incomingShareWaitsForManualDraftAndOnlyConsumesTheSharedForm() {
        val manual = "https://example.invalid/local-draft"
        val shared = "https://example.invalid/queued-draft"
        var pending by mutableStateOf<Intent?>(null)
        var completed = 0
        compose.setContent {
            RecoveryApp(pending) {
                completed++
                pending = null
            }
        }
        compose.waitUntil(15_000) { compose.onAllNodesWithTag("unified-catalog").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Добавить").performClick()
        compose.onNodeWithTag("paste-link").performClick()
        compose.onNodeWithText("Ссылка").performTextReplacement(manual)
        compose.runOnIdle {
            pending = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, shared)
        }
        compose.onNodeWithText("Ссылка").assertTextContains(manual)
        compose.onNodeWithContentDescription("Закрыть добавление").performClick()
        compose.onNodeWithText("Ссылка").assertTextContains(shared)
        compose.runOnIdle { assertEquals(0, completed) }
        compose.onNodeWithContentDescription("Закрыть добавление").performClick()
        compose.onNodeWithContentDescription("Закрыть добавление").assertDoesNotExist()
        compose.runOnIdle { assertEquals(1, completed) }
    }

    @Test fun addLinkPasteSavesEveryUrlEvenWithAnActiveSourceFilter() {
        start()
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        selectAdditionalSource("Telegram")
        compose.onNodeWithContentDescription("Добавить").performClick()
        val links = System.getenv("INSTA_TEST_LINKS")?.lineSequence()?.toList() ?: listOf(
            "https://example.invalid/recovery-batch-one", "https://example.invalid/recovery-batch-two",
        )
        compose.onNodeWithTag("paste-link").performClick()
        compose.onNodeWithText("Ссылка").performTextInput(links.joinToString(", г, "))
        compose.onNodeWithTag("capture-destination-Collections").performScrollTo().performClick()
        compose.onNodeWithTag("capture-collections").performScrollTo().performClick()
        compose.onNodeWithText("Создать коллекцию").performScrollTo().performClick()
        compose.onNodeWithText("Название").performTextInput("Входящие ссылки")
        compose.onNodeWithText("Создать").performClick()
        compose.waitUntil(10_000) { store.collections.value.any { it.name == "Входящие ссылки" } }
        compose.onNodeWithTag("import-tags-action").performScrollTo().performClick()
        compose.onNodeWithTag("tag-picker-input").performScrollTo().performTextInput("Проверка импорта")
        compose.onNodeWithTag("tag-picker-input").performImeAction()
        compose.onNodeWithText("Готово").performClick()
        compose.onNodeWithText("Сохранить").performClick()
        compose.waitUntil(15000) { store.entries.value.count { it.url in links } == links.size }
        compose.onNodeWithText("Открыть").performClick()
        compose.onNodeWithText("Материал").assertExists()
        assertTrue(store.entries.value.filter { it.url in links }.all { "Проверка импорта" in it.tags })
        val collection = store.collections.value.single { it.name == "Входящие ссылки" }
        assertEquals(store.entries.value.filter { it.url in links }.map { it.id }.toSet(), store.memberIds(collection.id))
    }

    @Test fun catalogAllModesAndDetailReturn() {
        start()
        chooseLayout("Лента")
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        val count = store.entries.value.count { !it.collectionOnly }
        assertTrue(count >= SyntheticRecoveryLibrary.materialCount)
        compose.onNodeWithTag("catalog-count", useUnmergedTree = true).assertTextContains(count.toString(), substring = true)
        compose.onNodeWithText("Читать полностью").assertDoesNotExist()
        val first = store.entries.value.first { !it.collectionOnly && it.cover?.let(store::localFile) != null }
        compose.waitUntil(10000){compose.onAllNodesWithContentDescription(first.title).fetchSemanticsNodes().isNotEmpty()}
        settledImages()
        val card = compose.onNodeWithTag("material-${first.id}")
        val preview = compose.onNodeWithTag("material-preview-${first.id}", useUnmergedTree = true)
        val cardBounds = card.getUnclippedBoundsInRoot()
        val coverBounds = preview.getUnclippedBoundsInRoot()
        assertEquals(cardBounds.left, coverBounds.left)
        assertEquals(cardBounds.right, coverBounds.right)
        compose.onRoot().captureRoboImage("recovery-catalog-reference-home.png")
        compose.onNodeWithTag("catalog-layout-trigger").performClick()
        compose.onNodeWithText("В строку").performClick()
        compose.onNodeWithContentDescription("Вид каталога: В строку").assertIsDisplayed()
        val square = preview.getUnclippedBoundsInRoot()
        assertEquals(square.right - square.left, square.bottom - square.top)
        compose.onNodeWithTag("catalog-layout-trigger").performClick()
        compose.onNodeWithText("2 в ряд").performClick()
        settledImages();compose.onRoot().captureRoboImage("recovery-catalog-two-columns.png")
        chooseLayout("3 в ряд");compose.waitForIdle();settledImages();compose.onRoot().captureRoboImage("recovery-catalog-three-columns.png")
        chooseLayout("В строку");compose.waitForIdle();settledImages();compose.onRoot().captureRoboImage("recovery-catalog-rows.png")
        chooseLayout("2 в ряд")
        compose.onNodeWithTag("material-${first.id}").performClick()
        compose.onNodeWithText("Материал").assertExists()
        val caption = first.web?.optJSONArray("readerBlocks")?.objects().orEmpty().take(3)
            .firstOrNull { it.text("kind") == "IMAGE" }?.text("caption")
        val mediaDescription = caption?.takeIf { it.isNotBlank() } ?: first.title
        compose.waitUntil(10000) { compose.onAllNodesWithContentDescription(mediaDescription).fetchSemanticsNodes().isNotEmpty() }
        compose.onRoot().captureRoboImage("recovery-material-detail.png")
        compose.onNodeWithContentDescription("Назад").performClick();compose.onNodeWithTag("unified-catalog").assertExists()
        assertEquals(count, store.entries.value.count { !it.collectionOnly })
    }

    @Test fun catalogCoverIsMatchedInBothDirectionsAndKeepsTheVisibleRow() {
        start()
        chooseLayout("2 в ряд")
        val id = "sample-12"
        val card = compose.onNodeWithTag("material-$id")
        compose.onNodeWithTag("material-grid").performScrollToKey("sample-10")
        card.assertIsDisplayed()
        val entry = requireNotNull(LibraryStore.get(ApplicationProvider.getApplicationContext()).find(id))
        compose.waitUntil(10_000) {
            compose.onAllNodesWithContentDescription(entry.readerTitle).fetchSemanticsNodes().isNotEmpty()
        }
        val coverTag = "matched-cover-$id"
        compose.mainClock.autoAdvance = false
        try {
            card.performClick()
            compose.mainClock.advanceTimeBy(96)
            compose.onNodeWithContentDescription("Назад").assertExists()
            compose.onAllNodesWithTag(coverTag, useUnmergedTree = true).assertCountEquals(2)
            compose.mainClock.advanceTimeBy(400)
            compose.onNodeWithContentDescription("Назад").performClick()
            repeat(8) {
                compose.mainClock.advanceTimeByFrame()
                compose.waitForIdle()
            }
            compose.onAllNodesWithTag(coverTag, useUnmergedTree = true).assertCountEquals(2)
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.mainClock.advanceTimeBy(500)
        compose.onRoot().captureRoboImage("audit-after-detail-return.png")
        compose.waitUntil(5_000) { card.isDisplayed() }
        card.assertIsDisplayed()
    }

    @Test fun aCardWithoutAnImageStillOpensAndReturns() {
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        val id = store.saveSharedContent("Материал без фото", JSONArray())
        start()
        compose.onNodeWithTag("material-$id").performClick()
        compose.onNodeWithText("Материал без фото").assertIsDisplayed()
        compose.onNodeWithTag("matched-cover-$id", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("Назад").performClick()
        compose.onNodeWithTag("material-$id").assertIsDisplayed()
    }
    @Test fun liveSearchIgnoresCatalogFiltersAndOpensResult() {
        start()
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        val article = store.entries.value.first { it.url.contains(SYNTHETIC_READER_HOST) }
        selectAdditionalSource("Telegram")
        compose.onAllNodesWithContentDescription("Поиск в библиотеке")[0].performClick()
        compose.onNodeWithTag("library-search").performTextInput(SYNTHETIC_READER_QUERY)
        val hit = "search-hit-${article.id}"
        compose.waitUntil(10000) { compose.onAllNodesWithTag(hit).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Источник · $SYNTHETIC_READER_HOST", useUnmergedTree = true).assertExists()
        compose.onRoot().captureRoboImage("recovery-search-results.png")
        compose.onNodeWithTag(hit).performClick()
        compose.onNodeWithText(displayText(article.title)).assertIsDisplayed()
        compose.onNodeWithContentDescription("Назад").performClick()
        compose.onNodeWithTag("library-search").assertTextContains(SYNTHETIC_READER_QUERY)
        compose.waitUntil(10000) { compose.onAllNodesWithTag(hit).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Закрыть поиск").performClick()
        compose.onNodeWithTag("catalog-count", useUnmergedTree = true).assertTextEquals("2 материала")
    }

    @Test fun catalogResultsExposeQueryAndCancelLeavesPriorResults() {
        start()
        compose.onAllNodesWithContentDescription("Поиск в библиотеке")[0].performClick()
        compose.onNodeWithTag("library-search").performTextInput(SYNTHETIC_READER_QUERY)
        compose.waitUntil(10000) {
            compose.onAllNodesWithText("Показать в каталоге").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Показать в каталоге").performClick()
        compose.onNodeWithContentDescription("Фильтры").performClick()
        filterBodyItem("filter-scope").assertTextContains("«$SYNTHETIC_READER_QUERY»", substring = true)
        compose.onNodeWithContentDescription("Закрыть фильтры").performClick()
        compose.waitUntil(10000) { compose.onNodeWithTag("catalog-count", useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.Text].any { it.text == "1 материал" } }
        compose.onAllNodesWithContentDescription("Поиск в библиотеке")[0].performClick()
        compose.onNodeWithTag("library-search").performTextReplacement("несуществующийзапрос")
        compose.waitUntil(10000) { compose.onAllNodesWithText("Ничего не найдено").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Закрыть поиск").performClick()
        compose.onNodeWithContentDescription("Фильтры").performClick()
        filterBodyItem("filter-scope").assertTextContains("«$SYNTHETIC_READER_QUERY»", substring = true)
        compose.onNodeWithContentDescription("Закрыть фильтры").performClick()
    }

    @Test fun projectSearchOpensOrdinaryResultsAndRestoresProjectOnBack() {
        start()
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        val article = store.entries.value.first { it.url.contains(SYNTHETIC_READER_HOST) }
        val failed = store.saveUrl("https://example.com/failed-search-import")
        store.edit(failed) { it.put("state", "FAILED").put("title", "Необработанный карандаш") }

        compose.onNodeWithTag("catalog-mode-0").performClick()
        compose.onNodeWithTag("catalog-mode-project").performClick().assertIsSelected()
        compose.onNodeWithContentDescription("Поиск в библиотеке").performClick()
        val search = compose.onNodeWithTag("library-search")
        search.performTextInput("Необработанный карандаш")
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("search-hit-$failed").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Показать в каталоге").assertDoesNotExist()
        search.performTextReplacement(SYNTHETIC_READER_QUERY)
        val apply = compose.onNodeWithText("Показать в каталоге")
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Показать в каталоге").fetchSemanticsNodes().isNotEmpty() }
        apply.performClick()
        compose.onNodeWithTag("catalog-mode-0").assertIsSelected()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("material-${article.id}").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("project-material-$failed").assertDoesNotExist()
        compose.onNodeWithTag("catalog-mode-3").performClick().assertIsSelected()
        compose.onNodeWithTag("catalog-back-to-search").performClick()
        search.assertTextContains(SYNTHETIC_READER_QUERY)
        compose.onNodeWithContentDescription("Закрыть поиск").performClick()
        compose.onNodeWithTag("catalog-mode-project").assertIsSelected()
        compose.onNodeWithTag("project-material-$failed").assertExists()
        compose.onNodeWithContentDescription("Коллекции").performClick()
        compose.onNodeWithText("Избранное").performClick()
        compose.onNodeWithTag("catalog-mode-3").assertIsSelected()
    }

    @Test fun projectRefreshesTheSameReelWhenItsLocalVideoBecomesAvailable() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val store = LibraryStore.get(context)
        val url = "https://www.instagram.com/reel/ProjectReadyCase/"
        val id = store.saveLinks(listOf(url), topic = "Работа").single()
        val collection = store.createCollection("Восстановление", id)
        store.edit(id) {
            it.put("state", "PARTIAL").put("title", "Ролик для восстановления")
                .put("webPublication", JSONObject().put("description", "Подпись уже сохранена"))
        }
        val catalogPrefs = topicCatalogPreferences(context, store.projectId)
        catalogPrefs.edit().putBoolean("retryReel057", true).commit()
        compose.setContent { RecoveryApp() }
        compose.waitUntil(15_000) { compose.onAllNodesWithTag("unified-catalog").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("catalog-mode-project").performClick()
        val projectTag = "project-material-$id"
        compose.waitUntil(10_000) { compose.onAllNodesWithTag(projectTag).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Видео не загружено", useUnmergedTree = true).assertIsDisplayed()

        val file = context.cacheDir.resolve("available-project-reel.mp4").apply { writeBytes(byteArrayOf(5, 3, 2, 7)) }
        val digest = hash(file)
        file.copyTo(store.mediaRoot.resolve(digest), overwrite = true)
        store.attachFiles(id, listOf(JSONObject().put("id", "local-video").put("mimeType", "video/mp4")
            .put("role", "CONTENT").put("sha256", digest).put("byteSize", file.length())))
        compose.waitUntil(10_000) { compose.onAllNodesWithTag(projectTag).fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("Нет материалов для восстановления").assertIsDisplayed()
        compose.onNodeWithTag("catalog-mode-0").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("material-$id").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(url, store.find(id)?.url)
        assertEquals("Работа", store.find(id)?.topic)
        assertEquals(setOf(collection), store.collectionsFor(id))
    }

    @Test fun projectKeepsOrdinaryFiltersAndFavoritesOpensInTheOrdinaryCatalog() {
        start()
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        val article = store.entries.value.first { it.url.contains(SYNTHETIC_READER_HOST) }
        store.edit(article.id) { it.put("favorite", true) }
        val failed = store.saveUrl("https://example.com/project-filter-import")
        store.edit(failed) { it.put("state", "FAILED") }
        selectAdditionalSource("Telegram")
        compose.onNodeWithTag("catalog-mode-project").performClick()
        compose.onNodeWithTag("project-material-$failed").assertExists()
        compose.onNodeWithTag("catalog-mode-auto").performClick()
        compose.onNodeWithTag("catalog-source-Telegram").assertIsSelected()
        compose.onNodeWithTag("catalog-mode-project").performClick()
        compose.onNodeWithContentDescription("Коллекции").performClick()
        compose.onNodeWithText("Избранное").performClick()
        compose.onNodeWithTag("catalog-mode-auto").assertIsSelected()
        compose.onNodeWithTag("catalog-scope").assertTextEquals("Избранное")
        compose.onNodeWithTag("material-${article.id}").assertExists()
    }

    @Test fun projectSearchThenImportReturnsToTheOrdinaryCatalog() {
        start()
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        compose.onNodeWithTag("catalog-mode-0").performClick()
        compose.onNodeWithTag("catalog-mode-project").performClick()
        compose.onNodeWithContentDescription("Поиск в библиотеке").performClick()
        compose.onNodeWithTag("library-search").performTextInput(SYNTHETIC_READER_QUERY)
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Показать в каталоге").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Показать в каталоге").performClick()
        compose.onNodeWithContentDescription("Добавить").performClick()
        compose.onNodeWithTag("paste-link").performClick()
        val url = "https://offline.invalid/project-search-save"
        compose.onNodeWithTag("import-url").performTextReplacement(url)
        compose.onNodeWithText("Сохранить").performClick()
        compose.waitUntil(10_000) { store.entries.value.any { it.url == url } }
        compose.onNodeWithTag("catalog-mode-0").assertIsSelected()
        compose.onNodeWithTag("catalog-back-to-search").assertDoesNotExist()
    }

    @Test fun favoriteIsReachableFromCollectionsAfterMarking() {
        start()
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        val entry = store.entries.value.first { !it.collectionOnly }
        if (entry.favorite) store.edit(entry.id) { it.put("favorite", false) }
        compose.onNodeWithTag("material-${entry.id}").performClick()
        compose.onNodeWithContentDescription("Действия с материалом").performClick()
        compose.onNodeWithText("В избранное").performClick()
        compose.waitUntil(10000) { store.find(entry.id)?.favorite == true }
        compose.onNodeWithContentDescription("Назад").performClick()
        compose.onNodeWithContentDescription("Коллекции").performClick()
        compose.onNodeWithText("Избранное").performClick()
        compose.onNodeWithTag("catalog-scope").assertTextEquals("Избранное")
        compose.onNodeWithContentDescription("Фильтры").performClick()
        filterBodyItem("filter-scope").assertTextContains("Избранное", substring = true)
        compose.onNodeWithContentDescription("Закрыть фильтры").performClick()
        compose.onNodeWithTag("material-${entry.id}").assertIsDisplayed()
    }

    @Test fun serviceTagsAreRecoverableAndSearchableWithoutChangingOriginals() {
        val entry = LibraryEntry(JSONObject().put("id", "service").put("sourceUrl", "https://news.example/post")
            .put("tags", JSONArray(listOf("fyp", "Промпты", "Мой тег")))
            .put("recoveryAutoTags", JSONArray(listOf("news.example", "Reels"))))
        var selected = emptyList<String>()
        compose.setContent { RecoveryTheme {
            TagFilterSheet(listOf(entry), emptyList(), {}, { selected = it })
        } }
        compose.onNodeWithText("Мой тег").assertIsDisplayed()
        compose.onNodeWithText("news.example").assertDoesNotExist()
        compose.onNodeWithText("fyp").assertDoesNotExist()
        compose.onNodeWithText("Служебные · 3").performScrollTo()
        compose.onRoot().captureRoboImage("recovery-tags-service.png")
        compose.onNodeWithText("Служебные · 3").performClick()
        compose.onNodeWithText("Reels").assertIsDisplayed()
        compose.onNodeWithText("Служебные · 3").performClick()
        compose.onNodeWithContentDescription("Найти тег").performTextInput("news")
        compose.onNodeWithText("news.example").performClick()
        compose.onNodeWithText("Применить").performClick()
        assertEquals(listOf("news.example"), selected)
        assertEquals(5, entry.tags.size)
    }

    @Test fun tagFiltersAndCountsCannotLeakBetweenLibraryProfiles() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val projects = LibraryProjectSettings(context)
        val work = projects.create("Рабочая медиатека")
        val home = LibraryStore.get(context)
        val remote = LibraryStore.get(context, work.id)

        fun add(store: LibraryStore, id: String, tag: String) {
            store.upsert(LibraryEntry(JSONObject().put("id", id).put("state", "READY").put("title", id)
                .put("originalText", "Нейтральный локальный пример").put("tags", JSONArray(listOf(tag)))))
        }
        add(home, "home-one", "Домашняя метка")
        add(home, "home-two", "Домашняя метка")
        add(remote, "work-one", "Рабочая метка")
        compose.setContent { RecoveryApp() }

        fun waitForMaterial(id: String) {
            compose.waitUntil(10_000) { compose.onAllNodesWithTag("material-$id").fetchSemanticsNodes().isNotEmpty() }
        }

        fun openTags() {
            compose.onNodeWithContentDescription("Фильтры").performClick()
            compose.onNodeWithTag("filter-tab-Tags").performClick()
        }

        waitForMaterial("home-one")
        openTags()
        awaitFilterPreview(2)
        filterBodyItem("filter-tag-Домашняя метка").performClick().assertIsSelected()
        compose.onNodeWithTag("filter-tag-Рабочая метка").assertDoesNotExist()
        compose.onNodeWithTag("apply-material-filters").performClick()
        openSettings()
        compose.onNodeWithText(work.name).performClick()
        waitForMaterial("work-one")
        openTags()
        awaitFilterPreview(1)
        compose.onNodeWithTag("filter-tag-Домашняя метка").assertDoesNotExist()
        filterBodyItem("filter-tag-Рабочая метка").assertIsNotSelected().performClick().assertIsSelected()
        compose.onNodeWithTag("apply-material-filters").performClick()
        openSettings()
        compose.onNodeWithText("Дом").performClick()
        waitForMaterial("home-one")
        openTags()
        awaitFilterPreview(2)
        filterBodyItem("filter-tag-Домашняя метка").assertIsDisplayed()
        compose.onNodeWithTag("filter-tag-Рабочая метка").assertDoesNotExist()
    }

    @Test fun sourceFilterSurvivesDetailAndTagsSheetOpens() {
        start()
        selectAdditionalSource("Telegram")
        val store=LibraryStore.get(ApplicationProvider.getApplicationContext());val e=store.entries.value.first{it.source=="Telegram"}
        compose.onNodeWithTag("material-${e.id}").performClick();compose.onNodeWithContentDescription("Назад").performClick()
        compose.onNodeWithTag("catalog-count", useUnmergedTree = true).assertTextEquals("2 материала")
        compose.onNodeWithTag("material-filters").assertDoesNotExist()
        compose.onNodeWithTag("active-filter-count", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Фильтры").performClick()
        compose.onNodeWithTag("material-filters").captureRoboImage("recovery-filters-open.png")
        compose.onNodeWithTag("filter-tab-Tags").performClick()
        filterBodyItem("filter-tag-search").performTextInput("Пример")
        awaitFilterPreview(2)
        filterBodyItem("filter-tag-Пример").performClick().assertIsSelected()
        compose.onNodeWithTag("material-filters").captureRoboImage("recovery-tags-filter.png")
        compose.onNodeWithTag("filter-tab-Format").performClick()
        filterBodyItem("filter-other-formats").performClick()
        filterBodyItem("filter-format-Видео").performClick().assertIsOn()
        awaitFilterPreview(0)
        compose.onNodeWithContentDescription("Закрыть фильтры").performClick()
        compose.onNodeWithTag("material-filters").assertDoesNotExist()
        compose.onNodeWithTag("catalog-count", useUnmergedTree = true).assertTextEquals("2 материала")
        compose.onNodeWithContentDescription("Фильтры").performClick()
        awaitFilterPreview(2)
        filterBodyItem("filter-other-formats").performClick()
        filterBodyItem("filter-format-Видео").performClick().assertIsOn()
        compose.onNodeWithTag("apply-material-filters").performClick()
        compose.onNodeWithTag("catalog-count", useUnmergedTree = true).assertTextEquals("0 материалов")
    }
}
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk=[35],qualifiers="w320dp-h569dp-xhdpi")
class RecoveryLargeFontTest {
    @get:Rule val compose=createComposeRule()
    @Test fun libraryAndBottomNavigationStayCenteredAtPhoneWidth() {
        val scale = mutableStateOf(1f)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(2f, scale.value)) { RecoveryApp() }
        }
        compose.waitUntil(15000) { compose.onAllNodesWithTag("catalog-topics-and-sources").fetchSemanticsNodes().isNotEmpty() }
        for (fontScale in listOf(1f, 2f)) {
            compose.runOnIdle { scale.value = fontScale }
            compose.onNodeWithTag("catalog-layout-trigger").assertIsDisplayed().assertHeightIsEqualTo(48.dp)
            compose.onNodeWithTag("catalog-filter").assertIsDisplayed().assertHeightIsEqualTo(48.dp)
            val viewport = compose.onRoot().getUnclippedBoundsInRoot()
            for (tag in listOf("catalog-topics-and-sources", "catalog-controls", "bottom-navigation")) {
                val bounds = compose.onNodeWithTag(tag, useUnmergedTree = true).getUnclippedBoundsInRoot()
                assertTrue("$tag remains within the screen", bounds.left >= viewport.left && bounds.right <= viewport.right)
                assertTrue("$tag is horizontally centered",
                    kotlin.math.abs((bounds.left - viewport.left).value - (viewport.right - bounds.right).value) <= 1f)
            }
            val label = compose.onNodeWithText("Библиотека", useUnmergedTree = true)
            val layouts = mutableListOf<TextLayoutResult>()
            label.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            assertTrue((0 until layouts.single().lineCount).none(layouts.single()::isLineEllipsized))
            compose.onRoot().captureRoboImage("recovery-centered-${fontScale.toInt()}.png")
        }
        val layouts = compose.onNodeWithTag("catalog-layout-trigger").assertIsDisplayed()
        layouts.performClick()
        compose.onNodeWithText("При крупном шрифте материалы показаны в один столбец.").assertIsDisplayed()
        compose.onNodeWithText("3 в ряд").performScrollTo().performClick()
        layouts.assertContentDescriptionEquals("Вид каталога: один столбец при крупном шрифте")
        layouts.performClick()
        compose.onNodeWithText("3 в ряд").performScrollTo().assertIsSelected()
        compose.onNodeWithContentDescription("Закрыть вид каталога").performClick()
        compose.runOnIdle { scale.value = 1f }
        layouts.assertContentDescriptionEquals("Вид каталога: 3 в ряд")
    }

    @Test fun primaryScreensKeepTheirContentInsideHorizontalPhoneBounds() {
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        SyntheticRecoveryLibrary.seed(store)
        val first = store.entries.value.first { !it.collectionOnly }
        compose.setContent { RecoveryApp() }
        compose.waitUntil(15000) { compose.onAllNodesWithTag("material-grid").fetchSemanticsNodes().isNotEmpty() }
        val viewport = compose.onRoot().getUnclippedBoundsInRoot()
        fun checkCentered(tag: String) {
            val bounds = compose.onNodeWithTag(tag, useUnmergedTree = true).getUnclippedBoundsInRoot()
            assertTrue("$tag remains within the screen", bounds.left >= viewport.left && bounds.right <= viewport.right)
            assertTrue("$tag is horizontally centered",
                kotlin.math.abs((bounds.left - viewport.left).value - (viewport.right - bounds.right).value) <= 1f)
        }
        compose.onNodeWithContentDescription("Фильтры").performClick()
        checkCentered("material-filters")
        compose.onNodeWithContentDescription("Закрыть фильтры").performClick()
        compose.onNodeWithTag("material-grid").performScrollToKey(first.id)
        compose.onNodeWithTag("material-${first.id}").performClick()
        checkCentered("post-reader-${first.id}")
        androidx.test.espresso.Espresso.pressBack()
        compose.onNodeWithContentDescription("Коллекции").performClick()
        checkCentered("collection-board")
        compose.onNodeWithContentDescription("AI").performClick()
        checkCentered("ai-center")
        compose.onNodeWithContentDescription("Поиск в библиотеке").performClick()
        checkCentered("library-search-screen")
    }

    @Test fun topicCaptionStaysWithinItsCoverAt200Percent() {
        val name = "Бизнес и финансы"
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(2f, 2f)) {
                Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) {
                    IllustratedTopicCard(name, TopicCoverPreset.Finance, true,
                        Modifier.width(110.dp).height(144.dp), compact = true)
                }
            }
        }
        val caption = compose.onNodeWithText(name)
        val art = compose.onNodeWithTag("topic-cover-Finance", useUnmergedTree = true)
        val captionBounds = caption.getUnclippedBoundsInRoot()
        val artBounds = art.getUnclippedBoundsInRoot()
        val layouts = mutableListOf<TextLayoutResult>()
        caption.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertTrue(captionBounds.bottom <= artBounds.bottom && captionBounds.top > artBounds.top)
        assertTrue((0 until layouts.single().lineCount).none(layouts.single()::isLineEllipsized))
        compose.onNodeWithTag("topic-selected-mark", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun compactViewportShowsFirstTitleBeforeScrollingWithSystemBarSpace() {
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        SyntheticRecoveryLibrary.seed(store)
        compose.setContent {
            Box(Modifier.fillMaxSize().padding(top = 28.dp, bottom = 48.dp)) { RecoveryApp() }
        }
        val first = store.entries.value.first { !it.collectionOnly }
        val title = compose.onNodeWithTag("title-${first.id}", useUnmergedTree = true)
        compose.waitUntil(15000) {
            compose.onAllNodesWithTag("title-${first.id}", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("material-grid").performScrollToKey(first.id)
        val bounds = title.fetchSemanticsNode()
        assertTrue("Title must fit fully before the bottom bar", bounds.boundsInRoot.height >= bounds.size.height - 1)
        val nav = compose.onNodeWithTag("bottom-navigation", useUnmergedTree = true).fetchSemanticsNode()
        assertTrue(bounds.boundsInRoot.bottom <= nav.boundsInRoot.top)
        if (first.cover?.let(store::localFile) != null) {
            compose.waitUntil(10000) { compose.onAllNodesWithContentDescription(first.title).fetchSemanticsNodes().isNotEmpty() }
        }
        compose.onRoot().captureRoboImage("recovery-compact-first-screen.png")
    }

    @Test fun readerPreservesCodeLinesAndOffersHorizontalScroll() {
        val code = "fun example() {\n    " + "veryLongIdentifier".repeat(8) + "\n}"
        val block = JSONObject().put("kind", "CODE").put("runs", JSONArray().put(JSONObject().put("text", code)))
        compose.setContent { ReaderText(block) }
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(code, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action -> action(layouts) }
        assertEquals(3, layouts.single().lineCount)
        compose.onNode(hasScrollAction()).assertExists()
    }

    @Test fun compactViewport200PercentCanScrollToPosts() {
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        SyntheticRecoveryLibrary.seed(store)
        compose.setContent { CompositionLocalProvider(LocalDensity provides Density(2f,2f)){RecoveryApp()} }
        compose.waitUntil(15000){compose.onAllNodesWithTag("material-grid").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithTag("material-grid").performScrollToIndex(2)
        val first=store.entries.value.first { !it.collectionOnly };compose.onNodeWithTag("material-${first.id}").assertIsDisplayed()
        for (entry in store.entries.value.filterNot { it.collectionOnly }.take(2).filter { it.cover != null }) {
            compose.waitUntil(10000) { compose.onAllNodesWithContentDescription(entry.title).fetchSemanticsNodes().isNotEmpty() }
        }
        compose.onRoot().captureRoboImage("recovery-small-font200-posts.png")
    }
}
