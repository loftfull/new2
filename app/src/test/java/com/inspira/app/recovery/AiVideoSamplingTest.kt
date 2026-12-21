package com.inspira.app.recovery

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AiVideoSamplingTest {
    @Test fun sceneBoundariesFillTheBudgetAlongsideTimelineAnchors() {
        val probes = (0 until 24).map { index ->
            AiSceneProbe(900 + index * 1_000L, IntArray(24) { if (index < 6) 28 else if (index < 18) 190 else 40 })
        }
        val selected = aiVideoScenePositions(probes, startMs = 0, durationMs = 24_000, limit = 6)
        assertTrue(6_900L in selected)
        assertTrue(18_900L in selected)
        assertEquals(selected.distinct().sorted(), selected)
        assertTrue(selected.size <= 6)
        val static = probes.map { it.copy(luminance = IntArray(24) { 28 }) }
        assertEquals(2, aiVideoScenePositions(static, 0, 24_000, 6).size)
    }

    @Test fun ocrDuplicateKeyNormalizesWhitespaceAndUnicodeButPreservesNumbersAndCodePunctuation() {
        assertEquals(aiVideoOcrKey(" Роль   И\u0306 "), aiVideoOcrKey("Роль Й"))
        assertNotEquals(aiVideoOcrKey("Доза 1,5"), aiVideoOcrKey("Доза 15"))
        assertNotEquals(aiVideoOcrKey("a == b"), aiVideoOcrKey("a != b"))
        assertNotEquals(aiVideoOcrKey("UserId"), aiVideoOcrKey("userId"))
        assertEquals(listOf("pинит"), aiVideoOcrReviewTokens("pинит · ринит · API · 0,05%"))
    }

    @Test fun quickModeSkipsSpeechAndCoverageCountsPcmWithoutFillingGaps() = runBlocking {
        val stages = mutableListOf<String>()
        val inspected = inspectAiVideo(12_000, onStage = { stages.add(it) },
            recognizeSpeech = { error("Quick should skip speech") },
            recognizeFrames = { AiFrameScan(3, 0, emptyList()) }, includeSpeech = false).copy(level = AiVideoLevel.Quick)
        assertEquals(listOf("Распознаём кадры"), stages)
        assertTrue(inspected.audioCoverageLabel().contains("не анализировалась"))
        assertTrue(inspected.frameCoverageLabel().contains("Выборочная проверка"))
        val tracker = AiAudioCoverageTracker()
        tracker.add(1_500_000, 3_000_000)
        tracker.add(2_900_000, 4_000_000)
        tracker.add(9_000_000, 10_000_000)
        assertEquals(AiAudioCoverage(3_500, 1_500, 10_000, 2), tracker.result())
        val coverage = inspected.copy(level = AiVideoLevel.Deep, audioCoverage = tracker.result())
        assertTrue(coverage.audioCoverageLabel().contains("декодировано 3,5 с из 12 с"))
        assertTrue(coverage.audioCoverageLabel().contains("участков аудио: 2"))
    }

    @Test fun chapterSelectionAndInstructionsUseRecognizedEvidenceOnly() {
        val transcript = ParsedTranscript(TranscriptFormat.PLAIN, listOf(
            TranscriptCue(1_000, 2_000, "Шаг 1. Откройте редактор"),
            TranscriptCue(11_000, 12_000, "Затем нажмите кнопку"),
            TranscriptCue(68_000, 70_000, "Реплика вне участка"),
        ))
        val frames = AiFrameScan(3, 0, listOf(AiFrameText(20_000, "Подсказка интерфейса")))
        val evidence = AiVideoEvidence(32_000, transcript, frames, null, null, level = AiVideoLevel.Deep)
        assertEquals(listOf(1_000L, 20_000L), evidence.chapters().map(AiVideoChapter::timeMs))
        assertEquals(listOf(1_000L, 11_000L), evidence.instructions().map(AiVideoChapter::timeMs))
    }
}
