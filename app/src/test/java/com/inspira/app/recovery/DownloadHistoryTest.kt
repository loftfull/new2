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
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DownloadHistoryTest {
    private lateinit var context: Context
    private lateinit var store: LibraryStore

    @Before fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase("recovery-library.db")
        store = LibraryStore(context)
    }

    @After fun close() = store.close()

    @Test fun keepsMeaningfulOutcomesAcrossAutomaticRetriesAndStoreReopen() {
        val id = store.saveUrl("https://example.org/retry")
        assertTrue(downloadHistoryRows(store.entries.value, store).isEmpty())
        store.claimImport(id, 0)
        store.editImport(id, 0) { it.put("state", "PARTIAL").put("error", "private raw error") }
        assertTrue(store.requeueImport(id, 0))
        store.claimImport(id, 0)
        store.editImport(id, 0) { it.put("state", "PARTIAL").put("error", "different private raw error") }
        assertTrue(store.requeueImport(id, 0))
        store.claimImport(id, 0)
        store.editImport(id, 0) { it.put("state", "READY").remove("error") }
        store.close()
        store = LibraryStore(context)
        store.refresh()
        val history = downloadHistoryRows(store.entries.value, store)
        assertEquals(listOf(DownloadOutcome.Ready, DownloadOutcome.Partial), history.map { it.event.outcome })
        assertEquals(2, store.find(id)!!.json.getJSONArray("recoveryDownloadHistory").length())
        val journal = store.find(id)!!.json.getJSONArray("recoveryDownloadHistory").toString()
        assertFalse(journal.contains("private"))
        assertFalse(journal.contains("https://"))
    }

    @Test fun cancellationAndManualRetryAreRecordedWithoutStaleWorkerCompletion() {
        val id = store.saveUrl("https://example.org/cancel")
        store.claimImport(id, 0)
        assertTrue(store.cancelPendingImport(id))
        assertFalse(store.editImport(id, 0) { it.put("state", "READY") })
        store.requestImportRetry(id)
        val revision = store.find(id)!!.importRevision
        assertEquals(2, revision)
        store.claimImport(id, revision)
        assertTrue(store.editImport(id, revision) { it.put("state", "PARTIAL") })
        store.edit(id) { it.put("title", "Пользовательский заголовок") }
        val entries = downloadHistoryRows(store.entries.value, store)
        assertEquals(listOf(DownloadOutcome.Partial, DownloadOutcome.Cancelled), entries.map { it.event.outcome })
        assertTrue(entries.all { it.entry.readerTitle == "Пользовательский заголовок" })
    }

    @Test fun historyCountsSavedMediaAndOnlyOffersImmediateOpenForAnActualLocalFile() {
        val id = store.saveUrl("https://example.org/video")
        val poster = media("poster", "image/png", "POSTER")
        val video = media("video", "video/mp4", "CONTENT")
        val image = media("image", "image/png", "CONTENT")
        store.claimImport(id, 0)
        store.editImport(id, 0) { it.put("state", "PARTIAL").put("attachments", JSONArray(listOf(poster))) }
        var entry = store.find(id)!!
        assertEquals(DownloadContents(0, 0, 0, false), downloadHistoryRows(listOf(entry), store).single().event.contents)
        assertNull(downloadOpenableMedia(entry, store))
        store.requestImportRetry(id)
        val revision = store.find(id)!!.importRevision
        store.claimImport(id, revision)
        store.editImport(id, revision) {
            it.put("state", "READY").put("attachments", JSONArray(listOf(poster, image, video)))
        }
        entry = store.find(id)!!
        val recent = downloadHistoryRows(listOf(entry), store).first()
        assertEquals(DownloadContents(1, 1, 0, false), recent.event.contents)
        assertEquals("video", downloadOpenableMedia(entry, store)?.text("id"))
        store.localFile(video)!!.writeText("short")
        assertEquals("image", downloadOpenableMedia(entry, store)?.text("id"))
        assertEquals(1, downloadHistoryRows(listOf(entry), store).first().event.contents.videos)
        assertTrue(store.localFile(video)!!.delete())
        assertEquals("image", downloadOpenableMedia(entry, store)?.text("id"))
    }

    @Test fun aNewHistoryEventDoesNotCountTruncatedVideoAsOfflineMedia() {
        val id = store.saveUrl("https://example.org/truncated-video")
        val video = media("bad-video", "video/mp4", "CONTENT")
        store.localFile(video)!!.writeText("short")
        store.claimImport(id, 0)
        store.editImport(id, 0) { it.put("state", "PARTIAL").put("attachments", JSONArray(listOf(video))) }
        val entry = store.find(id)!!
        assertEquals(0, downloadHistoryRows(listOf(entry), store).single().event.contents.videos)
        assertNull(downloadOpenableMedia(entry, store))
    }

    @Test fun journalsExportAndRestoreWithoutDuplicatingTheLegacyProjection() {
        val old = store.saveUrl("https://example.org/old")
        store.edit(old) { it.put("state", "READY") }
        val fresh = store.saveUrl("https://example.org/fresh")
        store.editImport(fresh, 0) { it.put("state", "READY") }
        val before = downloadHistoryRows(store.entries.value, store).associate { it.entry.id to it.event }
        assertEquals("legacy", before.getValue(old).id)
        assertNotEquals("legacy", before.getValue(fresh).id)
        val backup = ByteArrayOutputStream().also(store::exportArchive).toByteArray()
        store.close()
        context.deleteDatabase("recovery-library.db")
        store = LibraryStore(context)
        assertEquals(2, store.importArchive(backup.inputStream()))
        assertEquals(before, downloadHistoryRows(store.entries.value, store).associate { it.entry.id to it.event })
    }

    @Test fun archiveMergeNormalizesAllowedFieldsAndPreservesStableUniqueEventIds() {
        fun log(eventId: Int, at: Long = eventId.toLong()) = DownloadEvent(
            "00000000-0000-0000-0000-0000000000${eventId.toString().padStart(2, '0')}", at, 0,
            DownloadOutcome.Ready, DownloadContents(1, 0, 0, false),
        ).json()
        val first = log(5)
        val original = JSONObject().put("recoveryDownloadHistory", JSONArray().put(first))
        val imported = JSONObject().put("recoveryDownloadHistory", JSONArray((1..12).map { index ->
            log(index).put("rawException", "must be removed").apply { if (index == 5) put("images", 42) }
        }))
        sanitizeDownloadHistory(imported)
        assertTrue(mergeDownloadHistory(original, imported))
        val saved = original.getJSONArray("recoveryDownloadHistory").objects()
        assertEquals(8, saved.size)
        assertEquals(8, saved.map { it.text("id") }.distinct().size)
        assertEquals(1, saved.single { it.text("id") == first.text("id") }.optInt("images"))
        assertFalse(original.toString().contains("rawException"))
        assertFalse(mergeDownloadHistory(original, imported))
    }

    private fun media(id: String, mime: String, role: String): JSONObject {
        val temp = context.cacheDir.resolve("history-$id").apply { writeText("fixture-$id") }
        val digest = hash(temp)
        temp.copyTo(store.mediaRoot.resolve(digest), overwrite = true)
        return JSONObject().put("id", id).put("mimeType", mime).put("role", role).put("sha256", digest)
            .put("fileName", "$id.fixture").put("byteSize", temp.length())
    }
}
