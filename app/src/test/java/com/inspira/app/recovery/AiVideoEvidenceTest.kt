package com.inspira.app.recovery

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withTimeout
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

    @Test fun ignoresNoiseInReportAndPrefersSpeechOverFrameTextInChapters() {
        val noisy = AiFrameText(3_000, "25\nгIIН1ваО8ц3О4ИИ4И\n|!..|\nУстановить программу")
        val duplicate = AiFrameText(4_000, "Очередная длинная надпись для проверки приоритета речи")
        val scan = AiFrameScan(4, 0, listOf(noisy, duplicate, AiFrameText(6000, "!!!!\nA\n0")))
        val evidence = AiVideoEvidence(12_000, speech, scan, null, null)
        assertEquals("Установить программу", noisy.usefulText)
        assertTrue(noisy.text.contains("гIIН"))
        assertEquals(listOf(AiVideoChapter(7000, "Речь автора")), evidence.chapters())
        assertTrue(scan.coverage().contains("сомнительных кадров: 1"))
        val result = aiVideoEvidenceResult(entry, video, evidence)
        assertFalse(result.text.contains("гIIН"))
        assertFalse(result.sources.single().videoMarks.any { it.timeMs == 6000L })
        assertTrue(result.text.contains("Речь автора"))
        assertTrue(listOf("UI", "Qwen", "3,14%", "A‑12", "a != b", "Скачайте файл").all(::readableVideoOcrLine))
    }

    @Test fun savedAnalysisSurvivesReloadAndChatUsesTheBoundVideoInsteadOfCaption() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Context>()
        LibraryStore(app).use { store ->
            val second = JSONObject(video.toString()).put("id", "other").put("sha256", "b".repeat(64))
            val material = LibraryEntry(JSONObject(entry.json.toString())
                .put("originalText", "Только подпись публикации").put("attachments", JSONArray(listOf(video, second))))
            store.upsert(material)
            val inputSource = aiCenterSource(material, AiVideoEvidenceKind, "", video)
            val jobs = AiJobStore(store, Dispatchers.Default)
            val input = AiJobInput(AiCenterTask.Video, AiJobKind.VideoLocal, listOf(inputSource.reference()))
            val execution = jobs.start(input) {
                aiJobVideoOutcome(material, video, AiVideoEvidence(12_000, speech, frames, null, null))
            }
            withTimeout(10_000) { execution.completion.await() }
            val quick = jobs.start(input) {
                aiJobVideoOutcome(material, video, AiVideoEvidence(12_000, null, frames, null, null, level = AiVideoLevel.Quick))
            }
            withTimeout(10_000) { quick.completion.await() }
            store.aiJobs.refresh()
            val reread = checkNotNull(store.find(material.id))
            val context = resolveMaterialAiContext(reread, store, video.text("id"), audio = { MaterialAudio.Unknown })
            assertTrue(context.source?.text?.contains("Речь автора") == true)
            assertTrue(context.source?.text?.contains("Надпись") == true)
            assertFalse(context.source?.text?.contains("Только подпись публикации") == true)
            val reference = checkNotNull(context.videoAnalysisSource).reference()
            assertNotNull(store.verifiedPreparedVideoExcerpt(reread, reference))
            assertNull(resolveMaterialAiContext(reread, store, "other", audio = { MaterialAudio.Unknown }).videoAnalysisSource)
            assertNull(store.verifiedPreparedVideoExcerpt(reread, reference.put("attachmentId", "other")))
            assertTrue(store.saveVideoTranscript(reread.id, "video", video.text("sha256"), parseAiTranscript("Проверенная речь")))
            val edited = resolveMaterialAiContext(checkNotNull(store.find(reread.id)), store, "video", audio = { MaterialAudio.Unknown })
            val body = checkNotNull(edited.source).text
            assertTrue(body.contains("Проверенная речь"))
            assertTrue(body.contains("Надпись"))
            assertFalse(body.contains("Речь автора"))
            val combined = checkNotNull(edited.videoAnalysisSource)
            assertEquals(body, combined.excerpt)
            val updated = checkNotNull(store.find(reread.id))
            assertEquals(body, store.verifiedPreparedVideoExcerpt(updated, combined.reference()))
            assertTrue(aiVideoReferenceMarks(combined.reference(), video).any { it.frame })
            val turn = RecoveryAiTurn("Вопрос", "Результат", references = listOf(combined))
            val note = checkNotNull(store.find(store.saveContextualAiTurn(turn)))
            assertEquals(updated.id, resolveAiCenterReference(note.aiCenterReferences().single(), listOf(updated)))
            assertTrue(store.saveVideoTranscript(updated.id, "video", video.text("sha256"), parseAiTranscript("Вторая версия")))
            assertNull(currentAiReferenceExcerpt(combined.reference(), checkNotNull(store.find(updated.id))))
        }
    }
    @Test fun alignsSubtitlesWithSpeechWithoutRepeatingThemOrLosingFrameCommands() {
        val scan = AiFrameScan(3, 0, listOf(
            AiFrameText(7500, "Речь автора\nКоманда: git status"),
            AiFrameText(8000, "Команда: git status\n!!!"),
            AiFrameText(13000, "git push")))
        val evidence = AiVideoEvidence(12000, speech, scan, null, null, level = AiVideoLevel.Deep)
        val result = aiVideoEvidenceResult(entry, video, evidence)
        assertEquals(listOf(AiVideoChapter(7500, "Команда: git status", true)), evidence.commands())
        assertTrue(result.text.contains("На экране · около 0:07"))
        assertFalse(result.text.contains("около 0:07\nРечь автора"))
        assertFalse(result.text.contains("git push"))
        assertEquals(listOf(AiVideoMark(7000, false), AiVideoMark(7500, true)), result.sources.single().videoMarks)
        assertTrue(evidence.copy(startMs = 12000).isPartial())
    }

    @Test fun navigatesByTopicAndExplicitTransitionsRatherThanClockBuckets() {
        val transcript = ParsedTranscript(TranscriptFormat.PLAIN, listOf(
            TranscriptCue(16000, 19000, "Подготовка фотографии редактором"),
            TranscriptCue(19000, 21000, "Коррекция фотографии редактором"),
            TranscriptCue(22000, 24000, "Шаг 2. Экспорт фотографии"),
            TranscriptCue(31000, 34000, "Настройка звуковой дорожки проекта"),
            TranscriptCue(35000, 37000, "Промпт: создай план монтажа")))
        val evidence = AiVideoEvidence(40000, transcript, null, null, "Нет кадров", level = AiVideoLevel.Deep)
        assertEquals(listOf(16000L, 22000L, 31000L), evidence.chapters().map { it.timeMs })
        assertEquals(transcriptVideoChapters(transcript), evidence.chapters())
        assertEquals("Промпт: создай план монтажа", evidence.commands().single().text)
    }
}
