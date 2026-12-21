package com.inspira.app.recovery

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LocalImportQueueTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val profile = "00000000-0000-4000-8000-000000000087"
    private val uri = "content://documents/document/one"

    private fun draft(collections: Set<String> = emptySet(), own: Boolean = true) =
        ImportFileDraft(listOf(uri), if (own) setOf(uri) else emptySet(), "Фото поездки", "", "Наука", null,
            listOf("наблюдения"), collections, ImportEdits("Полевое фото", "Личная заметка", true))

    private fun assets() = JSONArray().put(JSONObject().put("id", "attachment")
        .put("sha256", "1".repeat(64)).put("mimeType", "image/png").put("role", "CONTENT").put("byteSize", 500))

    @Test fun missingCollectionKeepsQueuedMaterialAccessibleInLibrary() = LibraryStore(context).use { store ->
        val initial = draft(setOf("missing-collection"))
        val job = store.putFileJob(initial.copy(edits = initial.edits.copy(capturePlacement = CapturePlacement(inLibrary = false))))
        assertEquals(ImportFileState.COPYING, store.claimFileJob(job.id, job.revision)?.state)
        val result = checkNotNull(store.finishFileJob(job.id, job.revision, assets()))
        assertEquals(ImportFileState.READY, result.state)
        val entry = checkNotNull(store.find(checkNotNull(result.materialId)))
        assertFalse(entry.captureOutsideLibrary)
        assertTrue(store.collections.value.isEmpty())
    }

    @Test fun reopenedProfileCommitsMaterialAndQueueStateOnlyOnce() {
        val id = LibraryStore(context, projectId = profile).use { store ->
            val a = store.createCollection("Наблюдения")
            val b = store.createCollection("Личное")
            val job = store.putFileJob(draft(setOf(a, b)))
            assertEquals(ImportFileState.COPYING, store.claimFileJob(job.id, job.revision)?.state)
            assertTrue(store.entries.value.isEmpty())
            job.id
        }
        LibraryStore(context, projectId = profile).use { store ->
            val persisted = requireNotNull(store.getFileJob(id))
            assertTrue(persisted.pending)
            val first = requireNotNull(store.finishFileJob(id, persisted.revision, assets()))
            assertEquals(ImportFileState.READY, first.state)
            assertNull(store.finishFileJob(id, persisted.revision, assets()))
            val material = requireNotNull(store.find(requireNotNull(first.materialId)))
            assertEquals("Полевое фото", material.title)
            assertEquals("Личная заметка", material.note)
            assertEquals(listOf("наблюдения"), material.manualTags)
            assertEquals(material.manualTags, material.tags)
            assertTrue(material.json.optBoolean(ConfirmedImportTagsKey))
            assertFalse(material.json.has("recoveryAutoTags"))
            assertEquals(persisted.draft.collections, store.collectionsFor(material.id))
            LibraryStore(context).use { home ->
                assertNull(home.getFileJob(id))
                assertNull(home.find(material.id))
            }
        }
    }

    @Test fun cancellationInvalidatesLateWorkerAndDoesNotInsertMaterial() {
        LibraryStore(context).use { store ->
            val job = store.putFileJob(draft())
            store.claimFileJob(job.id, job.revision)
            assertNotNull(store.stopFileJob(job.id))
            assertNull(store.finishFileJob(job.id, job.revision, assets()))
            assertNull(store.claimFileJob(job.id, job.revision))
            assertEquals(ImportFileState.CANCELLED, store.getFileJob(job.id)?.state)
            assertTrue(store.entries.value.isEmpty())
        }
    }

    @Test fun retryAndDuplicateKeepOriginalMetadata() {
        LibraryStore(context).use { store ->
            val duplicate = store.saveSharedContent("", assets(), "Спорт", importEdits = ImportEdits("Исходное"))
            val job = store.putFileJob(draft())
            store.claimFileJob(job.id, job.revision)
            store.failFileJob(job.id, job.revision, "Сбой чтения")
            val retry = requireNotNull(store.restartFileJob(job.id))
            assertEquals(job.revision + 1, retry.revision)
            assertNull(store.claimFileJob(job.id, job.revision))
            store.claimFileJob(retry.id, retry.revision)
            val result = requireNotNull(store.finishFileJob(retry.id, retry.revision, assets()))
            assertEquals(ImportFileState.DUPLICATE, result.state)
            assertEquals(duplicate, result.materialId)
            assertEquals("Спорт", store.find(duplicate)?.topic)
            assertEquals("Исходное", store.find(duplicate)?.title)
            assertEquals(1, store.entries.value.size)
        }
    }

    @Test fun twoJobsCanTransferOnePersistedGrant() {
        LibraryStore(context).use { store ->
            val first = store.putFileJob(draft())
            val second = store.putFileJob(draft(own = false))
            store.stopFileJob(first.id)
            assertTrue(store.takeOwnershipOfFileGrant(uri))
            assertEquals(setOf(uri), store.getFileJob(second.id)?.draft?.ownedGrants)
            store.forgetCompletedFileGrants(first.id, first.revision + 1)
            assertTrue(store.getFileJob(first.id)?.draft?.uris.orEmpty().isEmpty())
        }
    }

    @Test fun cancellationDuringCopyDoesNotLeaveMaterial() {
        LibraryStore(context).use { store ->
            val file = File.createTempFile("cancel-copy", ".pdf", context.cacheDir).apply { writeText("%PDF-1.0\n") }
            try {
                var calls = 0
                assertThrows(kotlinx.coroutines.CancellationException::class.java) {
                    readSharedAttachments(context, store, listOf(android.net.Uri.fromFile(file)), "application/pdf",
                        checkActive = { if (++calls >= 2) throw kotlinx.coroutines.CancellationException() })
                }
                assertTrue(store.entries.value.isEmpty())
                assertFalse(store.mediaRoot.list().orEmpty().any { it.startsWith(".incoming-") })
            } finally { file.delete() }
        }
    }
}
