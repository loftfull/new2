package com.inspira.app.recovery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [35])
class OcrReadingOrderTest {
    @Test fun numericCellKeepsPageReadingWhenIndependentEnginesDisagree() {
        assertEquals("101 (OCR страницы: 107)", resolveNumericOcrCell("107", "101", "101"))
        assertEquals("107 (Tesseract: 101, ONNX: 107)", resolveNumericOcrCell("107", "101", "107"))
        assertEquals("107 (Tesseract: 101, ONNX: 109)", resolveNumericOcrCell("107", "101", "109"))
        assertEquals("101 (OCR страницы: 107)", resolveNumericOcrCell("107", "101", null))
        assertEquals("0107", resolveNumericOcrCell("0107", "107", "107"))
        assertEquals("15,50", resolveNumericOcrCell("15,50", "15.50", "15.50"))
        assertEquals("0101 (OCR страницы: 0107)", resolveNumericOcrCell("0107", "0101", "0101"))
    }

    @Test fun alignedNumericGridPreservesCellsAndRejectsTwoColumnsOfProse() {
        val expected = listOf(listOf("Код", "Сумма"), listOf("А01", "15,50"), listOf("А02", "24,00"))
        fun boxes(rows: List<List<String>>) = rows.flatMapIndexed { row, cells ->
            cells.mapIndexed { column, cell ->
                val x = 14 + 116 * column
                OcrFragment(x, row * 31, x + 38, row * 31 + 16, cell)
            }
        }
        val table = requireNotNull(detectOcrGrid(boxes(expected).reversed()))
        assertEquals(expected, table)
        val markdown = ocrGridMarkdown(table)
        assertTrue(parseAiResultDocument(markdown).firstChild is org.commonmark.ext.gfm.tables.TableBlock)
        assertEquals(null, detectOcrGrid(boxes(listOf(listOf("Тема", "Статья"), listOf("Один", "Два"), listOf("Три", "Четыре")))))
        assertTrue(ocrGridMarkdown(listOf(listOf("Код", "Описание"), listOf("А01", "А | Б"))).contains("А \\| Б"))
    }

    @Test fun ingredientLinesStaySeparateAndOcrDoesNotRewriteUncertainUnits() {
        val card = "Классическое тесто\nМука — 500р\nВода — 220 мл\nЯйцо — 1 шт.\nСоль — 5 г\nМасло — 15 мл"
        val prose = "Смешайте продукты и хорошо\nвымесите тесто."
        assertEquals("$card\n\nСмешайте продукты и хорошо вымесите тесто.", formatDocumentOcr("$card\n\n$prose"))
        assertEquals(listOf("500р"), ambiguousOcrUnits(formatDocumentOcr(card)))
        assertEquals("Dough\nFlour 500g\nWater 220 ml", formatDocumentOcr("Dough\nFlour 500g\nWater 220 ml"))
    }

    @Test fun weakOrColumnarTesseractResultStillTriesStructuredOcr() {
        fun row(index: Int, left: Int, label: String) = OcrFragment(left, index * 31, left + 28, index * 31 + 16, label)
        val columns = (0..5).flatMap { row -> listOf(row(row, 12, "Число"), row(row, 96, "Описание")) }
        val prose = (0..5).flatMap { row -> listOf(row(row, 12, "Слово"), row(row, 48, "прочитано")) }
        assertTrue(hasOcrColumnLayout(columns))
        assertFalse(hasOcrColumnLayout(prose))
        assertTrue(shouldTryStructuredOcr("Коды 1–14", 97, null, columnLayout = false))
        assertTrue(shouldTryStructuredOcr("Описание распознано, а команды пропущены", 95, null, columnLayout = true))
        assertFalse(shouldTryStructuredOcr("Хорошо читаемый обычный абзац", 96, null, columnLayout = false))
    }

    @Test fun fragmentedSlideLinesAreReadLeftToRightAndReflowedIntoParagraphs() {
        val fragments = listOf(
            OcrFragment(50, 113, 555, 160, "3. QWЕN — КОМБАЙН"),
            OcrFragment(51, 163, 432, 217, "«ВСЁ В ОДНОМ»"),
            OcrFragment(53, 279, 678, 319, "Нейросеть от Alibаbа объединяет"),
            OcrFragment(52, 332, 751, 367, "возможности пяти платных сервисов."),
            OcrFragment(52, 395, 765, 435, "Работает с текстами, изображениями,"),
            OcrFragment(51, 446, 664, 485, "видео, PDF-файлами и голосом."),
            OcrFragment(51, 517, 552, 556, "Хорошо понимает русский"),
            OcrFragment(544, 517, 863, 556, "язык, не требует"),
            OcrFragment(52, 563, 270, 602, "банковской"),
            OcrFragment(575, 562, 770, 605, "день даёт"),
            OcrFragment(267, 565, 576, 604, "карты и каждый"),
            OcrFragment(52, 612, 490, 652, "бесплатные генерации."),
        )
        val result = formatDocumentOcr(arrangeOcrText(fragments.reversed()))
        assertEquals(
            "3. QWEN — КОМБАЙН\n«ВСЁ В ОДНОМ»\n\n" +
                "Нейросеть от Alibaba объединяет возможности пяти платных сервисов.\n\n" +
                "Работает с текстами, изображениями, видео, PDF-файлами и голосом.\n\n" +
                "Хорошо понимает русский язык, не требует банковской карты и каждый день даёт бесплатные генерации.",
            result,
        )
    }

    @Test fun distantBoxesAndAdjacentRowsAreNotJoinedAsOnePhysicalLine() {
        val result = arrangeOcrText(listOf(
            OcrFragment(10, 10, 50, 30, "Первая строка"),
            OcrFragment(160, 12, 210, 32, "Отдельная колонка"),
            OcrFragment(10, 36, 80, 56, "Вторая строка"),
        ))
        assertEquals("Первая строка\n\nОтдельная колонка\n\nВторая строка", result)
    }
    @Test fun commandTableKeepsWrappedDescriptionsWithTheirOwnRow() {
        val fragments = mutableListOf(OcrFragment(104, 89, 268, 116, "Коды 1–14"))
        repeat(14) { index ->
            val y = 160 + index * 74
            if (index != 4) fragments += OcrFragment(105, y + 25, 133, y + 48, "${index + 1}")
            fragments += OcrFragment(193, y + 22, 341, y + 49, "/code${index + 1}:")
            fragments += OcrFragment(470, y + 11, 922, y + 35, "Первая часть ${index + 1}")
            fragments += OcrFragment(470, y + 43, 624, y + 66, "продолжение")
        }
        val result = requireNotNull(arrangeOcrTable(fragments.reversed()))
        assertEquals((1..14).map { "$it. /code$it: Первая часть $it продолжение" },
            result.substringAfter("\n\n").lines())
    }

    @Test fun photoOcrCaptureFormsAllFourteenRows() {
        val file = System.getenv("INSTA_OCR_TABLE_JSON")
        org.junit.Assume.assumeTrue("Optional OCR coordinate capture", file != null)
        val fragments = org.json.JSONArray(java.io.File(requireNotNull(file)).readText()).objects().map {
            val box = it.getJSONArray("box")
            OcrFragment(box.getInt(0), box.getInt(1), box.getInt(2), box.getInt(3), it.text("text"))
        }
        val result = requireNotNull(arrangeOcrTable(fragments)).substringAfter("\n\n").lines()
        assertEquals((1..14).map(Int::toString), result.map { it.substringBefore(".") })
        assertEquals("1. /human: пишет живым языком, без «робота» и шаблонов", result.first())
        assertEquals("14. /promptengineer: переписывает твой запрос, чтобы ответ был лучше", result.last())
    }
}
