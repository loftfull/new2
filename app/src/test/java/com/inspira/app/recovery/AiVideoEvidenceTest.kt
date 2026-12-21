package com.inspira.app.recovery

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AiVideoEvidenceTest {
    private val video = JSONObject().put("id", "video").put("sha256", "a".repeat(64)).put("mimeType", "video/mp4")
    private val entry = LibraryEntry(JSONObject().put("id", "post").put("title", "Видео"))
    private val speech = ParsedTranscript(TranscriptFormat.PLAIN, listOf(TranscriptCue(7000, 9000, "Речь автора")))
    private val frames = AiFrameScan(3, 0, listOf(AiFrameText(2000, "Надпись")))

    @Test fun mergesDistinctEvidenceInTimelineAndKeepsSource() = runBlocking {
        val stages = mutableListOf<String>()
        val inspected = inspectAiVideo(12_000, onStage = { stages.add(it) }, { speech }, { frames })
        val result = aiVideoEvidenceResult(entry, video, inspected)
        assertEquals(listOf("Распознаём речь", "Распознаём кадры"), stages)
        assertEquals("Локальный анализ · речь и кадры", result.engine)
        assertTrue(result.text.indexOf("Надпись") in 0 until result.text.indexOf("Речь автора"))
        assertTrue(result.text.contains("Кадр · около 0:02"))
        assertEquals("video", result.sources.single().attachmentId)
        assertEquals(AiVideoEvidenceKind, result.sources.single().kind)
    }

    @Test fun oneUnavailableTrackKeepsOtherTrackButCancellationStopsBoth() = runBlocking {
        val inspected = inspectAiVideo(12_000, recognizeSpeech = { error("Нет речи") }, recognizeFrames = { frames })
        val result = aiVideoEvidenceResult(entry, video, inspected)
        assertTrue(result.text.contains("Нет речи"))
        assertTrue(result.text.contains("Надпись"))
        assertTrue(result.engine.contains("частичный результат"))
        var frameRuns = 0
        try {
            inspectAiVideo(12_000, recognizeSpeech = { throw CancellationException() }, recognizeFrames = { frameRuns++; frames })
            fail("Expected cancellation")
        } catch (_: CancellationException) { assertEquals(0, frameRuns) }
    }
}
