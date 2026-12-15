package com.inspira.app.recovery

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class DocumentCorrectionTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val temp = TemporaryFolder()

    @Test fun movingOneCornerClampsCoordinatesAndKeepsConvexOrder() {
        val full = DocumentFrame.Full
        val requested = full.move(0, .88f, .94f)
        assertNotEquals(full, requested)
        assertTrue(requested.isValid())
        assertEquals(full.corners.drop(1), requested.corners.drop(1))
        assertTrue(requested.topLeft.x + requested.topLeft.y < 1f)
        assertEquals(requested, requested.move(1, Float.NaN, .2f))
        assertEquals(full, full.move(0, -3f, -1f))
        assertFalse(full.copy(topLeft = full.bottomRight).isValid())
    }

    @Test fun rectangularSelectionConvertsToDocumentCornersWithoutCroppingTwice() {
        val original = ImageEdit(left = .125f, right = .25f, top = .2f, turns = 1)
        val frame = DocumentFrame.fromCrop(original)
        val document = original.withDocumentFrame(frame)
        assertEquals(Rect(0, 0, 200, 320), document.sourceRect(200, 320))
        assertEquals(1, document.turns)
        assertEquals(DocumentPoint(.125f, .2f), frame.topLeft)
        assertEquals(DocumentPoint(.75f, 1f), frame.bottomRight)
        assertEquals(ImageEdit(turns = 1), document.withDocumentFrame(DocumentFrame.Full))
        assertEquals(ImageEdit(), document.adjustmentsOnly())
        assertFalse(ImageEdit(documentStyle = DocumentStyle.Color, turns = 1).hasSelection)

        val metadata = document.copy(documentStyle = DocumentStyle.Color).editMetadata()
        assertEquals("Color", metadata.getString("documentStyle"))
        assertEquals(.125, metadata.getJSONArray("documentFrame").getJSONObject(0).getDouble("x"), .00001)
        assertFalse(ImageEdit().editMetadata().has("documentFrame"))
    }

    @Test fun perspectiveCorrectionRestoresGridAndDoesNotModifyOriginalPixels() {
        val width = 300
        val height = 240
        val paper = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.WHITE)
            val paint = Paint().apply { color = Color.BLACK }
            Canvas(this).apply {
                drawRect(145f, 0f, 155f, height.toFloat(), paint)
                drawRect(0f, 115f, width.toFloat(), 125f, paint)
            }
        }
        val frame = DocumentFrame(DocumentPoint(.18f, .10f), DocumentPoint(.81f, .19f),
            DocumentPoint(.91f, .83f), DocumentPoint(.08f, .9f))
        val camera = Bitmap.createBitmap(360, 330, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.MAGENTA)
            val dimensions = floatArrayOf(0f, 0f, width.toFloat(), 0f, width.toFloat(), height.toFloat(), 0f, height.toFloat())
            val shifted = frame.corners.flatMap { listOf(it.x * this.width, it.y * this.height) }.toFloatArray()
            val transform = Matrix()
            assertTrue(transform.setPolyToPoly(dimensions, 0, shifted, 0, 4))
            Canvas(this).drawBitmap(paper, transform, Paint(Paint.FILTER_BITMAP_FLAG))
        }
        val originalBefore = camera.getPixel(160, 160)
        val corrected = ImageEdit(documentFrame = frame).apply(camera)
        val rotated = ImageEdit(documentFrame = frame, turns = 1).apply(camera)
        try {
            assertEquals(corrected.height, rotated.width)
            assertEquals(corrected.width, rotated.height)
            assertTrue(corrected.width in 293..304 && corrected.height in 262..269)
            for (row in listOf(corrected.height / 4, corrected.height * 3 / 4)) {
                assertTrue(Color.red(corrected.getPixel(corrected.width / 2, row)) < 50)
                assertTrue(Color.red(corrected.getPixel(corrected.width / 4, row)) > 240)
            }
            for (column in listOf(corrected.width / 4, corrected.width * 3 / 4)) {
                assertTrue(Color.red(corrected.getPixel(column, corrected.height / 2)) < 50)
            }
            assertEquals(Color.MAGENTA, camera.getPixel(0, 0))
            assertEquals(originalBefore, camera.getPixel(160, 160))
        } finally {
            corrected.recycle()
            rotated.recycle()
            camera.recycle()
            paper.recycle()
        }
    }

    @Test fun cleaningReducesAnUnevenShadowWithoutLosingThinTableRulesOrColors() {
        val source = Bitmap.createBitmap(240, 120, Bitmap.Config.ARGB_8888)
        val row = IntArray(source.width) { x ->
            val light = 149 + x * 81 / (source.width - 1)
            Color.rgb(light + 10, light, light - 8)
        }
        for (y in 0 until source.height) source.setPixels(row, 0, source.width, 0, y, source.width, 1)
        val paint = Paint().apply { color = Color.rgb(29, 39, 59) }
        Canvas(source).apply {
            drawRect(31f, 18f, 32f, 100f, paint)
            drawRect(31f, 58f, 205f, 59f, paint)
        }
        val color = ImageEdit(documentStyle = DocumentStyle.Color).apply(source)
        val grayscale = ImageEdit(documentStyle = DocumentStyle.Grayscale).apply(source)
        try {
            fun green(bitmap: Bitmap, x: Int, y: Int) = Color.green(bitmap.getPixel(x, y))
            val before = abs(green(source, 20, 30) - green(source, 220, 30))
            val after = abs(green(color, 20, 30) - green(color, 220, 30))
            assertTrue("Shadow contrast decreased from $before to $after", after < before * .6f)
            assertEquals(39, green(color, 31, 29))
            assertEquals(39, green(color, 55, 58))
            val cleanedBackground = color.getPixel(20, 30)
            assertTrue(Color.red(cleanedBackground) > Color.green(cleanedBackground))
            val gray = grayscale.getPixel(20, 30)
            assertEquals(Color.red(gray), Color.green(gray))
            assertEquals(Color.green(gray), Color.blue(gray))
            assertEquals(row[20], source.getPixel(20, 30))
        } finally {
            color.recycle()
            grayscale.recycle()
            source.recycle()
        }
    }

    @Test fun OCRDocumentCleanupAndAutomaticSelectionRetainSeparateDrafts() {
        val file = temp.newFile("scan.png")
        val bitmap = Bitmap.createBitmap(320, 400, Bitmap.Config.ARGB_8888)
        try { file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        finally { bitmap.recycle() }
        val requests = mutableListOf<Pair<ImageEdit, OcrMode>>()
        compose.setContent {
            RecoveryTheme {
                EditImageSheet(file, saving = false, scan = true, onDismiss = {}, onApply = {},
                    onRecognize = { edit, mode -> requests += edit to mode })
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("photo-crop-frame").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Документ").performClick()
        compose.onNodeWithTag("document-perspective-frame").assertExists()
        compose.onNodeWithText("Ч/б").performClick()
        compose.onNodeWithText("Распознать текст").performClick()
        compose.onNodeWithText("Авто").performClick()
        compose.onNodeWithTag("document-perspective-frame").assertDoesNotExist()
        compose.onNodeWithText("Распознать текст").performClick()
        compose.onNodeWithText("Документ").performClick()
        compose.onNodeWithText("Распознать текст").performClick()
        compose.runOnIdle {
            assertEquals(listOf(
                ImageEdit(documentStyle = DocumentStyle.Grayscale) to OcrMode.Document,
                ImageEdit() to OcrMode.Automatic,
                ImageEdit(documentStyle = DocumentStyle.Grayscale) to OcrMode.Document,
            ), requests)
        }
    }
}
