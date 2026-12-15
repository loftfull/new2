package com.inspira.app.recovery

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayOutputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AiCenterTasksTest {
    @Test fun personalAnnotationNeverFillsMissingOrExplicitlyDeletedArticleText() {
        val post = LibraryEntry(JSONObject().put("id", "private").put("title", "Доклад")
            .put("note", "Личная пометка").put("sourceUrl", "https://example.org/private"))
        assertTrue(aiCenterMaterialText(post).isEmpty())
        post.json.put("recoveryReadingText", "").put("originalText", "Удалённое описание")
        assertTrue(aiCenterMaterialText(post).isEmpty())
        val source = aiCenterSource(post, "Текст", aiCenterMaterialText(post))
        assertThrows(IllegalArgumentException::class.java) {
            aiCenterTextPayload(RecoveryAiConfig(), AiCenterTask.Summary, listOf(source), "")
        }
    }

    @Test fun hiddenTranslationParameterDoesNotTravelWithASummary() {
        val source = AiCenterSource("id", "Статья", "", "Текст", "Материал")
        fun request(task: AiCenterTask): String =
            aiCenterTextPayload(RecoveryAiConfig(), task, listOf(source), "Черновик").toString()
        assertTrue(request(AiCenterTask.Translation).contains("Черновик"))
        assertFalse(request(AiCenterTask.Summary).contains("Черновик"))
    }

    @Test fun aMatchingUrlAloneDoesNotProveTheCitedTextStillExists() {
        val post = LibraryEntry(JSONObject().put("id", "original").put("title", "Статья")
            .put("originalText", "Содержание").put("sourceUrl", "https://example.org/story"))
        val ref = aiCenterSource(post, "Текст", aiCenterMaterialText(post)).reference()
        assertEquals(post.id, resolveAiCenterReference(ref, listOf(post)))
        post.json.put("recoveryReadingText", "Другой материал")
        assertNull(resolveAiCenterReference(ref, listOf(post)))
    }

    @Test fun videoResultRetainsOnlySupportedTimestampMarkers() {
        val source = AiCenterSource("id", "Видео", "", "Транскрипция", "[0:03] Вступление")
        val verified = verifiedVideoAnswer("[0:03] Вступление\n[1:45] Заключение", source)
        assertTrue("[0:03]" in verified)
        assertFalse("[1:45]" in verified)
        assertTrue("не найдены" in verified)
    }

    @Test fun multiSourcePayloadUsesNumberedExcerptsWithoutInternalIdsAndPersonalNotes() {
        val post = LibraryEntry(JSONObject().put("id", "private-one").put("title", "Доклад")
            .put("note", "Личная пометка").put("originalText", "Первый аргумент")
            .put("sourceUrl", "https://www.youtube.com/watch?v=12345678901"))
        val first = aiCenterSource(post, "Текст", aiCenterMaterialText(post))
        val second = AiCenterSource("private-two", "Статья", "", "Текст", "Другой аргумент")
        assertEquals(post.url, first.url)
        val payload = aiCenterTextPayload(RecoveryAiConfig(), AiCenterTask.Compare, listOf(first, second), "О сроках")
        val user = JSONObject(payload.getJSONArray("messages").getJSONObject(1).text("content"))
        assertEquals("О сроках", user.text("parameter"))
        val excerpts = user.getJSONArray("materials").objects()
        assertEquals(listOf(1, 2), excerpts.map { it.getInt("number") })
        assertEquals(listOf("Первый аргумент", "Другой аргумент"), excerpts.map { it.text("excerpt") })
        assertFalse(payload.toString().contains("private-one"))
        assertFalse(payload.toString().contains("Личная пометка"))
        assertFalse(payload.toString().contains("youtube"))
        assertThrows(IllegalArgumentException::class.java) {
            aiCenterTextPayload(RecoveryAiConfig(), AiCenterTask.Compare, listOf(first), "")
        }
    }

    @Test fun savesAndUpdatesSeparateResultAndRestoresItsReferencesFromZip() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val archive = ByteArrayOutputStream()
        var resultId = ""
        var originalId = ""
        LibraryStore(app).use { store ->
            originalId = store.saveSharedContent("Материал о керамике", JSONArray())
            val original = store.find(originalId)!!
            val source = aiCenterSource(original, "Текст", aiCenterMaterialText(original))
            val result = AiCenterResult(AiCenterTask.Summary, "Краткий конспект", listOf(source), "Модель")
            resultId = store.saveAiCenterResult(result, result.text)
            assertEquals(resultId, store.saveAiCenterResult(result, "Исправленный конспект", resultId))
            val derived = store.find(resultId)!!
            assertEquals("Исправленный конспект", derived.readerBody)
            assertEquals(original.readerBody, store.find(originalId)!!.readerBody)
            assertEquals(originalId, resolveAiCenterReference(derived.aiCenterReferences().single(), listOf(original)))
            store.exportArchive(archive)
        }
        app.deleteDatabase("recovery-library.db")
        LibraryStore(app).use { store ->
            store.importArchive(archive.toByteArray().inputStream())
            val derived = store.find(resultId)!!
            assertEquals("Исправленный конспект", derived.readerBody)
            assertEquals(originalId, resolveAiCenterReference(derived.aiCenterReferences().single(), store.entries.value))
        }
    }
}
