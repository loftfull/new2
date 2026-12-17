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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ImportBackgroundAiTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val approval = ImportAiApproval(RecoveryAiConfig(), "consent-version", listOf("Наука"), listOf("1" to "Работа"), listOf("оптика"))

    @Test fun approvalSurvivesDatabaseReopenAndCanOnlyBeClaimedOnce() {
        val id = LibraryStore(context).use { store ->
            store.saveLinks(listOf("https://example.invalid/new"), importEdits = ImportEdits(backgroundAi = approval)).single()
        }
        LibraryStore(context).use { store ->
            val entry = requireNotNull(store.find(id))
            assertEquals(approval, entry.importAiApproval)
            assertEquals(ImportAiState.QUEUED, entry.importAiState)
            assertNull(store.claimBackgroundAi(id, "wrong"))
            assertNotNull(store.claimBackgroundAi(id, approval.id))
            assertNull(store.claimBackgroundAi(id, approval.id))
            store.finishBackgroundAi(id, approval.id, ImportAiState.FAILED)
            assertNull(store.find(id)?.importAiApproval)
            assertEquals(ImportAiState.FAILED, store.find(id)?.importAiState)
        }
    }

    @Test fun delayedAnswerCannotReplaceManualTitleTopicOrTags() {
        LibraryStore(context).use { store ->
            val id = store.saveLinks(listOf("https://example.invalid/article"), importEdits = ImportEdits(backgroundAi = approval)).single()
            store.claimBackgroundAi(id, approval.id)
            store.edit(id) {
                it.put("title", "Моё название").put("recoveryTitleOrigin", "user")
                    .put("note", "Частная заметка").put("topic", "Вручную").put("recoveryTopicEdited", true)
                    .put("recoveryTagsEdited", true).put("tags", JSONArray(listOf("ручной тег")))
                    .put("webPublication", JSONObject().put("title", "Оптика").put("description", "Публичный текст https://example.invalid/source"))
            }
            store.finishBackgroundAi(id, approval.id, ImportAiState.COMPLETED, ImportSuggestion("Другое", "Наука", setOf("1"), listOf("оптика")))
            val entry = requireNotNull(store.find(id))
            assertEquals("Моё название", entry.title)
            assertEquals("Вручную", entry.topic)
            assertEquals(listOf("ручной тег"), entry.tags)
            assertFalse(entry.importAiExcerpt().contains("Частная заметка"))
            assertFalse(entry.importAiExcerpt().contains("https:"))
            assertTrue(store.collectionsFor(id).isEmpty())
            assertEquals("Наука", entry.json.text("recoveryImportAiSuggestedTopic"))
            store.acceptBackgroundAi(id, requireNotNull(entry.backgroundAiSuggestion), emptySet())
            assertEquals("Вручную", store.find(id)?.topic)
            assertEquals("Моё название", store.find(id)?.title)
            assertEquals(listOf("ручной тег"), store.find(id)?.tags)
        }
    }
    @Test fun exportAndRestoreCannotTransferPermissionToCallAProvider() {
        val bytes = java.io.ByteArrayOutputStream()
        LibraryStore(context).use { store ->
            store.saveLinks(listOf("https://example.invalid/export"), importEdits = ImportEdits(backgroundAi = approval))
            store.exportArchive(bytes)
            assertEquals(1, store.backgroundAiCandidates().size)
            store.importPortableArchive(bytes.toByteArray().inputStream())
            assertEquals(1, store.backgroundAiCandidates().size)
            assertEquals(1, store.entries.value.size)
        }
        LibraryStore(context, projectId = "00000000-0000-4000-8000-000000000088").use { store ->
            store.importPortableArchive(bytes.toByteArray().inputStream())
            assertEquals(1, store.entries.value.size)
            assertTrue(store.backgroundAiCandidates().isEmpty())
            assertNull(store.entries.value.single().importAiState)
        }
    }

    @Test fun acceptsOnlyActualSupportedDurationMetadata() {
        assertEquals(131_000L, importDurationMillis("PT2M11S"))
        assertEquals(2500L, importDurationMillis("2.5"))
        assertNull(importDurationMillis("NaN"))
        assertNull(importDurationMillis("-1"))
        assertNull(importDurationMillis("unknown"))
    }

    @Test fun cancelAndRetryNeverReusePermission() {
        LibraryStore(context).use { store ->
            val id = store.saveLinks(listOf("https://example.invalid/cancel"), importEdits = ImportEdits(backgroundAi = approval)).single()
            assertTrue(store.cancelPendingImport(id))
            assertTrue(store.requestImportRetry(id))
            assertNull(store.find(id)?.importAiApproval)
            assertNull(store.claimBackgroundAi(id, approval.id))
            assertEquals(ImportAiState.FAILED, store.find(id)?.importAiState)
        }
    }

}
