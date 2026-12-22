package com.inspira.app.recovery

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.*
import org.json.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VideoKnowledgeTest {
    @Test fun searchAndCitationsSurviveJournalPruningAndRespectManualCorrections() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val video = JSONObject().put("id", "video").put("sha256", "a".repeat(64)).put("mimeType", "video/mp4")
        val entry = LibraryEntry(JSONObject().put("id", "post").put("title", "Видео").put("attachments", JSONArray().put(video)))
        LibraryStore(app).use { store ->
            store.upsert(entry)
            val input = AiJobInput(AiCenterTask.Video, AiJobKind.VideoLocal,
                listOf(aiCenterSource(entry, AiVideoEvidenceKind, "", video).reference()))
            val jobs = AiJobStore(store, Dispatchers.Default)
            val speech = ParsedTranscript(TranscriptFormat.PLAIN, listOf(TranscriptCue(7000, 9000, "Регулировка микроскопа")))
            val frames = AiFrameScan(3, 0, listOf(AiFrameText(2000, "Настройка окуляра")))
            for (part in listOf(AiVideoEvidence(12000, speech, null, null, null), AiVideoEvidence(12000, null, frames, null, null))) {
                val job = jobs.start(input) { aiJobVideoOutcome(entry, video, part) }
                withTimeout(15000) { job.completion.await() }
            }
            store.aiJobs.refresh()
            val source = checkNotNull(store.preparedVideoSource(checkNotNull(store.find(entry.id)), video))
            assertTrue(source.excerpt.contains("микроскопа") && source.excerpt.contains("окуляра"))
            assertEquals(AiIndexedVideoKind, source.kind)
            store.writableDatabase.delete("ai_processing_jobs", null, null)
        }
        LibraryStore(app).use { store ->
            val post = checkNotNull(store.find("post"))
            assertTrue(post.boundTopicSpeech().isEmpty())
            assertTrue(store.search("микроскопа").contains("post"))
            assertTrue(store.search("окуляра").contains("post"))
            val ref = store.selectResearchSources("окуляра", setOf("post")).single().reference()
            assertTrue(store.selectResearchSources("окуляра", setOf("other")).isEmpty())
            assertNotNull(currentAiReferenceExcerpt(ref, post))
            assertTrue(aiVideoReferenceMarks(ref, video).contains(AiVideoMark(2000, true)))
            assertNotNull(store.preparedVideoSource(post, video))
            assertNull(currentAiReferenceExcerpt(JSONObject(ref.toString()).put("attachmentId", "alias"), post))
            assertTrue(store.saveVideoTranscript("post", "video", video.text("sha256"), parseAiTranscript("Проверенный текст")))
            assertEquals("Транскрипция", store.find("post")?.defaultResearchSource()?.kind)
            assertFalse("post" in store.search("микроскопа"))
            assertTrue("post" in store.search("окуляра"))
            assertNull(currentAiReferenceExcerpt(ref, checkNotNull(store.find("post"))))
            store.edit("post") { it.getJSONArray("attachments").getJSONObject(0).put("sha256","b".repeat(64)) }
            assertFalse("post" in store.search("окуляра"))
        }
    }
}
