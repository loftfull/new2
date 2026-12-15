package com.inspira.app.recovery

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "ru-rRU-w320dp-h569dp-xhdpi")
class PhotoEditorEnhancementsTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val temp = TemporaryFolder()

    @Test fun exposureHighlightsShadowsAndSharpnessChangeTheRenderedPhoto() {
        val source = Bitmap.createBitmap(4, 2, Bitmap.Config.ARGB_8888).apply {
            for (y in 0 until height) {
                setPixel(0, y, Color.rgb(48, 48, 48))
                setPixel(1, y, Color.rgb(48, 48, 48))
                setPixel(2, y, Color.rgb(198, 198, 198))
                setPixel(3, y, Color.rgb(198, 198, 198))
            }
        }
        try {
            val originalPixels = (0..3).map { source.getPixel(it, 0) }
            fun values(edit: ImageEdit): List<Int> {
                val rendered = edit.apply(source)
                return try { (0..3).map { Color.red(rendered.getPixel(it, 0)) } } finally { rendered.recycle() }
            }
            val exposure = values(ImageEdit(exposure = .5f))
            val shadows = values(ImageEdit(shadows = .8f))
            val highlights = values(ImageEdit(highlights = -.8f))
            val sharp = values(ImageEdit(sharpness = .5f))
            assertTrue(exposure[0] > 48 && exposure[3] > 198)
            assertTrue(shadows[0] - 48 > shadows[3] - 198)
            assertTrue(198 - highlights[3] > 48 - highlights[0])
            assertEquals(48, sharp[0])
            assertEquals(198, sharp[3])
            assertTrue(sharp[1] < 48 && sharp[2] > 198)
            assertEquals(originalPixels, (0..3).map { source.getPixel(it, 0) })
        } finally { source.recycle() }
    }

    @Test fun filteredPhotoRetainsNewAdjustmentMetadataInTheSavedCopy() {
        val source = Bitmap.createBitmap(16, 8, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(60, 110, 165)) }
        val edit = ImageEdit(filter = PhotoFilter.Mono, exposure = .3f, sharpness = .5f, shadows = .2f, left = .25f)
        val rendered = edit.apply(source)
        val parent = JSONObject().put("id", "photo").put("sha256", "original")
        try {
            val prepared = prepareDerivedImage(temp.root, parent, rendered, edit)
            val provenance = prepared.asset.getJSONObject("imageEdit")
            assertEquals("photo", prepared.asset.getString("sourceAttachmentId"))
            assertEquals("Mono", provenance.getString("filter"))
            assertEquals(.3, provenance.getDouble("exposure"), .00001)
            assertEquals(.5, provenance.getDouble("sharpness"), .00001)
            assertEquals(.2, provenance.getDouble("shadows"), .00001)
            val stored = BitmapFactory.decodeFile(prepared.file.absolutePath)
            try {
                assertEquals(12, stored.width)
                val pixel = stored.getPixel(3, 3)
                assertEquals(Color.red(pixel), Color.green(pixel))
                assertEquals(Color.green(pixel), Color.blue(pixel))
            } finally { stored.recycle() }
            assertEquals(Color.rgb(60, 110, 165), source.getPixel(3, 3))
        } finally { rendered.recycle(); source.recycle() }
    }

    @Test fun undoRevertsJustTheLastChangeAndTheEditorSavesTheRemainingChange() {
        val file = temp.newFile("edited.png")
        val bitmap = Bitmap.createBitmap(240, 320, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        var applied: ImageEdit? = null
        compose.setContent { RecoveryTheme { EditImageSheet(file, false, onDismiss = {}, onApply = { applied = it }) } }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("photo-crop-frame").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Повернуть на 90 градусов").performClick()
        compose.onNodeWithContentDescription("Отразить по горизонтали").performClick()
        compose.onNodeWithContentDescription("Отменить последнюю правку").performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()
        compose.onNodeWithText("Сохранить изменения").performClick()
        compose.runOnIdle { assertEquals(ImageEdit(turns = 1), applied) }
    }

    @Test fun editorLetsAiUseTheDraftAndUndoRedoMultipleSteps() {
        val file = temp.newFile("draft.png")
        val original = Bitmap.createBitmap(240, 320, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
        file.outputStream().use { original.compress(Bitmap.CompressFormat.PNG, 100, it) }
        original.recycle()
        var aiDraft: ImageEdit? = null
        compose.setContent {
            RecoveryTheme { EditImageSheet(file, false, onDismiss = {}, onAi = { aiDraft = it }, onApply = {}) }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("photo-crop-frame").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Повернуть на 90 градусов").performClick()
        compose.onNodeWithContentDescription("Отразить по горизонтали").performClick()
        compose.onNodeWithContentDescription("Повторить правку").performScrollTo()
        compose.onNodeWithContentDescription("Отменить последнюю правку").performClick().performClick()
        compose.onNodeWithContentDescription("Повторить правку").performClick()
        compose.onNodeWithContentDescription("Инструменты ИИ").performClick()
        compose.onNodeWithText("Редактировать с ИИ").performClick()
        compose.runOnIdle { assertEquals(ImageEdit(turns = 1), aiDraft) }
        val prepared = renderPhotoDraft(file, 1536, checkNotNull(aiDraft))
        try {
            assertEquals(320, prepared.width)
            assertEquals(240, prepared.height)
        } finally { prepared.recycle() }
    }

    @Test fun resultReviewShowsBeforeAndAfterAndKeepsTheEditedFile() {
        val before = temp.newFile("before.png")
        val after = temp.newFile("after.png")
        var closed = false
        compose.setContent {
            PhotoResultPreview(before, after, JSONObject().put("width", 640).put("height", 480)) { closed = true }
        }
        compose.onNodeWithText("640 × 480").assertIsDisplayed()
        compose.onNodeWithText("До").performClick()
        compose.onNodeWithText("640 × 480").assertDoesNotExist()
        compose.onNodeWithText("После").performClick()
        compose.onNodeWithText("640 × 480").assertIsDisplayed()
        compose.onNodeWithContentDescription("Закрыть сравнение").performClick()
        compose.runOnIdle { assertTrue(closed); assertTrue(after.exists()) }
    }

    @Test fun documentModeShowsCornerEditingAndSavesTheSelectedCleanup() {
        val file = temp.newFile("document.png")
        val original = Bitmap.createBitmap(200, 280, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        file.outputStream().use { original.compress(Bitmap.CompressFormat.PNG, 100, it) }
        original.recycle()
        var recognized: Pair<ImageEdit, OcrMode>? = null
        compose.setContent {
            RecoveryTheme { EditImageSheet(file, false, scan = true, onDismiss = {},
                onRecognize = { edit, mode -> recognized = edit to mode }, onApply = {}) }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Документ").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Документ").performClick()
        compose.onNodeWithTag("document-perspective-frame").assertIsDisplayed()
        compose.onRoot().captureRoboImage("recovery-ocr-document.png")
        compose.onNodeWithText("Очистить фон").performClick()
        compose.onNodeWithText("Распознать текст").performClick()
        compose.runOnIdle { assertEquals(DocumentStyle.Color, recognized?.first?.documentStyle); assertEquals(OcrMode.Document, recognized?.second) }
    }

    @Test fun comparisonOffersAccessibleSplitForAlignedImagesAndKeepsCropOutOfThatMode() {
        val before = temp.newFile("aligned-before.png")
        val after = temp.newFile("aligned-after.png")
        val image = Bitmap.createBitmap(240, 180, Bitmap.Config.ARGB_8888)
        try {
            for ((file, color) in listOf(before to Color.rgb(81, 130, 157), after to Color.rgb(66, 143, 113))) {
                image.eraseColor(color)
                val canvas = android.graphics.Canvas(image)
                val paint = android.graphics.Paint().apply { this.color = Color.WHITE; strokeWidth = 4f }
                canvas.drawLine(0f, 118f, 240f, 118f, paint)
                canvas.drawCircle(121f, 79f, 26f, paint)
                file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        } finally { image.recycle() }
        fun asset() = JSONObject().put("width", 960).put("height", 720)
        assertFalse(photosShareComparisonGeometry(asset(), asset().put("imageEdit", JSONObject().put("left", .1))))
        assertFalse(photosShareComparisonGeometry(asset(), asset().put("imageEditModel", "image-model")))
        compose.setContent { PhotoResultPreview(before, after, asset(), asset()) {} }
        compose.onNodeWithTag("photo-comparison-split").assertIsDisplayed()
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Результат правки").fetchSemanticsNodes().isNotEmpty()
            && compose.onAllNodesWithContentDescription("Исходное фото").fetchSemanticsNodes().isNotEmpty() }
        val slider = compose.onNodeWithContentDescription("Граница сравнения")
        slider.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(.75f) }
        val range = slider.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.ProgressBarRangeInfo]
        assertEquals(.75f, range.current, .01f)
        compose.onRoot().captureRoboImage("recovery-photo-comparison.png")
    }

    @Test fun historyShowsTheCurrentVersionAndActivatesAnotherOnlyAfterConfirmation() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        LibraryStore(context).use { store ->
            fun image(id: String, color: Int): JSONObject {
                val encoded = temp.newFile("$id.png")
                val bitmap = Bitmap.createBitmap(24, 32, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
                encoded.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                bitmap.recycle()
                val digest = hash(encoded)
                encoded.copyTo(store.mediaRoot.resolve(digest), overwrite = true)
                return JSONObject().put("id", id).put("sha256", digest).put("mimeType", "image/png")
                    .put("width", 24).put("height", 32)
            }
            val original = image("source-ui", Color.BLUE)
            val edited = image("edited-ui", Color.RED)
            var active: String? = null
            compose.setContent {
                RecoveryTheme { PhotoVersionSheet(PhotoVersions(original, "source-ui", listOf(original, edited)),
                    store, false, {}, { active = it }) }
            }
            compose.onNodeWithText("Показывается сейчас").assertIsDisplayed()
            compose.onNodeWithText("Показывать эту версию").assertIsNotEnabled()
            compose.onNodeWithText("Правка 1").performClick()
            compose.runOnIdle { assertNull(active) }
            compose.onRoot().captureRoboImage("recovery-photo-versions.png")
            compose.onNodeWithText("Показывать эту версию").assertIsEnabled().performClick()
            compose.runOnIdle { assertEquals("edited-ui", active) }
        }
    }

    @Test fun aiCommandFillsAnEditablePromptAndOnlySendInvokesTheCallback() {
        var sent: Pair<String, String>? = null
        compose.setContent { RecoveryTheme { AiImageSheet(false, {}, { key, prompt, _ -> sent = key to prompt }) } }
        compose.onNodeWithText(AiPhotoCommand.Enhance.label).performClick()
        val field = compose.onNodeWithTag("ai-photo-prompt")
        field.assertTextContains(AiPhotoCommand.Enhance.instruction)
        compose.runOnIdle { assertNull(sent) }
        val custom = "Убери цветовой шум в левом углу"
        field.performTextReplacement(custom)
        compose.onNodeWithTag("ai-photo-key").performScrollTo().performTextInput("demo-not-sent")
        compose.onNodeWithTag("ai-photo-send").performScrollTo().assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals("demo-not-sent" to custom, sent) }
    }
}
