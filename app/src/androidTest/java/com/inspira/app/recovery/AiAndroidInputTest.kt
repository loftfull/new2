package com.inspira.app.recovery

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.speech.RecognizerIntent
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class AiAndroidInputTest {
    @Test fun androidVoiceIntentAndReplyContract() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val contract = AiVoiceInput()
        val intent = contract.createIntent(app, Unit)
        assertEquals(RecognizerIntent.ACTION_RECOGNIZE_SPEECH, intent.action)
        assertTrue(intent.getBooleanExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false))
        Log.i("AiAndroidInput", "Recognizer activity available: ${intent.resolveActivity(app.packageManager) != null}")
        val response = Intent().putStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS, arrayListOf("  Проверка диктовки  "))
        assertEquals("Проверка диктовки", contract.parseResult(Activity.RESULT_OK, response))
        assertNull(contract.parseResult(Activity.RESULT_CANCELED, response))
    }

    @Test fun androidOcrExtractsTableAndPreservesSourceText() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val bitmap = Bitmap.createBitmap(800, 270, Bitmap.Config.ARGB_8888)
        val photo = File.createTempFile("ai-ocr-table-", ".png", app.cacheDir)
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 40f; color = Color.BLACK }
            val rows = listOf("Код" to "Сумма", "101" to "15,50", "102" to "24,00")
            rows.forEachIndexed { index, row ->
                canvas.drawText(row.first, 48f, 65f + index * 76f, paint)
                canvas.drawText(row.second, 520f, 65f + index * 76f, paint)
            }
            photo.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            val result = scanLocalText(app, photo, mode = OcrMode.Document, tesseractOnly = true)
            Log.i("AiAndroidInput", "OCR grid ${result.grid} · ${result.text.replace('\n', ' ')}")
            val grid = checkNotNull(result.grid) { result.text }
            assertEquals(rows.map { listOf(it.first, it.second) }, grid)
            assertTrue(result.text.contains("24,00"))
        } finally { bitmap.recycle(); photo.delete() }
    }

    @Test fun androidOcrRecognizesRussianPhotoText() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val bitmap = Bitmap.createBitmap(800, 180, Bitmap.Config.ARGB_8888)
        val photo = File.createTempFile("ai-ocr-russian-", ".png", app.cacheDir)
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 42f; color = Color.BLACK }
            canvas.drawText("Документ получен", 30f, 70f, paint)
            canvas.drawText("Казань · 24 страницы", 30f, 135f, paint)
            photo.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            val result = scanLocalText(app, photo, mode = OcrMode.Document, tesseractOnly = true)
            Log.i("AiAndroidInput", "OCR engine ${result.engine} · ${result.text.replace('\n', ' ')}")
            assertTrue(result.text, result.text.contains("Документ", ignoreCase = true))
            assertTrue(result.text, result.text.contains("24"))
        } finally { bitmap.recycle(); photo.delete() }
    }
}
