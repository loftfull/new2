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
class ImportDraftTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun confirmedDuplicateAliasesKeepOriginalIdAndDoNotChangeOrganization() {
        LibraryStore(context).use { store ->
            val raw = "https://www.youtube.com/shorts/AbCdEfGhI01?si=original"
            val second = "https://youtu.be/AbCdEfGhI01"
            val id = store.saveLinks(listOf(raw), topic = "Бизнес", tags = listOf("Первый")).single()
            assertEquals(id, store.findImportLink(second)?.id)
            val a = store.createCollection("Личные")
            val b = store.createCollection("Работа")
            val duplicate = assertThrows(DuplicateImportException::class.java) {
                store.saveLinks(listOf(second), "Кино", listOf("Второй"), collectionIds = setOf(a),
                    importEdits = ImportEdits(title = "Подмена"), preserveExisting = true, requireNew = true)
            }
            assertEquals(id, duplicate.materialId)
            assertTrue(store.collectionsFor(id).isEmpty())
            store.addImportCollections(id, setOf(a, b))
            assertEquals(setOf(a, b), store.collectionsFor(id))
            assertEquals("Бизнес", store.find(id)?.topic)
            assertEquals(raw, store.find(id)?.url)
            assertEquals(listOf("Первый"), store.find(id)?.manualTags)
        }
    }

    @Test fun userExplicitlyChoosesInboxAndEmptyTagsBeforeWorkerRuns() {
        LibraryStore(context).use { store ->
            val a = store.createCollection("Первый проект")
            val b = store.createCollection("Второй проект")
            val id = store.saveLinks(listOf("https://example.invalid/article?utm_source=app"), "Без темы",
                collectionIds = setOf(a, b), importEdits = ImportEdits("Заголовок", "Приватная заметка", true,
                    ImportAiState.MANUALLY_CORRECTED)).single()
            assertTrue(store.editImport(id, 0) { payload ->
                payload.applyAutomaticOrganization(organizeLink("", "ChatGPT AI нейросети"))
            })
            val entry = requireNotNull(store.find(id))
            assertEquals("Без темы", entry.topic)
            assertEquals("Заголовок", entry.readerTitle)
            assertEquals("Приватная заметка", entry.note)
            assertTrue(entry.automaticTags.isEmpty())
            assertEquals("MANUALLY_CORRECTED", entry.json.text("recoveryImportAi"))
            assertEquals(setOf(a, b), store.collectionsFor(id))
            LibraryStore(context, projectId = "10000000-0000-4000-8000-000000000100").use { assertNull(it.find(id)) }
        }
    }

    @Test fun repeatedLocalBatchIsReportedWithoutChangingOriginal() {
        LibraryStore(context).use { store ->
            val assets = JSONArray().put(JSONObject().put("sha256", "0".repeat(64)).put("mimeType", "image/png").put("role", "CONTENT"))
                .put(JSONObject().put("sha256", "1".repeat(64)).put("mimeType", "application/pdf").put("role", "CONTENT"))
            val original = store.saveSharedContent("", assets, "Наука", preventDuplicateFiles = true)
            val exception = assertThrows(DuplicateImportException::class.java) {
                store.saveSharedContent("", JSONArray(assets.objects().reversed()), "Бизнес", preventDuplicateFiles = true)
            }
            assertEquals(original, exception.materialId)
            assertEquals("Наука", store.find(original)?.topic)
        }
    }

    @Test fun modelResultAllowsAbstentionAndRejectsNoncatalogKeys() {
        val catalog = listOf("Наука", "Спорт")
        val abstention = parseImportSuggestion("""{"title":null,"topic":null,"collections":[],"tags":[]}""", catalog, emptyList())
        assertNull(abstention.topic)
        val result = parseImportSuggestion("""{"title":"Физика","topic":0,"collections":[],"tags":["оптика","youtube","example.com","видео"]}""",
            catalog, emptyList())
        assertEquals("Наука", result.topic)
        assertEquals(listOf("оптика"), result.tags)
        assertThrows(IllegalStateException::class.java) {
            parseImportSuggestion("""{"title":null,"topic":999,"collections":[],"tags":[]}""", catalog, emptyList())
        }
    }

}
