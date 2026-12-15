package com.inspira.app.recovery

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ImportQueueTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val url = "https://example.org/post/49"

    @Test fun committedQueueRecoversAfterStoreReopenEvenIfTheFirstSchedulingDidNotRun() {
        val id = LibraryStore(context).use { it.saveUrl(url) }
        val offered = mutableListOf<Pair<String, Long>>()
        LibraryStore(context) { key, revision ->
            LibraryStore(context).use { assertEquals(revision, it.find(key)?.importRevision) }
            offered += key to revision
        }.use { reopened ->
            reopened.refresh()
            reopened.enqueuePendingImports()
            assertNotNull(reopened.claimImport(id, 0))
        }
        assertEquals(listOf(id to 0L), offered)
    }

    @Test fun oldWorkerCannotFinishAfterManualRetryEvenIfPreviousWorkHasNotExited() {
        val jobs = mutableListOf<Pair<String, Long>>()
        LibraryStore(context) { id, revision -> jobs += id to revision }.use { store ->
            val id = store.saveUrl(url)
            assertNotNull(store.claimImport(id, 0))
            assertTrue(store.editImport(id, 0) { it.put("state", "PARTIAL") })
            store.requestImportRetry(id)
            store.requestImportRetry(id)
            assertEquals(listOf(id to 0L, id to 1L), jobs)
            assertFalse(store.requeueImport(id, 0))
            assertFalse(store.editImport(id, 0) { it.put("state", "READY") })
            assertNull(store.claimImport(id, 0))
            assertNotNull(store.claimImport(id, 1))
            assertTrue(store.editImport(id, 1) { it.put("state", "READY") })
            assertNull(store.claimImport(id, 1))
        }
    }

    @Test fun restoredQueuedMaterialStartsNewRevisionAndLeavesDeletedMaterialAlone() {
        val jobs = mutableListOf<Pair<String, Long>>()
        LibraryStore(context) { id, revision -> jobs += id to revision }.use { store ->
            val id = store.saveUrl(url)
            assertNotNull(store.claimImport(id, 0))
            store.setDeleted(id, true)
            store.enqueuePendingImports()
            assertEquals(listOf(id to 0L), jobs)
            assertFalse(store.editImport(id, 0) { it.put("state", "READY") })
            store.setDeleted(id, false)
            assertEquals(listOf(id to 0L, id to 1L), jobs)
            assertNull(store.claimImport(id, 0))
            assertNotNull(store.claimImport(id, 1))
        }
    }

    @Test fun cancellationSurvivesReopenAndLateWorkerCannotOverwriteOrRetry() {
        val offered = mutableListOf<Pair<String, Long>>()
        val cancelled = mutableListOf<Pair<String, Long>>()
        val id = LibraryStore(context, cancelImport = { key, revision ->
            assertEquals("CANCELLED", LibraryStore(context).use { it.find(key)?.state })
            cancelled += key to revision
        }).use { store ->
            val key = store.saveUrl(url)
            assertNotNull(store.claimImport(key, 0))
            assertTrue(store.cancelPendingImport(key))
            assertFalse(store.cancelPendingImport(key))
            assertFalse(store.editImport(key, 0) { it.put("state", "READY") })
            assertFalse(store.requeueImport(key, 0))
            key
        }
        LibraryStore(context) { key, revision -> offered += key to revision }.use { store ->
            store.refresh()
            assertEquals("CANCELLED", store.find(id)?.state)
            store.enqueuePendingImports()
            assertTrue(offered.isEmpty())
            store.requestImportRetry(id)
            assertEquals(listOf(id to 2L), offered)
            assertNull(store.claimImport(id, 0))
            assertNotNull(store.claimImport(id, 2))
        }
        assertEquals(listOf(id to 0L), cancelled)
    }

    @Test fun restoringTrashRetainsCollectionAndDoesNotRestartCancelledImport() {
        val offered = mutableListOf<Pair<String, Long>>()
        LibraryStore(context) { id, revision -> offered += id to revision }.use { store ->
            val id = store.saveUrl(url)
            val archive = ByteArrayOutputStream().also(store::exportArchive).toByteArray()
            val collection = store.createCollection("Проверка восстановления")
            store.setMembership(collection, id, true)
            store.edit(id) { it.put("note", "Исходная заметка") }
            assertTrue(store.cancelPendingImport(id))
            store.importArchive(archive.inputStream())
            assertEquals("CANCELLED", store.find(id)?.state)
            store.setDeleted(id, true)
            assertEquals(id, store.deletedEntries().single().entry.id)
            assertTrue(store.search("Исходная").isEmpty())
            assertEquals(0, store.collections.value.single().count)
            assertEquals(1, store.restoreDeleted(setOf(id, "missing")))
            assertEquals(0, store.restoreDeleted(setOf(id)))
            assertTrue(store.deletedEntries().isEmpty())
            assertEquals("Исходная заметка", store.find(id)?.note)
            assertEquals("CANCELLED", store.find(id)?.state)
            assertEquals(setOf(id), store.search("Исходная"))
            assertEquals(setOf(id), store.memberIds(collection))
            assertEquals(1, store.collections.value.single().count)
            assertEquals(listOf(id to 0L), offered)
        }
    }
}
