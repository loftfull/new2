package com.inspira.app.recovery

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AiTranscriptTest {
    private lateinit var store: LibraryStore
    private lateinit var context: Context
    @Before fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase("recovery-library.db")
        store = LibraryStore(context)
    }
    @After fun cleanup() { store.close(); context.deleteDatabase("recovery-library.db") }

    @Test fun whisperDraftsKeepOriginalTimesAndResolveInStudioAfterReopen() {
        val fixtures = System.getenv("KH_WHISPER_VTT")
        org.junit.Assume.assumeTrue("Requires local whisper.cpp output", fixtures != null)
        val files = java.io.File(checkNotNull(fixtures)).listFiles().orEmpty().filter { it.extension == "vtt" }
        assertTrue(files.isNotEmpty())
        for (file in files) {
            val draft = parseAiTranscript(file.readText())
            assertEquals(TranscriptFormat.WEBVTT, draft.format)
            assertTrue(draft.cues.size > 1)
            assertTrue(draft.cues.all { it.startMs != null && it.endMs != null && it.endMs > it.startMs })
            val id = store.saveUrl("https://www.instagram.com/reel/${file.nameWithoutExtension}/")
            val sha = aiCenterHash(file.name)
            store.edit(id) { it.put("attachments", JSONArray().put(JSONObject().put("id", "clip")
                .put("mimeType", "video/mp4").put("role", "CONTENT").put("sha256", sha))) }
            assertTrue(store.saveVideoTranscript(id, "clip", sha, draft))
            store.close()
            store = LibraryStore(context)
            val restored = checkNotNull(store.find(id))
            assertEquals(draft.cues, restored.availableVideoTranscript("clip")?.cues)
            val term = researchTerms(draft.text).first { it.length >= 5 }
            assertTrue(id in store.search(term))
            val source = store.selectResearchSources(term, setOf(id)).single()
            assertEquals(id, resolveAiCenterReference(source.reference(), listOf(restored)))
            assertTrue(source.videoMarks.any { mark -> draft.cues.any { it.startMs == mark.timeMs } })
            println("VTT clip=${file.nameWithoutExtension} cues=${draft.cues.size} marks=${source.videoMarks.size}")
        }
    }

    @Test fun srtPreservesTimingAndRemovesSubtitleMarkupWithoutChangingWords() {
        val result = parseAiTranscript("\uFEFF1\r\n00:00:01,250 --> 00:00:03,500\r\n<b>Привет</b> &amp; welcome\r\nвсем\r\n\r\n2\r\n00:01:05,000 --> 00:01:07,000\r\nВторая тема")
        assertEquals(TranscriptFormat.SRT, result.format)
        assertEquals("Привет & welcome\nвсем\n\nВторая тема", result.text)
        assertEquals(1250L, result.cues.first().startMs)
        assertEquals(3500L, result.cues.first().endMs)
        assertEquals(listOf(1250L, 65000L), transcriptChapters(result).map { it.startMs })
    }

    @Test fun webVttSkipsHeadersNotesAndStylesAndKeepsCueStart() {
        val result = parseAiTranscript("WEBVTT\nKind: captions\n\nSTYLE\n::cue { color: lime }\n\nNOTE not spoken\ncomment\n\nintro\n00:02.500 --> 00:04.000 align:start\n<v Speaker><c.green>Текст</c></v>\n\n00:04.000 --> 00:05.000\nСледующая строка")
        assertEquals(TranscriptFormat.WEBVTT, result.format)
        assertEquals("Текст\n\nСледующая строка", result.text)
        assertEquals(2500L, result.cues.first().startMs)
    }

    @Test fun plainTimestampLinesAreRecognizedWithoutInventedTimesForProse() {
        val timed = parseAiTranscript("[0:03] Первая мысль\n1:04\nСледующая мысль")
        assertEquals(listOf(3000L, 64000L), timed.cues.map { it.startMs })
        assertEquals("Первая мысль\n\nСледующая мысль", timed.text)
        val prose = parseAiTranscript("Обычный текст без времени.\n\nВторой абзац.")
        assertTrue(prose.cues.all { it.startMs == null })
        assertTrue(transcriptChapters(prose).isEmpty())
        assertEquals("Шаг A --> шаг B", parseAiTranscript("Шаг A --> шаг B").text)
    }

    @Test fun malformedTimingAndOversizeAreRejectedRatherThanSilentlyTruncated() {
        for (raw in listOf("", "1\n00:00:05,000 --> 00:00:03,000\nНеверно", "WEBVTT\n\n00:99.000 --> 01:00.000\nНеверно", "a".repeat(300_000))) {
            assertThrows(IllegalArgumentException::class.java) { parseAiTranscript(raw) }
        }
    }

    @Test fun transcriptIsBoundToVideoBytesAndOlderVersionsRemainAvailable() {
        val id = store.saveUrl("https://www.instagram.com/reel/TranscriptVideo/")
        val sha = "a".repeat(64)
        store.edit(id) { it.put("attachments", JSONArray().put(JSONObject().put("id", "video").put("mimeType", "video/mp4").put("role", "CONTENT").put("sha256", sha))) }
        assertTrue(store.saveVideoTranscript(id, "video", sha, parseAiTranscript("Первая версия")))
        val original = checkNotNull(store.find(id))
        val reference = aiCenterSource(original, "Транскрипция", "Первая версия", original.visualAttachments.single()).reference()
        assertEquals(id, resolveAiCenterReference(reference, listOf(original)))
        assertTrue(store.saveVideoTranscript(id, "video", sha, parseAiTranscript("Вторая версия")))
        assertNull(resolveAiCenterReference(reference, listOf(checkNotNull(store.find(id)))))
        assertEquals(2, store.find(id)!!.videoTranscripts("video").size)
        assertEquals("Вторая версия", store.find(id)!!.availableVideoTranscript("video")!!.text)
        assertFalse(store.saveVideoTranscript(id, "video", "b".repeat(64), parseAiTranscript("Устаревший результат")))
        store.edit(id) { it.put("note", "Личная заметка") }
        assertEquals("Личная заметка", store.find(id)!!.note)
        store.setDeleted(id, true)
        assertFalse(store.saveVideoTranscript(id, "video", sha, parseAiTranscript("Поздний результат")))
    }

    @Test fun urlOnlyTranscriptRequiresSameCanonicalVideoUrl() {
        val url = "https://www.youtube.com/watch?v=abcdefghijk"
        val id = store.saveUrl(url)
        assertTrue(store.saveVideoTranscript(id, null, null, parseAiTranscript("Ручной транскрипт"), expectedSourceUrl = url))
        assertEquals("Ручной транскрипт", store.find(id)!!.availableVideoTranscript(null)!!.text)
        assertFalse(store.saveVideoTranscript(id, null, null, parseAiTranscript("Другое видео"), expectedSourceUrl = "https://youtu.be/12345678901"))
    }

    @Test fun existingTranscriptCandidatesNeverBorrowOtherAttachmentsText() {
        val entry = LibraryEntry(JSONObject().put("sourceUrl", "https://youtu.be/abcdefghijk")
            .put("attachments", JSONArray().put(JSONObject().put("id", "v1").put("role", "CONTENT").put("mimeType", "video/mp4").put("sha256", "a".repeat(64)).put("transcript", "Первое видео"))
                .put(JSONObject().put("id", "v2").put("role", "CONTENT").put("mimeType", "video/mp4").put("sha256", "b".repeat(64))))
            .put("transcript", "Непривязанный старый текст"))
        assertEquals("Первое видео", entry.availableVideoTranscript("v1")!!.text)
        assertNull(entry.availableVideoTranscript("v2"))
        assertNull(entry.availableVideoTranscript(null))
    }
}
