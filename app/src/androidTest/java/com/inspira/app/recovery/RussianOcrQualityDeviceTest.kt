package com.inspira.app.recovery

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.text.Normalizer

private data class OcrFixture(val name: String, val lines: List<String>, val typeface: Typeface = Typeface.SANS_SERIF,
    val document: Boolean = false, val table: Boolean = false)

@RunWith(AndroidJUnit4::class)
class RussianOcrQualityDeviceTest {
    private val corpus = listOf(
        OcrFixture("медицинский заголовок", listOf("Нафтизиновый ринит!", "Сравнение показаний и дозировок", "0,05% · 15 мл"), Typeface.DEFAULT_BOLD),
        OcrFixture("документ", listOf("Справка о получении материалов", "Документ выдан 12 марта 2026 года.", "Получено 24 страницы, включая приложения."), Typeface.SERIF, document = true),
        OcrFixture("таблица", listOf("Код             Сумма", "А01             15,50", "А02             24,00", "Итого          39,50"), Typeface.MONOSPACE, table = true),
        OcrFixture("интерфейс", listOf("Материалы", "Найти тег", "Выбрано 3 материала", "Показать 12"), Typeface.SANS_SERIF),
        OcrFixture("код", listOf("val номер = 7", "if (номер != 0) {", "    println(\"Проверка\")", "}"), Typeface.MONOSPACE),
    )

    @Test fun measuresRawAndCorrectedRussianOcrAgainstKnownReferenceAndTesseract() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val proofreader = OcrProofreader.load(context)
        val directory = File(context.cacheDir, "ocr-control-corpus").apply { mkdirs() }
        val results = ArrayList<Pair<ErrorScores, ErrorScores>>()
        try {
            for ((index, fixture) in corpus.withIndex()) {
                val image = writeFixture(directory, index, fixture)
                val expected = fixture.lines.joinToString("\n")
                val automatic = scanLocalText(context, image)
                val alternative = scanLocalText(context, image, mode = OcrMode.Document, tesseractOnly = true)
                assertTrue(alternative.engine.contains("Tesseract"))
                // The code sample is an authored source and never passes through prose corrections.
                val corrected = if (fixture.name == "код") automatic.text else proofreader.revise(automatic.text)
                val automaticScores = scores(expected, automatic.text)
                val correctedScores = scores(expected, corrected)
                val alternativeScores = scores(expected, alternative.text)
                results += automaticScores to correctedScores
                Log.i("RussianOcrQuality", "${fixture.name} :: ${automatic.model} / ${automatic.engine} :: " +
                    "raw=$automaticScores corrected=$correctedScores alternative=${alternative.model} $alternativeScores")
                assertTrue("No readable content in ${fixture.name}", minOf(automaticScores.cer, alternativeScores.cer) < 1.0)
                if (fixture.name == "код") assertEquals(automatic.text, corrected)
            }
        } finally { directory.deleteRecursively() }
        assertEquals(corpus.size, results.size)
        Log.i("RussianOcrQuality", "macro average raw CER/WER: " +
            "${results.map { it.first.cer }.average()} / ${results.map { it.first.wer }.average()}, " +
            "corrected: ${results.map { it.second.cer }.average()} / ${results.map { it.second.wer }.average()}")
    }

    private fun writeFixture(directory: File, index: Int, fixture: OcrFixture): File {
        val bitmap = Bitmap.createBitmap(960, 130 + fixture.lines.size * 62, Bitmap.Config.ARGB_8888)
        fun draw(canvas: Canvas) {
            canvas.drawColor(Color.WHITE)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(20, 28, 48)
                textSize = 32f
                typeface = fixture.typeface
            }
            if (fixture.table) {
                val border = Paint().apply { color = Color.LTGRAY; strokeWidth = 2f }
                for (row in 0..fixture.lines.size) canvas.drawLine(30f, 28f + row * 62f, 720f, 28f + row * 62f, border)
                for (column in listOf(30f, 315f, 720f)) canvas.drawLine(column, 28f, column, 28f + fixture.lines.size * 62f, border)
            }
            fixture.lines.forEachIndexed { row, line -> canvas.drawText(line, 50f, 72f + row * 62f, paint) }
        }
        try {
            if (fixture.document) {
                val pdf = File(directory, "$index.pdf")
                val document = PdfDocument()
                try {
                    val page = document.startPage(PdfDocument.PageInfo.Builder(bitmap.width, bitmap.height, 1).create())
                    draw(page.canvas)
                    document.finishPage(page)
                    pdf.outputStream().use(document::writeTo)
                } finally { document.close() }
                PdfRenderer(ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY)).use { renderer ->
                    renderer.openPage(0).use { page -> page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) }
                }
            } else draw(Canvas(bitmap))
            return File(directory, "$index.png").apply {
                outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            }
        } finally { bitmap.recycle() }
    }

    private data class ErrorScores(val cer: Double, val wer: Double)

    private fun scores(expected: String, actual: String): ErrorScores {
        fun normalized(value: String) = Normalizer.normalize(value, Normalizer.Form.NFC).trim().replace(Regex("\\s+"), " ")
        val reference = normalized(expected)
        val detected = normalized(actual)
        val referenceCharacters = reference.codePoints().toArray().toList()
        val detectedCharacters = detected.codePoints().toArray().toList()
        val referenceWords = reference.split(' ').filter(String::isNotEmpty)
        val detectedWords = detected.split(' ').filter(String::isNotEmpty)
        return ErrorScores(distance(referenceCharacters, detectedCharacters).toDouble() / referenceCharacters.size.coerceAtLeast(1),
            distance(referenceWords, detectedWords).toDouble() / referenceWords.size.coerceAtLeast(1))
    }

    private fun <T> distance(reference: List<T>, actual: List<T>): Int {
        var previous = IntArray(actual.size + 1) { it }
        var current = IntArray(actual.size + 1)
        reference.forEachIndexed { row, left ->
            current[0] = row + 1
            actual.forEachIndexed { column, right ->
                current[column + 1] = minOf(current[column] + 1, previous[column + 1] + 1,
                    previous[column] + if (left == right) 0 else 1)
            }
            val buffer = previous
            previous = current
            current = buffer
        }
        return previous.last()
    }
}
