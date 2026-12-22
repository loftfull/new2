package com.inspira.app.recovery

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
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
    @Test fun savingTheSameJournalResultConcurrentlyReturnsOneNote() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Context>()
        LibraryStore(app).use { store ->
            val jobs = AiJobStore(store, Dispatchers.Default)
            val id = store.saveSharedContent("Сведения о PDF", JSONArray())
            val source = checkNotNull(store.find(id)).defaultResearchSource()!!
            val input = AiJobInput(AiCenterTask.Summary, AiJobKind.Cloud, listOf(source.reference()))
            val execution = jobs.start(input) {
                AiJobOutcome(AiCenterResult(AiCenterTask.Summary, "Конспект PDF", listOf(source), "Тестовый результат"))
            }
            withTimeout(10_000) { execution.completion.await() }
            val first = async { jobs.saveResultNote(execution.id) }
            val second = async { jobs.saveResultNote(execution.id) }
            val note = first.await()
            assertEquals(note, second.await())
            assertEquals(note, jobs.records.value.single().noteId)
            assertEquals(listOf(note), store.entries.value.filter { id in it.noteMaterialIds }.map { it.id })
        }
    }

    @Test fun videoCheckpointsPersistCoverageAndStayBoundToTheJob() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Context>()
        LibraryStore(app).use { store ->
            val jobs = AiJobStore(store, Dispatchers.Default)
            val input = AiJobInput(AiCenterTask.Video, AiJobKind.VideoLocal, emptyList())
            val output = AiJobOutcome(AiCenterResult(AiCenterTask.Video, "Речь и кадры", emptyList(), "OCR"), partial = true)
            val running = jobs.startWithId(input) { id ->
                jobs.saveVideoCheckpoint(id, 0, output)
                assertNull(jobs.videoCheckpoint("other-job", 0))
                assertNull(jobs.videoCheckpoint(id, 1))
                checkNotNull(jobs.videoCheckpoint(id, 0))
            }
            assertEquals(output, withTimeout(10_000) { running.completion.await() })
            assertEquals(output, jobs.videoCheckpoint(running.id, 0))
            store.writableDatabase.delete("ai_processing_jobs", "id=?", arrayOf(running.id))
            assertNull(jobs.videoCheckpoint(running.id, 0))
        }
    }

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

    @Test fun interruptedLocalResearchRestoresTheSameJobWithoutSendingRequests() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val profile = "77777777-7777-4777-8777-777777777777"
        LibraryStore(app, projectId = profile).use { store ->
            val material = store.saveSharedContent("Как наносить глазурь на керамику", JSONArray())
            val input = JSONObject().put("task", AiCenterTask.ResearchAnswer.name).put("kind", AiJobKind.Research.name)
                .put("materialIds", JSONArray().put(material)).put("parameter", "глазурь").put("recoverLocally", true)
            store.writableDatabase.execSQL("INSERT INTO ai_processing_jobs(id,state,input,updated_at) VALUES(?,?,?,?)",
                arrayOf<Any>("local-orphan", AiJobState.Running.name, input.toString(), 1L))
        }
        LibraryStore(app, projectId = profile).use { store ->
            val jobs = AiJobStore(store, Dispatchers.Default)
            jobs.restoreLocalJobs(app)
            val restored = withTimeout(10_000) {
                jobs.records.first { records -> records.singleOrNull()?.state?.active == false && records.singleOrNull()?.state != AiJobState.Interrupted }.single()
            }
            assertEquals("local-orphan", restored.id)
            assertEquals(restored.diagnostic, AiJobState.Done, restored.state)
            assertEquals(1, restored.result?.sources?.size)
            jobs.restoreLocalJobs(app)
            assertEquals(AiJobState.Done, jobs.records.value.single().state)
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
                    AiJobOutcome(AiCenterResult(input.task, "Один источник [1]", listOf(source), "Локальный подбор"), true,
                        AiJobExecutionInfo("test/model:free", zeroCost = true))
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
                val cancelled = jobs.records.value.first { it.id == queued.id }
                assertEquals(AiJobState.Cancelled, cancelled.state)
                assertNull(cancelled.durationMs)
                assertTrue(AiJobFilter.Attention.shows(cancelled))
                assertFalse(AiJobFilter.Active.shows(cancelled))
            }
        }
        LibraryStore(app, projectId = profile).use { store ->
            store.aiJobs.refresh()
            val result = store.aiJobs.records.value.first { it.id == completedId }
            assertEquals(AiJobState.Partial, result.state)
            assertNotNull(result.durationMs)
            assertEquals(AiJobExecutionInfo("test/model:free", zeroCost = true), result.executionInfo)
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
