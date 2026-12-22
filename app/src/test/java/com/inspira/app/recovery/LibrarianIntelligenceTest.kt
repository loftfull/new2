package com.inspira.app.recovery

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LibrarianIntelligenceTest {
    @Test fun receiptItemsAndAmountsAreSourceBoundAndDoNotMergeConflictingTotals() {
        val source = "Кассовый чек\nПродавец: Пекарня\nБатон 2 x 34,00 = 68,00 ₽\nДата: 10.10.2026\nИТОГО: 68,00\nИТОГО: 88,00"
        val parsed = structureAiDocument(source)
        assertEquals("Чек", parsed.type)
        assertEquals("Батон 2 x 34,00 = 68,00 ₽", parsed.fields.single { it.label == "Позиция" }.value)
        assertEquals(listOf("68,00", "88,00"), parsed.fields.filter { it.label == "Итого" }.map { it.value })
        assertTrue(MediaOcrResult(source, "fixture", "fixture").asAiDocumentResult().contains("Сверьте"))
        assertFalse(structureAiDocument("Поездка на море").type == "Билет")
    }

    @Test fun ticketWithSplitLabelsKeepsOnlyObservedTimes() {
        val ticket = structureAiDocument("Билет\nОтправление\n17:30\nПрибытие\n21:45\nВ пути\n4 ч 15 мин")
        assertEquals(listOf("17:30", "21:45", "4 ч 15 мин"), ticket.fields.map { it.value })
        assertTrue(structureAiDocument("Билет\nОтправление\n33:12\nПрибытие").fields.isEmpty())
    }

    @Test fun frameEvidenceClassifiesLocallyWithoutLeakingToImportAndPreservesManualExclusion() {
        val sha = "a".repeat(64)
        val clip = JSONObject().put("id", "clip").put("sha256", sha).put("role", "CONTENT").put("mimeType", "video/mp4")
        val text = "Рецепт хлеба. Ингредиенты для теста"
        val entry = LibraryEntry(JSONObject().put("id", "food")
            .put("sourceUrl", "https://www.instagram.com/reel/abc123/")
            .put("attachments", JSONArray().put(clip))
            .put(VideoKnowledgeKey, JSONObject().put("clip", JSONObject().put("sha256", sha)
                .put("lines", JSONArray().put(JSONObject().put("f", true).put("t", 4000).put("x", text))))))
        val assessment = entry.librarianAssessment(setOf("Кулинария"), emptyMap(), catalogTags = listOf("Хлеба", "fyp"))
        assertEquals("Кулинария", assessment.proposal?.topic)
        assertTrue(assessment.proposal?.evidence.orEmpty().contains("Кадры"))
        assertEquals(listOf("Хлеба"), assessment.suggestedTags)
        assertEquals(CaptureDestination.Library, assessment.destination)
        assertFalse(entry.importAiExcerpt(true).contains("хлеба"))
        entry.json.put("recoveryTopicEdited", true)
        assertNull(entry.librarianAssessment(setOf("Кулинария"), emptyMap()).proposal)
    }
}
