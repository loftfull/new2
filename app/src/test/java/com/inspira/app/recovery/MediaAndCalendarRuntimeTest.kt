package com.inspira.app.recovery

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.unit.dp
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Instant
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "ru-rRU-w320dp-h569dp-xhdpi")
class MediaAndCalendarRuntimeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun dateSheetShowsSelectedDayAndKeepsApplyVisible() {
        val day = Instant.parse("2026-12-11T00:00:00Z").toEpochMilli()
        var result: Pair<Long?, Long?>? = null
        compose.setContent { DateRangeSheet(day, day, {}, { start, end -> result = start to end }) }
        compose.onNodeWithText("Период сохранения").assertIsDisplayed()
        compose.onNodeWithText("Применить").assertIsDisplayed().assertIsEnabled()
        compose.onNodeWithContentDescription("Ввести даты").assertIsDisplayed()
        val sunday = compose.onNodeWithContentDescription("13 декабря 2026").assertIsDisplayed()
        check(sunday.fetchSemanticsNode().boundsInRoot.right <= 640f)
        compose.onNodeWithText("Начальная дата - Конечная дата").assertDoesNotExist()
        compose.onNodeWithText("Период сохранения").onParent().onParent().onParent()
            .captureRoboImage("recovery-date-range.png")
        compose.onNodeWithText("Применить").performClick()
        compose.runOnIdle { assertEquals(day to day, result) }
    }

    @Test fun calendarCanSelectRangeAcrossMonths() {
        val day = Instant.parse("2026-12-27T00:00:00Z").toEpochMilli()
        val next = Instant.parse("2027-01-03T00:00:00Z").toEpochMilli()
        var result: Pair<Long?, Long?>? = null
        compose.setContent { DateRangeSheet(day, day, {}, { start, end -> result = start to end }) }
        compose.onNodeWithContentDescription("Следующий месяц").performClick()
        compose.onNodeWithContentDescription("3 января 2027").assertIsDisplayed().performClick()
        compose.onNodeWithText("Применить").performClick()
        compose.runOnIdle { assertEquals(day to next, result) }
    }

    @Test fun calendarPresetIsADraftUntilApplied() {
        val today = LocalDate.now()
        val original = CalendarPreset.Yesterday.range(today)
        var result: Pair<Long?, Long?>? = null
        compose.setContent { DateRangeSheet(original.first, original.second, {}, { start, end -> result = start to end }) }
        compose.onNodeWithText("7 дней").assertIsDisplayed().performClick().assertIsSelected()
        compose.runOnIdle { assertEquals(null, result) }
        compose.onNodeWithText("Применить").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(CalendarPreset.Week.range(today), result) }
        assertEquals(6L * 86_400_000L, CalendarPreset.Week.range(today).let { (first, last) -> last - first })
    }

    @Test fun croppingUsesAFrameAndToolbarExpands() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val file = File.createTempFile("crop-frame", ".png", context.cacheDir)
        try {
            val bitmap = Bitmap.createBitmap(320, 420, Bitmap.Config.ARGB_8888)
            Canvas(bitmap).drawColor(Color.rgb(56, 121, 143))
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
            var applied: ImageEdit? = null
            compose.setContent { EditImageSheet(file, false, onDismiss = {}, onApply = { applied = it }) }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("photo-crop-frame").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithContentDescription("Повернуть на 90 градусов").assertIsDisplayed().performClick()
            val frame = compose.onNodeWithTag("photo-crop-frame")
            frame.performTouchInput {
                val left = center.x - minOf(width.toFloat(), height * 420f / 320f) / 2f
                swipe(Offset(left + 3f, center.y), Offset(left + 75f, center.y))
            }
            frame.assertIsDisplayed()
            compose.onNodeWithText("Редактировать фото").onParent().onParent().onParent()
                .captureRoboImage("recovery-photo-crop.png")
            compose.onNodeWithContentDescription("Яркость, контраст и цвет").performClick()
            compose.onNodeWithContentDescription("Яркость").assertIsDisplayed()
            compose.onNodeWithText("Редактировать фото").onParent().onParent().onParent()
                .captureRoboImage("recovery-photo-adjustments.png")
            compose.onNodeWithText("Сохранить изменения").assertIsDisplayed().performClick()
            compose.runOnIdle {
                val edit = requireNotNull(applied)
                assertEquals(1, edit.turns)
                check(edit.bottom > 0f)
            }
        } finally {
            file.delete()
        }
    }

    @Test fun tagsCanBeRenamedDeletedAndSaved() {
        val material = LibraryEntry(org.json.JSONObject().put("id", "demo")
            .put("tags", org.json.JSONArray(listOf("Путешествия", "Путешествия", "Маршрут"))))
        var saved: List<String>? = null
        compose.setContent { MaterialTagSheet(material, false, {}) { saved = it } }
        compose.onNodeWithContentDescription("Удалить тег Маршрут").performClick()
        compose.onNodeWithContentDescription("Изменить тег Путешествия").performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("Поездки")
        compose.onNodeWithText("Сохранить теги").performClick()
        compose.runOnIdle { assertEquals(listOf("Поездки"), saved) }
    }

    @Test fun visualCropMapsBackToSourceForAllRotationsAndMirrors() {
        val frame = Rect(.13f, .22f, .71f, .82f)
        for (rotation in 0..3) for (mirror in listOf(false, true)) {
            val edit = ImageEdit(turns = rotation, mirror = mirror).withDisplayFrame(frame)
            val output = edit.displayFrame()
            assertEquals(frame.left, output.left, .0001f)
            assertEquals(frame.top, output.top, .0001f)
            assertEquals(frame.right, output.right, .0001f)
            assertEquals(frame.bottom, output.bottom, .0001f)
        }
    }

    @Test fun unavailableFullscreenAttachmentHasAnExplicitReturnAction() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        LibraryStore(context).use { store ->
            val video = org.json.JSONObject().put("id", "missing-video").put("mimeType", "video/mp4")
                .put("role", "CONTENT").put("sha256", "4".repeat(64))
            val material = LibraryEntry(org.json.JSONObject().put("id", "missing-asset").put("title", "Видео")
                .put("attachments", org.json.JSONArray().put(video)))
            var dismissed = false
            compose.setContent { RecoveryTheme {
                FullMedia(material, store, "missing-video", { dismissed = true }, { _, _ -> })
            } }
            compose.onNodeWithText("Медиафайл недоступен").assertIsDisplayed()
            compose.onNodeWithText("Вернуться").assertIsDisplayed().performClick()
            compose.runOnIdle { assertTrue(dismissed) }
        }
    }

    @Test fun readerOffersNoLocalActionsForMissingDocumentsAndEmbeddedVideo() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        LibraryStore(context).use { store ->
            val document = org.json.JSONObject().put("id", "missing-pdf").put("mimeType", "application/pdf")
                .put("displayName", "Недоступный документ.pdf").put("role", "CONTENT").put("sha256", "5".repeat(64))
            val video = org.json.JSONObject().put("id", "empty-clip").put("mimeType", "video/mp4")
                .put("role", "CONTENT").put("sha256", "7".repeat(64))
            val empty = store.mediaRoot.resolve(video.text("sha256"))
            empty.writeBytes(byteArrayOf())
            val web = org.json.JSONObject().put("readableText", "Текст статьи")
                .put("readerBlocks", org.json.JSONArray().put(org.json.JSONObject().put("kind", "VIDEO")
                    .put("attachmentId", "empty-clip").put("videoOriginUrl", "https://example.org/clip.mp4")))
            val entry = LibraryEntry(org.json.JSONObject().put("id", "reader-missing-media").put("title", "Статья с вложениями")
                .put("sourceUrl", "https://example.org/article").put("webPublication", web)
                .put("attachments", org.json.JSONArray().put(document).put(video)))
            try {
                compose.setContent { RecoveryTheme {
                    RecoveryDetail(listOf(entry), entry.id, store, {}, {}, {}, {}, {}, {}, {})
                } }
                val reader = compose.onNodeWithTag("post-reader-${entry.id}")
                reader.performScrollToNode(hasText("Файл недоступен на устройстве"))
                compose.onNodeWithContentDescription("Открыть файл").assertDoesNotExist()
                reader.performScrollToNode(hasText("Видео не загружено"))
                compose.onNodeWithText("Смотреть в источнике").assertHasClickAction()
                compose.onNodeWithText("Воспроизвести сохранённое видео").assertDoesNotExist()
                compose.onRoot().captureRoboImage("recovery-reader-missing-media.png")
            } finally { empty.delete() }
        }
    }

    @Test fun importDefaultsNeverOfferAutomaticTopicWhenLocalRulesAreDisabled() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val project = "0627ec48-7ed9-4470-9dbb-743c7a21289b"
        val settings = ImportPreferences(context, project)
        settings.save(ImportPolicy(classifyLocally = false))
        compose.setContent { RecoveryTheme {
            ImportSettingsSheet(project, listOf("Бизнес", "Наука"), emptyList()) {}
        } }
        compose.onNodeWithText("Входящие").assertExists()
        compose.onNodeWithText("Тема по умолчанию").performScrollTo().performClick()
        compose.onNodeWithText("Автоматически").assertDoesNotExist()
        val search = compose.onNodeWithContentDescription("Поиск темы")
        search.performTextInput("Наука")
        compose.onNodeWithText("Бизнес").assertDoesNotExist()
        compose.onNode(hasText("Наука") and !hasSetTextAction()).performScrollTo().performClick()
        compose.onNodeWithText("Импорт материалов").assertIsDisplayed()
        assertEquals("Наука", settings.read().defaultTopic)
        assertTrue(!settings.read().classifyLocally)
        compose.onRoot().captureRoboImage("recovery-import-preferences.png")
    }

    @Test fun fullscreenToolbarSavesSharesScansAndChangesBackground() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val store = LibraryStore.get(context)
        val digest = "f".repeat(64)
        val file = store.mediaRoot.resolve(digest)
        val bitmap = Bitmap.createBitmap(320, 420, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.rgb(82, 133, 158))
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        val asset = org.json.JSONObject().put("id", "photo").put("sha256", digest)
            .put("mimeType", "image/png").put("role", "CONTENT").put("width", 320).put("height", 420)
        val entry = LibraryEntry(org.json.JSONObject().put("id", "post1").put("title", "Слайд")
            .put("attachments", org.json.JSONArray(listOf(asset))))
        val actions = mutableListOf<String>()
        try {
            compose.setContent {
                FullMedia(entry, store, "photo", {}, { _, _ -> },
                    onSave = { actions += "save:${it.text("id")}" },
                    onShare = { actions += "share:${it.text("id")}" },
                    onScan = { actions += "scan:${it.text("id")}" })
            }
            compose.onNodeWithText("По теме").assertDoesNotExist()
            compose.onNodeWithText("Скачать фото").assertDoesNotExist()
            compose.onNodeWithContentDescription("Закрыть").assertDoesNotExist()
            compose.onNodeWithTag("fullscreen-media").performTouchInput { click(center) }
            compose.mainClock.advanceTimeBy(350)
            compose.onNodeWithContentDescription("Закрыть").assertIsDisplayed()
            val edit = compose.onNodeWithContentDescription("Редактировать фото")
            val scan = compose.onNodeWithContentDescription("Сканировать фото")
            val download = compose.onNodeWithContentDescription("Скачать фото")
            assertEquals(edit.fetchSemanticsNode().boundsInRoot.top, download.fetchSemanticsNode().boundsInRoot.top)
            assertEquals(edit.fetchSemanticsNode().boundsInRoot.top, scan.fetchSemanticsNode().boundsInRoot.top)
            download.performClick()
            compose.onNodeWithContentDescription("Поделиться фото").performClick()
            scan.performClick()
            compose.onNodeWithContentDescription("Фон просмотра").performClick()
            compose.onNodeWithText("Графит").performClick()
            compose.waitForIdle()
            compose.onNodeWithTag("fullscreen-media").captureRoboImage("recovery-fullscreen-photo.png")
            compose.runOnIdle {
                assertEquals(listOf("save:photo", "share:photo", "scan:photo"), actions)
                assertEquals("Gray", context.getSharedPreferences("fullscreen", 0).getString("photoBackground", null))
            }
        } finally { file.delete() }
    }

    @Test fun zoomedPhotoKeepsNavigationOnTheCurrentSlideUntilReset() {
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        val assets = (1..2).map { number ->
            val digest = number.toString().repeat(64)
            val bitmap = Bitmap.createBitmap(1600, 2000, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(if (number == 1) Color.BLUE else Color.RED)
            store.mediaRoot.resolve(digest).outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            bitmap.recycle()
            org.json.JSONObject().put("id", "slide-$number").put("sha256", digest)
                .put("mimeType", "image/jpeg").put("role", "CONTENT")
        }
        val entry = LibraryEntry(org.json.JSONObject().put("id", "zoom-example").put("title", "Крупное фото")
            .put("attachments", org.json.JSONArray(assets)))
        var next = 0
        try {
            compose.setContent { FullMedia(entry, store, "slide-1", {}, { _, _ -> }, onNextMaterial = { next++ }) }
            compose.waitUntil(10_000) { compose.onAllNodesWithTag("fullscreen-photo").fetchSemanticsNodes().isNotEmpty() }
            val viewer = compose.onNodeWithTag("fullscreen-media")
            fun photo(status: String) = hasTestTag("fullscreen-photo") and
                SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, status)
            val fit = photo("По размеру экрана")
            val zoomed = photo("Увеличено")
            viewer.performTouchInput { click(center) }
            compose.mainClock.advanceTimeBy(500)
            compose.onNodeWithText("1 / 2").assertIsDisplayed()
            compose.onNode(fit).performTouchInput { doubleClick(center) }
            compose.mainClock.advanceTimeBy(1000)
            compose.onNode(zoomed).assertExists()
            repeat(2) { viewer.performTouchInput { swipeLeft(centerX * 1.6f, centerX * .4f) } }
            viewer.performTouchInput { swipeUp(centerY * 1.45f, centerY * .5f) }
            compose.onNodeWithText("1 / 2").assertIsDisplayed()
            compose.runOnIdle { assertEquals(0, next) }
            compose.onNode(zoomed).performTouchInput { doubleClick(center) }
            compose.mainClock.advanceTimeBy(1000)
            compose.onNode(fit).assertExists()
            viewer.performTouchInput { swipeUp(centerY * 1.45f, centerY * .5f) }
            compose.runOnIdle { assertEquals(1, next) }
            viewer.performTouchInput { swipeLeft() }
            compose.onNodeWithText("2 / 2").assertIsDisplayed()
            compose.waitUntil(10_000) { compose.onAllNodes(fit).fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(fit).performTouchInput {
                pinch(center - Offset(40f, 0f), center - Offset(160f, 0f),
                    center + Offset(40f, 0f), center + Offset(160f, 0f))
            }
            compose.mainClock.advanceTimeBy(1000)
            compose.onNode(zoomed).assertExists()
            viewer.performTouchInput { swipeUp(centerY * 1.45f, centerY * .5f) }
            compose.runOnIdle { assertEquals(1, next) }
        } finally {
            assets.forEach { store.localFile(it)?.delete() }
        }
    }

    @Test fun ocrTextCanBeEditedAndSaved() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val file = File.createTempFile("ocr-comparison", ".png", context.cacheDir)
        val bitmap = Bitmap.createBitmap(320, 420, Bitmap.Config.ARGB_8888)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        var saved: String? = null
        compose.setContent { OcrResultSheet("Распознанная строка", "", false, {}, { saved = it }, sourceImage = file) }
        compose.onNodeWithContentDescription("Фото для проверки распознавания").assertDoesNotExist()
        compose.onNodeWithText("Сверить с фото").performClick()
        compose.onNodeWithContentDescription("Фото для проверки распознавания").assertIsDisplayed()
        compose.onNodeWithText("Распознанная строка").assertIsDisplayed()
        compose.onNodeWithContentDescription("Изменить").performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("Исправленный абзац")
        compose.onNodeWithContentDescription("Сохранить").performClick()
        compose.runOnIdle { assertEquals("Исправленный абзац", saved) }
        compose.onNodeWithText("Исправленный абзац").assertIsDisplayed()
        compose.onNodeWithText("Сверить с фото").performClick()
        compose.onNodeWithContentDescription("Фото для проверки распознавания").assertDoesNotExist()
        file.delete()
    }
    @Test fun readerUsesInstagramPostProportions() {
        val photo = LibraryEntry(org.json.JSONObject())
        val reel = LibraryEntry(org.json.JSONObject().put("sourceUrl", "https://www.instagram.com/reel/Test/"))
        val asset = org.json.JSONObject().put("width", 1080).put("height", 1350).put("mimeType", "image/png")
        assertEquals(400f.dp, detailMediaHeight(320.dp, 720, photo, asset))
        asset.put("height", 1440)
        assertEquals(400f.dp, detailMediaHeight(320.dp, 720, photo, asset))
        assertEquals(400f.dp, detailMediaHeight(320.dp, 240, reel, asset))
        asset.put("mimeType", "video/mp4")
        assertEquals((320f * 16f / 9f).dp, detailMediaHeight(320.dp, 720, reel, asset))
    }

    @Test fun onlyAvailableOverflowCanBePannedAndZoomCanFitOriginal() {
        val frame = Size(200f, 250f)
        val geometry = ImageFramingGeometry(frame, Size(400f, 200f))
        val fit = geometry.adjust(ImageFraming(), Offset(100f, 125f), Offset.Zero, .01f)
        assertEquals(Size(200f, 100f), geometry.drawSize(fit))
        assertEquals(0f, fit.y)
        val zoom = geometry.adjust(fit, Offset(100f, 125f), Offset(2000f, -2000f), 15f)
        assertEquals(1f, zoom.x)
        assertEquals(-1f, zoom.y)
        val updatedSize = geometry.drawSize(zoom)
        val boundary = geometry.drawOrigin(zoom, updatedSize)
        assertEquals(0f, boundary.x)
        assertEquals(frame.height, boundary.y + updatedSize.height)
    }

    @Test fun pressHoldPinchAndDragSavesOnlySelectedSlideFraming() {
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        val assets = (1..2).map { ordinal ->
            val file = File.createTempFile("framing", ".png")
            val bitmap = Bitmap.createBitmap(240, 320, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(if (ordinal == 1) Color.GREEN else Color.MAGENTA)
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
            val digest = hash(file)
            file.copyTo(store.mediaRoot.resolve(digest), overwrite = true)
            val bytes = file.length()
            file.delete()
            org.json.JSONObject().put("id", "framing-$ordinal").put("sha256", digest)
                .put("mimeType", "image/png").put("role", "CONTENT")
                .put("byteSize", bytes).put("width", 240).put("height", 320)
        }
        val id = store.saveSharedContent("Проверка ракурса", org.json.JSONArray(assets))
        val selected = assets.last()
        val other = assets.first()
        val all = store.entries
        try {
            compose.setContent {
                val entries = all.collectAsState().value.filter { it.id == id }
                if (entries.isNotEmpty()) RecoveryDetail(entries, id, store, {}, {}, {}, {}, {}, {}, {},
                    initialMediaAttachment = selected.text("id"))
            }
            compose.onNodeWithText("2 / 2").assertIsDisplayed()
            compose.onNodeWithTag("inline-media-$id").performTouchInput { longClick(center) }
            compose.onNodeWithText("Ракурс изображения").assertIsDisplayed()
            val frame = compose.onNodeWithTag("image-framing-viewport")
            compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Рамка кадрирования").fetchSemanticsNodes().isNotEmpty() }
            frame.performTouchInput {
                pinch(center - Offset(35f, 0f), center - Offset(130f, 0f),
                    center + Offset(35f, 0f), center + Offset(130f, 0f))
            }
            frame.performTouchInput { swipeUp(centerY * 1.5f, centerY * .5f) }
            compose.onNodeWithText("Сохранить ракурс").performClick()
            compose.waitUntil(10_000) { store.find(id)?.imageFraming(selected) != null }
            val framing = checkNotNull(store.find(id)?.imageFraming(selected))
            assertTrue(framing.scale > 1f)
            assertTrue(framing.y < 0f)
            assertNull(store.find(id)?.imageFraming(other))
            assertEquals(selected.text("sha256"), hash(checkNotNull(store.localFile(selected))))
            store.setImageFraming(id, selected, null)
            assertNull(store.find(id)?.imageFraming(selected))
        } finally {
            store.setDeleted(id, true)
            assets.forEach { store.localFile(it)?.delete() }
        }
    }

    @Test fun sourceSheetCopiesUrlAndOffersOpeningAndSharing() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val store = LibraryStore.get(context)
        val url = "https://example.org/source-options?reference=${"detail-".repeat(40)}"
        val entry = LibraryEntry(org.json.JSONObject().put("id", "source-test").put("sourceUrl", url).put("title", "Статья"))
        compose.setContent { RecoveryDetail(listOf(entry), entry.id, store, {}, {}, {}, {}, {}, {}, {}) }
        compose.onNodeWithText("Источник").performClick()
        compose.onNodeWithContentDescription("Закрыть окно «Источник»").assertIsDisplayed()
        compose.onNodeWithText(url).assertIsDisplayed()
        compose.onNodeWithText("Открыть").assertIsDisplayed()
        compose.onNodeWithText("Поделиться").assertIsDisplayed()
        compose.onNodeWithText("Скопировать").performClick()
        compose.runOnIdle {
            val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
            assertEquals(url, clipboard.primaryClip?.getItemAt(0)?.text?.toString())
        }
    }

    @Test fun contextActionsUseTheSameSheetAndDeletionStillNeedsConfirmation() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val store = LibraryStore.get(context)
        val entry = LibraryEntry(org.json.JSONObject().put("id", "context-actions-test")
            .put("sourceUrl", "https://example.org/context-actions").put("title", "Статья"))
        var deleted: String? = null
        compose.setContent {
            RecoveryDetail(listOf(entry), entry.id, store, onBack = {}, onEdit = {}, onCollection = {},
                onDelete = { deleted = it }, onRetry = {}, onSave = {}, onSend = {})
        }

        compose.onNodeWithContentDescription("Действия с материалом").performClick()
        compose.onNodeWithContentDescription("Закрыть окно «Действия»").assertIsDisplayed()
        compose.onNodeWithText("Удалить материал").performScrollTo().performClick()
        compose.onNodeWithText("Удалить материал?").assertIsDisplayed()
        compose.runOnIdle { assertNull(deleted) }
        compose.onNodeWithText("Отмена").performClick()
        compose.onNodeWithText("Удалить материал?").assertDoesNotExist()
        compose.runOnIdle { assertNull(deleted) }

        compose.onNodeWithContentDescription("Действия с материалом").performClick()
        compose.onNodeWithText("Удалить материал").performScrollTo().performClick()
        compose.onNodeWithText("Удалить").performClick()
        compose.runOnIdle { assertEquals(entry.id, deleted) }
    }

    @Test fun postTextIsSavedThroughTheCollectionChooser() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val store = LibraryStore.get(context)
        val id = store.saveUrl("https://example.org/collection-choice")
        store.edit(id) { it.put("title", "Авторский материал").put("originalText", "Уникальная выдержка статьи") }
        val entry = requireNotNull(store.find(id))
        val collection = store.createCollection("Выдержки")
        var whole = false
        compose.setContent { RecoveryDetail(listOf(entry), id, store, {}, {}, { whole = true }, {}, {}, {}, {}) }
        compose.onNodeWithText("Коллекция").performClick()
        compose.onNodeWithText("Весь материал").assertIsDisplayed()
        compose.onNodeWithText("Только текст поста").performClick()
        compose.onNodeWithText("Выдержки").performClick()
        compose.waitUntil(10_000) { store.memberIds(collection).size == 1 }
        compose.runOnIdle {
            val fragment = requireNotNull(store.find(store.memberIds(collection).single()))
            assertEquals("Текст", fragment.format)
            assertEquals("Уникальная выдержка статьи", fragment.readerBody)
            assertEquals(false, whole)
        }
    }

    @Test fun detailSingleVideoUsesFullWidthWithControlsOutsideThePicture() {
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        val digest = "f".repeat(64)
        val file = store.mediaRoot.resolve(digest).apply { writeBytes(byteArrayOf(1)) }
        val clip = org.json.JSONObject().put("id", "single-video").put("sha256", digest)
            .put("mimeType", "video/mp4").put("role", "CONTENT").put("width", 1080).put("height", 1920)
        val entry = LibraryEntry(org.json.JSONObject().put("id", "edge-video").put("title", "Одиночное видео")
            .put("attachments", org.json.JSONArray().put(clip)))
        try {
            compose.setContent {
                RecoveryTheme { RecoveryDetail(listOf(entry), entry.id, store, {}, {}, {}, {}, {}, {}, {}) }
            }
            val viewport = compose.onNodeWithTag("post-reader-${entry.id}").getUnclippedBoundsInRoot()
            val picture = compose.onNodeWithTag("video-picture")
            assertEquals(viewport.left, picture.getUnclippedBoundsInRoot().left)
            assertEquals(viewport.right, picture.getUnclippedBoundsInRoot().right)
            compose.onNodeWithTag("video-touch-surface").performClick()
            val controls = compose.onNodeWithTag("video-controls").getUnclippedBoundsInRoot()
            assertTrue(controls.top >= picture.getUnclippedBoundsInRoot().bottom)
            compose.onNodeWithContentDescription("Развернуть видео").assertExists()
        } finally { file.delete() }
    }

    @Test fun mixedCarouselKeepsTheSameMediaHeightAndSharesReelsBackground() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val store = LibraryStore.get(context)
        val digest = "c".repeat(64)
        val file = store.mediaRoot.resolve(digest)
        val bitmap = Bitmap.createBitmap(320, 420, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.rgb(82, 133, 158))
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        val photo = org.json.JSONObject().put("id", "photo").put("sha256", digest)
            .put("mimeType", "image/png").put("role", "CONTENT").put("width", 320).put("height", 420)
        val videoHash = "d".repeat(64)
        val clip = store.mediaRoot.resolve(videoHash).apply { writeBytes(byteArrayOf(1)) }
        val video = org.json.JSONObject().put("id", "video").put("sha256", videoHash)
            .put("mimeType", "video/mp4").put("role", "CONTENT").put("width", 1080).put("height", 1920)
        val entry = LibraryEntry(org.json.JSONObject().put("id", "mixed").put("title", "Карусель")
            .put("sourceUrl", "https://www.instagram.com/reel/ViewExample/"))
        try {
            compose.setContent {
                DetailMedia(entry, store, listOf(photo, video), true, null, {}, 440,
                    onFull = { _, _ -> }, onEdit = {}, onScan = {}, onFrame = { _, _ -> })
            }
            val viewport = compose.onNodeWithTag("inline-media-mixed")
            val height = viewport.fetchSemanticsNode().boundsInRoot.height
            viewport.performTouchInput { swipeLeft() }
            compose.onNodeWithTag("inline-media-counter").assertTextEquals("2 / 2")
            compose.onNodeWithTag("video-controls").assertDoesNotExist()
            compose.onNodeWithTag("video-touch-surface").performTouchInput { click(androidx.compose.ui.geometry.Offset(12f, 12f)) }
            compose.mainClock.advanceTimeBy(450)
            val videoPicture = compose.onNodeWithTag("video-picture")
            assertEquals(height, videoPicture.fetchSemanticsNode().boundsInRoot.height)
            compose.onNodeWithContentDescription("Другие действия с видео").performScrollTo().performClick()
            compose.onNodeWithText("Фон · Светлый").performClick()
            compose.runOnIdle {
                assertEquals("Light", context.getSharedPreferences("fullscreen", 0).getString("reelsBackground", null))
            }
            assertEquals(height, videoPicture.fetchSemanticsNode().boundsInRoot.height)
        } finally { file.delete(); clip.delete() }
    }

    @Test fun ocrProofingCanBeUndoneAndCopiesTheCurrentDraft() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
        val original = "я думаю что смогу зделать это завтра"
        val corrected = "Я думаю, что смогу сделать это завтра."
        var saved: String? = null
        compose.setContent { OcrResultSheet(original, "", false, {}, { saved = it }) }
        compose.onNodeWithContentDescription("Автопроверка").performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Правки добавлены в черновик").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(corrected).assertIsDisplayed()
        compose.onNodeWithText("Редактировать текст").onParent().onParent().captureRoboImage("recovery-ocr-proof.png")
        compose.onNodeWithContentDescription("Копировать").performClick()
        compose.runOnIdle {
            assertEquals(corrected, clipboard.primaryClip?.getItemAt(0)?.text?.toString())
            assertEquals(null, saved)
        }
        compose.onNodeWithContentDescription("Поделиться").assertIsEnabled().performClick()
        compose.runOnIdle {
            val application = context as android.app.Application
            val chooser = org.robolectric.Shadows.shadowOf(application).nextStartedActivity
            assertEquals(android.content.Intent.ACTION_CHOOSER, chooser.action)
            val send = chooser.getParcelableExtra(android.content.Intent.EXTRA_INTENT, android.content.Intent::class.java)
            assertEquals(corrected, send?.getStringExtra(android.content.Intent.EXTRA_TEXT))
        }
        compose.onNodeWithContentDescription("Отменить автоправку").performClick()
        compose.onNodeWithText(original).assertIsDisplayed()
    }

}
