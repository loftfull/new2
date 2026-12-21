package com.inspira.app.recovery

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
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
class AiJobStoreTest {
    @Test fun interruptedCloudJobsDoNotResumeAndHistoryIsProjectScoped() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val profile = "11111111-1111-4111-8111-111111111111"
        val another = "22222222-2222-4222-8222-222222222222"
        LibraryStore(app, projectId = profile).use { store ->
            val input = JSONObject().put("task", AiCenterTask.Summary.name).put("kind", AiJobKind.Cloud.name)
                .put("materialIds", JSONArray().put("material"))
            store.writableDatabase.execSQL("INSERT INTO ai_processing_jobs(id,state,input,updated_at) VALUES(?,?,?,?)",
                arrayOf<Any>("orphan", AiJobState.Running.name, input.toString(), 1L))
        }
        LibraryStore(app, projectId = profile).use { store ->
            store.aiJobs.refresh()
            val orphan = store.aiJobs.records.value.single()
            assertEquals(AiJobState.Interrupted, orphan.state)
            assertTrue(orphan.diagnostic.contains("Подтвердите"))
            assertNull(orphan.result)
        }
        LibraryStore(app, projectId = another).use { store ->
            store.aiJobs.refresh()
            assertTrue(store.aiJobs.records.value.isEmpty())
        }
    }

    @Test fun queuePersistsPartialResultsAndDoesNotReplayCancelledWork() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Context>()
        lateinit var completedId: String
        val profile = "33333333-3333-4333-8333-333333333333"
        LibraryStore(app, projectId = profile).use { store ->
            withTimeout(10_000) {
                val jobs = AiJobStore(store, Dispatchers.Default)
                val id = store.saveSharedContent("Путь настройки OCR", JSONArray())
                val entry = checkNotNull(store.find(id))
                val source = aiCenterSource(entry, "Фрагмент текста", aiCenterMaterialText(entry), excerptStart = 0)
                val input = AiJobInput(AiCenterTask.Compare, AiJobKind.Research, listOf(source.reference()))
                val running = CompletableDeferred<Unit>()
                val release = CompletableDeferred<Unit>()
                val completed = jobs.start(input) {
                    running.complete(Unit)
                    release.await()
                    AiJobOutcome(AiCenterResult(input.task, "Один источник [1]", listOf(source), "Локальный подбор"), true)
                }
                completedId = completed.id
                running.await()
                LibraryStore(app, projectId = profile).use { duplicate ->
                    duplicate.aiJobs.refresh()
                    assertEquals(AiJobState.Running, duplicate.aiJobs.records.value.single().state)
                }
                val queued = jobs.start(input) { error("Задача была отменена в очереди") }
                assertEquals(AiJobState.Queued, jobs.records.value.first { it.id == queued.id }.state)
                jobs.cancel(queued.id)
                release.complete(Unit)
                completed.completion.await()
                queued.completion.join()
                assertEquals(AiJobState.Cancelled, jobs.records.value.first { it.id == queued.id }.state)
            }
        }
        LibraryStore(app, projectId = profile).use { store ->
            store.aiJobs.refresh()
            val result = store.aiJobs.records.value.first { it.id == completedId }
            assertEquals(AiJobState.Partial, result.state)
            val citation = checkNotNull(result.result).sources.single().reference()
            assertTrue(citation.optInt("excerptLength") > 0)
            assertEquals(result.input.materialIds.single(), resolveAiCenterReference(citation,
                listOf(checkNotNull(store.find(result.input.materialIds.single())))))
        }
    }

    @Test fun hybridSearchFindsRelatedConceptsAndNeverUsesVideoDescriptionAsTranscript() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        LibraryStore(app).use { store ->
            val local = store.saveSharedContent("Tesseract читает отсканированный документ", JSONArray())
            val video = store.saveUrl("https://youtu.be/dQw4w9WgXcQ")
            store.edit(video) { it.put("title", "OCR для сканов").put("originalText", "Распознавание текста") }
            val scoped = setOf(local, video)
            assertEquals(listOf(local), store.selectResearchSources("распознавание текста", scoped).map(AiCenterSource::id))
            assertTrue(store.saveVideoTranscript(video, null, null, parseAiTranscript("WEBVTT\n\n00:00:00.000 --> 00:00:03.000\nTesseract читает текст"),
                "https://youtu.be/dQw4w9WgXcQ"))
            val source = store.selectResearchSources("Tesseract", scoped).first { it.id == video }
            assertEquals("Транскрипция", source.kind)
            assertTrue(source.excerpt.contains("Tesseract"))
            assertEquals(listOf(AiVideoMark(0, false)), source.videoMarks)
            assertEquals(video, resolveAiCenterReference(source.reference(), listOf(checkNotNull(store.find(video)))))
            assertEquals(setOf(1), usedResearchCitations(verifiedResearchAnswer("Тезис [1], ссылка [99]", listOf(source)), 1))
        }
    }
}
