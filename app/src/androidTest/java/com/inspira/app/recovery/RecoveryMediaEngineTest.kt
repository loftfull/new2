package com.inspira.app.recovery

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class RecoveryMediaEngineTest {
    @Test fun documentModeKeepsTheFourteenRussianEnglishTableRows() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val name = InstrumentationRegistry.getArguments().getString("table_ocr_fixture")
        org.junit.Assume.assumeTrue("Optional local capture of the fourteen-row table", name != null)
        requireNotNull(name)
        require(File(name).name == name)
        val source = File(instrumentation.targetContext.cacheDir, name)
        check(source.isFile)
        val corners = DocumentFrame.Full.move(0, .012f, .018f).move(1, .994f, .014f)
        val result = scanLocalText(instrumentation.targetContext, source,
            ImageEdit(documentFrame = corners, documentStyle = DocumentStyle.Color), OcrMode.Document)
        val expected = listOf("human", "expert", "ceo", "viral", "seo", "critic", "teacher", "eli5",
            "brief", "strategy", "copywriter", "research", "brainstorm", "promptengineer")
        val commands = Regex("(?m)^\\d{1,2}\\. /([a-z0-9]+):\\s+").findAll(result.text)
            .map { it.groupValues[1] }.toList()
        assertTrue("Captured table was read by ${result.model}:\n${result.text}", commands == expected)
        assertTrue(result.text, "живым языком" in result.text && "свежих идей" in result.text)
    }

    @Test fun bundledModelsRecognizeRussianAndEnglishWithoutNetwork() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val image = Bitmap.createBitmap(1200, 360, Bitmap.Config.ARGB_8888)
        val fixture = File.createTempFile("ocr-test-", ".png", context.cacheDir)
        try {
            val canvas = Canvas(image)
            canvas.drawColor(Color.WHITE)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                textSize = 86f
            }
            canvas.drawText("ПРОВЕРКА ТЕКСТА", 50f, 130f, paint)
            canvas.drawText("OFFLINE READER", 50f, 250f, paint)
            fixture.outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            val result = scanLocalText(context, fixture)
            val recognized = result.text
            assertTrue(result.model, result.model == "PP-OCRv5 mobile")
            assertTrue(recognized, "ПРОВЕРКА" in recognized)
            assertTrue(recognized, "OFFLINE" in recognized)
        } finally {
            image.recycle()
            fixture.delete()
        }
    }

    @Test fun recognizesSmallTextInSelectedColumnOfMixedImage() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val image = Bitmap.createBitmap(760, 540, Bitmap.Config.ARGB_8888)
        val fixture = File.createTempFile("ocr-column-", ".png", context.cacheDir)
        try {
            val canvas = Canvas(image)
            canvas.drawColor(Color.rgb(226, 225, 222))
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(112, 111, 106) }
            canvas.drawRect(0f, 0f, 380f, 540f, paint)
            paint.color = Color.WHITE
            paint.textSize = 46f
            canvas.drawText("ЛИШНИЙ ТЕКСТ", 14f, 220f, paint)
            paint.color = Color.rgb(121, 119, 113)
            paint.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            paint.textSize = 18f
            val lines = listOf("Сохраните пропорции лица.", "Реалистичный семейный портрет.",
                "Мужчина и женщина сидят рядом.", "Мягкий свет и естественные цвета.")
            lines.forEachIndexed { index, text -> canvas.drawText(text, 404f, 54f + index * 36f, paint) }
            fixture.outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            val result = scanLocalText(context, fixture, ImageEdit(left = .51f, bottom = .65f))
            val recognized = result.text
            assertTrue(result.model, result.model == "PP-OCRv5 mobile")
            lines.forEach { assertTrue(recognized, it in recognized) }
            assertFalse(recognized, "ЛИШНИЙ" in recognized)
        } finally {
            image.recycle()
            fixture.delete()
        }
    }

    @Test fun frameExtractionProducesAnImageFromTheRequestedVideo() {
        val path = InstrumentationRegistry.getArguments().getString("frame_fixture")
        org.junit.Assume.assumeTrue("Optional local MP4 fixture", path != null)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val video = File.createTempFile("frame-test-", ".mp4", context.cacheDir)
        try {
            File(requireNotNull(path)).inputStream().use { input -> video.outputStream().use { input.copyTo(it) } }
            val frame = extractVideoFrame(video, 1000)
            try { assertTrue(frame.width > 0 && frame.height > 0) }
            finally { frame.recycle() }
        } finally {
            video.delete()
        }
    }
}
