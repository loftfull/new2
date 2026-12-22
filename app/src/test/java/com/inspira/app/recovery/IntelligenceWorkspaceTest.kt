package com.inspira.app.recovery

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [35])
class IntelligenceWorkspaceTest {
    @Test fun mixedCarouselKeepsGalleryOrderAndPrivateOcrStaysLocal() {
        val text = "Диагноз. Препарат. Сначала затем. Выручка 10 ₽. Прибыль 2 ₽."
        val image = JSONObject().put("id","image").put("mimeType","image/png").put("role","CONTENT").put("sha256","a".repeat(64))
        val movie = JSONObject().put("id","movie").put("mimeType","video/mp4").put("role","CONTENT").put("sha256","b".repeat(64))
        val entry = LibraryEntry(JSONObject().put("id","mixed").put("attachments",org.json.JSONArray().put(movie).put(image))
            .put("recoveryMediaOcr",JSONObject().put("image",JSONObject().put("sha256",image.getString("sha256")).put("text",text))))
        assertEquals(2, requireNotNull(materialMetrics(entry)).sources.single().mediaPosition)
        assertTrue(sensitiveMediaExcerpt(text))
        assertTrue(sensitiveMediaExcerpt("Шаг 1. Шаг 2. Номер договора"))
        assertFalse(sensitiveMediaExcerpt("Инструкция по фотографии"))
        assertFalse(entry.importAiExcerpt(true).contains("Диагноз"))
    }

    @Test fun neuralGraphSuggestionsStayInScopeAndNeverInventCitations() {
        fun entry(id: String) = LibraryEntry(JSONObject().put("id", id).put("originalText", id))
        fun source(id: String) = AiCenterSource(id, id, "", "Заметка", id)
        val center = entry("center")
        val graph = AiConnectionGraph(listOf(center, entry("neighbor"), entry("weak")), TagAliases(), emptySet())
        val edges = graph.mergeNeuralEdges(center, source("center"), emptyList(), listOf(
            source("foreign") to .99f, source("neighbor") to .86f, source("neighbor") to .85f,
            source("weak") to .52f, source("center") to 1f))
        assertEquals(listOf("neighbor"), edges.map { it.entry.id })
        assertTrue(graph.referencePath("center", "neighbor").isEmpty())
    }

    @Test fun uncertainSpeechKeepsOriginalAndTimestamps() {
        val tokens = listOf("включите", "этот", "режим", "сейчас", "затем", "продолжите")
        val words = tokens.mapIndexed { i, word -> JSONObject().put("word", word).put("start", i * .5)
            .put("end", i * .5 + .25).put("conf", if (i == 2) .52 else .98) }
        val cues = speechReviewCues(words, 10_000, 10_000, 20_000)
        assertEquals(2, cues.size)
        assertEquals(12_000L, cues.last().startMs)
        assertEquals(listOf("режим"), cues.first().reviewWords)
        assertEquals(tokens.joinToString(" "), cues.joinToString(" ") { it.text })
        assertEquals(cues, parsedTranscript(transcriptJson(ParsedTranscript(TranscriptFormat.PLAIN, cues)))!!.cues)
    }

    @Test fun semanticCandidatesPreserveExplicitScopeAndBestExactResult() {
        fun source(id: String) = AiCenterSource(id, id, "", "Заметка", id)
        val results = fuseResearchResults(listOf(source("direct"), source("secondary")), listOf(
            source("foreign") to .99f, source("direct") to .92f, source("other") to .83f,
            source("noise") to .3f, source("nan") to Float.NaN), setOf("direct", "secondary", "other", "noise", "nan"))
        assertEquals(listOf("direct", "other", "secondary"), results.map { it.id })
    }

    @Test fun caseSensitiveWordPiecesKeepSpecialTokensAndLimit() {
        val vocab = mapOf("При" to 8, "##вет" to 9, "!" to 11)
        assertArrayEquals(longArrayOf(2,8,9,11,1,3), wordPieces("Привет! привет", vocab))
        assertEquals(128, wordPieces("Привет ".repeat(300), vocab).size)
    }

    @Test fun financeRequiresContentAndAvoidsWeakClassification() {
        assertNull(detectMaterialAiSubject("Прибыль", false))
        val subject = detectMaterialAiSubject("Рентабельность = Прибыль / Выручка", false)
        assertEquals(MaterialAiSubject.Finance, subject)
        val actions = contextualMaterialActions(MaterialAiCapabilities(subject = subject, existingScan = true))
        assertTrue(actions.map { it.action }.containsAll(listOf(MaterialAiAction.Metrics, MaterialAiAction.Formulas, MaterialAiAction.Table)))
        assertFalse(contextualMaterialActions(MaterialAiCapabilities(subject = subject, localPhoto = true))
            .any { it.action == MaterialAiAction.Metrics })
    }

    @Test fun metricExtractionKeepsUnitsAndRejectsFabricatedNumbers() {
        val rows = slideMetrics(3, "Выручка 12 000 ₽. Прибыль 2 000 ₽. Маржа: 16,7%\nROI = Прибыль / Затраты")
        assertEquals(listOf("12 000 ₽", "2 000 ₽", "16,7%", "= Прибыль / Затраты"), rows.map { it.value })
        assertTrue(rows.all { it.slide == 3 })
        assertTrue(slideMetrics(1, "Выручка выросла, прибыль не раскрыта").isEmpty())
    }
}
