package com.inspira.app.recovery

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MaterialIntelligenceTest {
    private val app get() = ApplicationProvider.getApplicationContext<Context>()
    private val text = "ПОЕЗД ВАГОН МЕСТО\n101 05 033\nКупе"
    private fun prepare(store: LibraryStore): AiCenterSource {
        val images = listOf("first", "second").map { id ->
            val file = File.createTempFile("slide", ".png", app.cacheDir).apply { writeText("pixels $id") }
            val asset = installVerifiedMediaDownload(file, store.mediaRoot)
            JSONObject().put("id", id).put("mimeType", "image/png").put("sha256", asset.name).put("role", "CONTENT")
        }
        val id = store.saveSharedContent("", JSONArray(images))
        return aiCenterSource(store.find(id)!!, "Изображение", "", images.last())
    }
    private fun request(source: AiCenterSource) = AiJobInput(AiCenterTask.Text, AiJobKind.Cloud,
        listOf(source.reference()), destination = "fixture · vision")
    private fun answer(source: AiCenterSource) = AiJobOutcome(AiCenterResult(AiCenterTask.Text,
        text, listOf(source), "fixture · vision"), executionInfo = AiJobExecutionInfo("vision", true))

    @Test fun completedCloudTextIsBoundAcrossReopenSearchChatAndClassification() = runBlocking {
        val source = LibraryStore(app).use { store ->
            val s = prepare(store)
            val jobs = AiJobStore(store, Dispatchers.Default)
            jobs.execute(request(s)) { answer(s) }
            assertEquals(AiJobState.Done, jobs.records.value.first().state)
            assertEquals(listOf(text), store.find(s.id)!!.activeSearchScans())
            assertEquals(setOf(s.id), store.search("Купе"))
            s
        }
        LibraryStore(app).use { store ->
            val entry = store.find(source.id)!!
            val context = resolveMaterialAiContext(entry, store, null)
            assertEquals("second", context.attachmentId)
            assertTrue(context.source?.text?.contains("033") == true)
            assertEquals("Путешествия", entry.librarianProposal(setOf("Путешествия"))?.topic)
            assertTrue(entry.hasResearchEvidence())
            assertEquals("first", resolveMaterialAiContext(entry, store, "first").attachmentId)
            assertFalse(resolveMaterialAiContext(entry, store, "first").source?.text?.contains("033") == true)
        }
    }

    @Test fun exactHistorySlideAndNoSubstitution() {
        LibraryStore(app).use { store ->
            val source = prepare(store)
            val entries = listOf(store.find(source.id)!!)
            assertEquals("second", resolveAiCenterReferenceTarget(source.reference(), entries)?.attachmentId)
            assertNull(resolveAiCenterReferenceTarget(source.reference().put("attachmentId", "gone"), entries))
        }
    }

    @Test fun coalescesOnlyIdenticalInFlightRecognition() = runBlocking {
        LibraryStore(app).use { store ->
            val source = prepare(store)
            val jobs = AiJobStore(store, Dispatchers.Default)
            val gate = CompletableDeferred<Unit>()
            val one = jobs.start(request(source)) { gate.await(); answer(source) }
            val two = jobs.start(request(source)) { error("duplicate OCR") }
            val other = jobs.start(request(source).copy(destination = "other")) { answer(source) }
            gate.complete(Unit)
            one.completion.await()
            other.completion.await()
            assertEquals(one.id, two.id)
            assertNotEquals(one.id, other.id)
            assertEquals(2, jobs.records.value.size)
        }
    }

    @Test fun changedPixelsMustNotCompleteOrEnterSearch() = runBlocking {
        LibraryStore(app).use { store ->
            val source = prepare(store)
            val jobs = AiJobStore(store, Dispatchers.Default)
            val failed = runCatching {
                jobs.execute(request(source)) {
                    store.localFile(store.find(source.id)!!.visualAttachments.last())!!.writeText("changed")
                    answer(source)
                }
            }
            assertTrue(failed.isFailure)
            assertEquals(AiJobState.Failed, jobs.records.value.first().state)
            assertTrue(store.find(source.id)!!.activeSearchScans().isEmpty())
        }
    }

    @Test fun refusesGenericResponsesAndEmptyEvidence() {
        assertEquals("raw", cloudTranscription("""{"text":"raw"}"""))
        assertEquals("", cloudTranscription("""{"text":"[неразборчиво]"}"""))
        for (invalid in listOf("Примерно так", """{"text":5}""", """{"text":"x","summary":"y"}""")) {
            assertThrows(IllegalArgumentException::class.java) { cloudTranscription(invalid) }
        }
    }

    @Test fun manualCorrectionsWinAndPrivateRevisionsStayOutOfImport() = runBlocking {
        LibraryStore(app).use { store ->
            val s = prepare(store)
            val asset = store.find(s.id)!!.visualAttachments.last()
            store.saveMediaOcr(s.id, asset, "Ранний вариант", editedText = "Правка владельца")
            val jobs = AiJobStore(store, Dispatchers.Default)
            jobs.execute(request(s)) { answer(s) }
            val entry = store.find(s.id)!!
            assertEquals(listOf("Правка владельца"), entry.activeSearchScans())
            val cloud = entry.ocrVersions(asset).single { it.has("cloudJobId") }
            assertEquals(jobs.records.value.first().id, cloud.text("cloudJobId"))
            assertFalse(entry.importAiExcerpt(true).contains("Правка"))
            store.activateOcrVersion(s.id, asset, cloud.ocrRevision())
            assertEquals(listOf(text), store.find(s.id)!!.activeSearchScans())
            assertFalse(store.find(s.id)!!.importAiExcerpt(true).contains("Купе"))
        }
    }

    @Test fun lateCancelledAndPartialResultsDoNotPromoteText() = runBlocking {
        LibraryStore(app).use { store ->
            val s = prepare(store)
            val jobs = AiJobStore(store, Dispatchers.Default)
            val gate = CompletableDeferred<Unit>()
            val started = CompletableDeferred<Unit>()
            val job = jobs.start(request(s)) {
                started.complete(Unit)
                withContext(NonCancellable) { gate.await() }
                answer(s)
            }
            started.await()
            jobs.cancel(job.id)
            gate.complete(Unit)
            job.completion.join()
            assertEquals(AiJobState.Cancelled, jobs.records.value.first().state)
            jobs.execute(request(s)) { answer(s).copy(partial = true) }
            assertEquals(AiJobState.Partial, jobs.records.value.first().state)
            assertTrue(store.find(s.id)!!.activeSearchScans().isEmpty())
        }
    }

    @Test fun legacyOcrRequiresConfirmationExactSourceAndAnEmptySlot() = runBlocking {
        LibraryStore(app).use { store ->
            val source = prepare(store)
            val asset = store.find(source.id)!!.visualAttachments.last()
            val old = AiJobRecord("old", request(source), AiJobState.Done, 1, result = answer(source).result)
            assertNull(old.copy(state = AiJobState.Partial).recoverableScan(store.find(source.id)))
            assertNull(old.copy(input = request(source).copy(task = AiCenterTask.Summary)).recoverableScan(store.find(source.id)))
            assertNotNull(old.recoverableScan(store.find(source.id)))
            store.confirmJournalScan(old)
            assertEquals(text, store.find(source.id)!!.researchScanText(asset))
            store.editMediaOcr(source.id, asset, "Личная правка")
            assertNull(old.recoverableScan(store.find(source.id)))
            assertTrue(runCatching { store.confirmJournalScan(old) }.isFailure)
            assertEquals("Личная правка", store.find(source.id)!!.researchScanText(asset))
        }
    }

    @Test fun importConsentExcludesUnboundRegionalCloudAndMedicalText() {
        for ((digest, flag, body) in listOf(Triple("", "", "Без хеша"),
            Triple("abc", "cloudJobId", "Из облака"), Triple("abc", "region", "Фрагмент"),
            Triple("abc", "", "Электронный билет"), Triple("abc", "", "Диагноз и дозировка"))) {
            val asset = JSONObject().put("id", "scan").put("role", "CONTENT").put("mimeType", "image/jpeg").put("sha256", digest)
            val record = JSONObject().put("sha256", digest).put("text", body)
            if (flag.isNotBlank()) record.put(flag, "fixture")
            val entry = LibraryEntry(JSONObject().put("attachments", JSONArray().put(asset))
                .put("recoveryMediaOcr", JSONObject().put("scan", record)))
            assertFalse(entry.importAiExcerpt(true).contains(body))
        }
    }

    @Test fun profileProjectionAgreesWithPreviousScanLookupAtScale() {
        val image = JSONObject().put("id", "s").put("role", "CONTENT").put("mimeType", "image/jpeg").put("sha256", "digest")
        val scan = JSONObject().put("sha256", "digest").put("text", "Данные").put("editedText", "Исправлено")
        val attachments = JSONArray().put(image)
        val ocr = JSONObject().put("s", scan)
        for (count in listOf(100, 1000, 10000, 50000)) {
            val catalog = List(count) { i ->
                LibraryEntry(JSONObject().put("id", "item-$i").put("attachments", attachments)
                    .apply { if (i % 10 == 0) put("recoveryMediaOcr", ocr) })
            }
            fun measure(read: (LibraryEntry) -> List<String>): Long {
                val start = System.nanoTime()
                assertEquals(count / 10, catalog.count { read(it).singleOrNull() == "Исправлено" })
                return (System.nanoTime() - start) / 1_000_000
            }
            fun baseline(entry: LibraryEntry) = if (entry.json.has("recoveryMediaOcr"))
                entry.visualAttachments.mapNotNull(entry::researchScanText) else emptyList()
            val old = List(3) { measure(::baseline) }.sorted()[1]
            val current = List(3) { measure(LibraryEntry::activeSearchScans) }.sorted()[1]
            println("Scan evidence n=$count old_ms=$old new_ms=$current")
        }
    }
}
