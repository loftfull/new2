package com.inspira.app.recovery

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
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
        .put("durationMs", 370_000)
    private val entry = LibraryEntry(JSONObject().put("id", "post").put("title", "Видео")
        .put("attachments", JSONArray().put(video)))
    private val speech = ParsedTranscript(TranscriptFormat.PLAIN, listOf(TranscriptCue(7000, 9000, "Речь автора")))
    private val frames = AiFrameScan(3, 0, listOf(AiFrameText(2000, "Надпись")))

    @Test fun mergesDistinctEvidenceInTimelineAndKeepsSource() = runBlocking {
        val stages = mutableListOf<String>()
        val inspected = inspectAiVideo(12_000, onStage = { stages.add(it) }, { speech }, { frames })
        val result = aiVideoEvidenceResult(entry, video, inspected)
        assertEquals(listOf("Распознаём речь", "Распознаём кадры"), stages)
        assertEquals("Локальный анализ · речь и выборочные кадры", result.engine)
        assertTrue(result.text.indexOf("### Кадр · около 0:02\nНадпись") in
            0 until result.text.indexOf("### Речь · 0:07\nРечь автора"))
        assertTrue(result.text.contains("Кадр · около 0:02"))
        assertEquals("video", result.sources.single().attachmentId)
        assertEquals(AiVideoEvidenceKind, result.sources.single().kind)
        assertEquals(listOf(AiVideoMark(2000, true), AiVideoMark(7000, false)), result.sources.single().videoMarks)
    }

    @Test fun reportsPartialResultEvenWhenBothTracksYieldTextIfFrameOcrFailed() = runBlocking {
        val inspected = inspectAiVideo(12_000, recognizeSpeech = { speech }, recognizeFrames = {
            AiFrameScan(3, 1, frames.frames, extracted = 3)
        })
        val result = aiVideoEvidenceResult(entry, video, inspected)
        assertEquals("Локальный анализ · частичный результат", result.engine)
        assertTrue(result.text.contains("Выбранный участок"))
        assertTrue(result.text.contains("извлечено 3 из 3 кадров · с текстом: 1 · ошибок: 1"))
    }

    @Test fun marksIncompleteDecodedAudioAsPartialWithoutPenalizingQuickMode() {
        val measured = AiVideoEvidence(12_000, speech, frames, null, null,
            audioCoverage = AiAudioCoverage(4_000, 0, 4_000, 1))
        assertTrue(measured.isPartial())
        assertEquals("Локальный анализ · частичный результат", aiVideoEvidenceResult(entry, video, measured).engine)
        assertFalse(measured.copy(level = AiVideoLevel.Quick, transcript = null).isPartial())
    }

    @Test fun contiguousVideoWindowsIncludeTheShortFinalSection() {
        assertEquals(0L, aiVideoWindowCount(0))
        assertEquals(1L, aiVideoWindowCount(LocalSpeechPreviewMs))
        assertEquals(3L, aiVideoWindowCount(361_000))
        assertEquals(AiVideoWindow(180_000, 360_000), aiVideoWindow(361_000, 1))
        assertEquals(AiVideoWindow(360_000, 361_000), aiVideoWindow(361_000, 2))
        assertThrows(IllegalArgumentException::class.java) { aiVideoWindow(361_000, 3) }
    }

    @Test fun savesAbsoluteMarksAndRejectsChangedVideoAndInvalidMarks() = runBlocking {
        val source = inspectAiVideo(10_000, recognizeSpeech = {
            ParsedTranscript(TranscriptFormat.PLAIN, listOf(TranscriptCue(365_321, 367_000, "Поздняя реплика")))
        }, recognizeFrames = {
            AiFrameScan(3, 0, listOf(AiFrameText(362_000, "Кадр"), AiFrameText(370_000, "Вне участка")))
        }).copy(startMs = 360_000)
        val result = aiVideoEvidenceResult(entry, video, source)
        assertTrue(result.text.contains("6:00–6:10"))
        assertFalse(result.text.contains("Вне участка"))
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = LibraryStore(context)
        try {
            store.upsert(entry)
            val saved = store.saveAiCenterResult(result, "${result.text}\n\nМоя запись.")
            val ref = checkNotNull(store.find(saved)).aiCenterReferences().single()
            val marks = listOf(AiVideoMark(362_000, true), AiVideoMark(365_321, false))
            assertEquals(marks, aiVideoReferenceMarks(ref, video))
            assertEquals(AiCenterReferenceTarget(entry.id, "video"), resolveAiCenterReferenceTarget(ref, listOf(entry)))
            assertNull(resolveAiCenterReferenceTarget(ref, emptyList()))
            val replaced = JSONObject(video.toString()).put("sha256", "b".repeat(64))
            val changedEntry = LibraryEntry(JSONObject(entry.json.toString()).put("attachments", JSONArray().put(replaced)))
            assertNull(resolveAiCenterReferenceTarget(ref, listOf(changedEntry)))
            assertTrue(aiVideoReferenceMarks(ref, replaced).isEmpty())
            ref.getJSONArray("videoMarks").put(JSONObject().put("timeMs", 371_000).put("frame", true))
                .put(JSONObject().put("timeMs", "4000").put("frame", true))
                .put(JSONObject().put("timeMs", -1).put("frame", false))
            assertEquals(marks, aiVideoReferenceMarks(ref, video))
            ref.remove("videoMarks")
            assertEquals(AiCenterReferenceTarget(entry.id), resolveAiCenterReferenceTarget(ref, listOf(entry)))
        } finally { store.close() }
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
