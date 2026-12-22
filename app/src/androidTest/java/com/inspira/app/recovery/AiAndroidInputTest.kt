package com.inspira.app.recovery

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.speech.RecognizerIntent
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class AiAndroidInputTest {
    @Test fun correctedTicketSurvivesReopenAndNoteCreation() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val profile = UUID.randomUUID().toString()
        val original = "ПОЕЗД ВАГОН МЕСТО\n107 05 033\nКупе"
        val photo = File.createTempFile("rail", ".png", app.cacheDir)
        val pixels = Bitmap.createBitmap(96, 48, Bitmap.Config.ARGB_8888)
        photo.outputStream().use { check(pixels.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        pixels.recycle()
        val source = withTestProfile(app, profile) { store ->
            val file = installVerifiedMediaDownload(photo, store.mediaRoot)
            val asset = JSONObject().put("id", "ticket").put("mimeType", "image/png")
                .put("role", "CONTENT").put("sha256", file.name)
            val id = store.saveSharedContent("", JSONArray().put(asset))
            val source = aiCenterSource(store.find(id)!!, "Изображение", "", asset)
            kotlinx.coroutines.runBlocking {
                val jobs = AiJobStore(store, kotlinx.coroutines.Dispatchers.Default)
                jobs.execute(AiJobInput(AiCenterTask.Text, AiJobKind.Cloud, listOf(source.reference()))) {
                    AiJobOutcome(AiCenterResult(AiCenterTask.Text, original, listOf(source), "fixture"),
                        executionInfo = AiJobExecutionInfo("fixture", true))
                }
            }
            store.editMediaOcr(id, asset, original.replace("107", "101"))
            source
        }
        withTestProfile(app, profile) { store ->
            val entry = store.find(source.id)!!
            assertEquals(setOf(source.id), store.search("Купе"))
            val context = resolveMaterialAiContext(entry, store, null)
            assertTrue(context.source?.text?.contains("101") == true)
            val scan = entry.activeMediaOcr(entry.visualAttachments.single())!!
            assertEquals(original, scan.text("text"))
            val restored = scan.restoredRecognition(source)
            val id = store.saveAiCenterResult(restored, restored.text)
            val note = store.find(id)!!
            assertTrue(note.readerBody.contains("101"))
            assertFalse(note.readerBody.contains("107"))
            assertEquals(source.id, note.json.getJSONArray(AiCenterRefsKey).getJSONObject(0).getString("materialId"))
        }
    }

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

    @Test fun androidOcrExtractsTableAndPreservesSourceText() = checkNumericTable(tesseractOnly = true)

    @Test fun androidDocumentOcrChecksDisputedNumbersWithBothEngines() = checkNumericTable(tesseractOnly = false)

    private fun checkNumericTable(tesseractOnly: Boolean) {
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
            val result = scanLocalText(app, photo, mode = OcrMode.Document, tesseractOnly = tesseractOnly)
            Log.i("AiAndroidInput", "OCR grid (Tesseract only: $tesseractOnly) ${result.grid} · ${result.text.replace('\n', ' ')}")
            val grid = checkNotNull(result.grid) { result.text }
            assertEquals(rows.map { listOf(it.first, it.second) }, grid.map { row -> row.map { it.substringBefore(" (OCR страницы:") } })
            assertTrue(result.text.contains("24,00"))
            if (result.text.contains("107")) assertTrue(grid[1][0].contains("OCR страницы: 107"))
        } finally { bitmap.recycle(); photo.delete() }
    }

    @Test fun androidRapidOcrReadsKnownNumericCellsWithoutPageDetection() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val supportedCells = listOf("101", "0107", "15,50")
        val readings = RapidPhotoOcr.verifyNumericCells(app, supportedCells.indices.map { Rect(it, 0, it + 1, 1) }) { cell ->
            Bitmap.createBitmap(190, 78, Bitmap.Config.ARGB_8888).apply {
                val canvas = Canvas(this)
                canvas.drawColor(Color.WHITE)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 56f; color = Color.BLACK }
                canvas.drawText(supportedCells[cell.left], 12f, 60f, paint)
            }
        }
        Log.i("AiAndroidInput", "Independent numeric readings: $readings")
        assertEquals(supportedCells, readings)
    }

    @Test fun androidLibraryRetainsPdfTablesAndManualClassification() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val profile = UUID.randomUUID().toString()
        val secondProfile = UUID.randomUUID().toString()
        val document = JSONObject().put("id", "test-pdf").put("sha256", "a".repeat(64))
            .put("mimeType", "application/pdf")
        val table = listOf(listOf("Код", "Сумма"), listOf("101", "15,50"), listOf("102", "24,00"))
        val topic = "Домашняя обсерватория"
        val topics = setOf(topic)
        val sections = mapOf(topic to listOf("Оптика"))
        val exampleText = "Бинокулярная коллимация зеркального телескопа на оптической скамье"
        val (report, pending) = withTestProfile(app, profile) { store ->
            val report = store.saveSharedContent("Таблица измерений", JSONArray().put(document))
            store.saveResearchPdfPage(report, document, 1, "Код Сумма 101 15,50 102 24,00", table)
            store.saveResearchPdfPage(report, document, 2, "Текст второй страницы")
            val corrected = store.saveSharedContent(exampleText, JSONArray())
            store.setMaterialTopicAndSection(corrected, topic, "Оптика")
            report to store.saveSharedContent("$exampleText по звезде", JSONArray())
        }
        withTestProfile(app, profile) { store ->
            val material = checkNotNull(store.find(report))
            assertEquals(table, material.savedPdfPage(document, 1)?.grid)
            assertNull(material.savedPdfPage(document, 2)?.grid)
            assertNull(material.savedPdfPage(JSONObject(document.toString()).put("sha256", "b".repeat(64)), 1))
            store.refresh()
            val target = checkNotNull(store.find(pending))
            val proposal = target.librarianAssessment(topics, sections, librarianExamples(store.entries.value, topics)).proposal
            assertEquals(topic, proposal?.topic)
            assertEquals("Оптика", proposal?.section)
            assertEquals("Без темы", store.find(pending)?.topic)
        }
        withTestProfile(app, secondProfile) { store ->
            store.refresh()
            assertNull(store.find(report))
            assertTrue(librarianExamples(store.entries.value, topics).isEmpty())
        }
    }

    private fun <T> withTestProfile(app: android.content.Context, profile: String, action: (LibraryStore) -> T): T {
        val store = LibraryStore(app, projectId = profile)
        try {
            return action(store)
        } finally {
            store.close()
        }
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
