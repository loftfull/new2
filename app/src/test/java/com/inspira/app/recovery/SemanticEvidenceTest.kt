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
class SemanticEvidenceTest {
    @Test fun graphScalesAcrossSyntheticLibrariesWithoutPromotingBoilerplate() {
        for (size in listOf(100, 1000, 10000, 50000)) {
            val data = List(size) { row ->
                val text = if (row == 0 || row == size - 1) "Курс спектрометр оптика" else "Курс живопись рисунок $row"
                LibraryEntry(JSONObject().put("id", row.toString()).put("originalText", text))
            }
            val t0 = System.nanoTime()
            val index = SemanticEvidence(data)
            val built = System.nanoTime()
            assertEquals((size - 1).toString(), index.neighbors("0").single().id)
            println("SEMANTIC size=$size buildMs=" + (built - t0) / 1000000 + " queryMs=" + (System.nanoTime() - built) / 1000000)
        }
    }

    @Test fun feedbackRequiresIndependentLocalEvidenceAndKeepsOriginalCitation() {
        LibraryStore(ApplicationProvider.getApplicationContext<Context>()).use { store ->
            fun save(text: String) = store.saveSharedContent(text, JSONArray())
            val first = save("Астрограф, оптика и телескоп для наблюдений зимой")
            val second = save("Настраиваем астрограф, телескоп и оптику весной")
            val related = save("Телескоп и оптика для наблюдения луны")
            val weak = save("Оптика смартфона")
            val far = save("Оптика " + "объектив ".repeat(100) + "телескоп")
            val annotation = save("Путешествие на север")
            store.edit(annotation) { it.put("note", "Астрограф телескоп оптика") }
            val scope = setOf(first, second, related, weak, far, annotation)
            assertEquals(listOf(first), store.selectResearchSources("астрограф", scope - second).map { it.id })
            val sources = store.selectResearchSources("астрограф", scope)
            assertEquals(setOf(first, second), sources.take(2).map { it.id }.toSet())
            val extra = sources.drop(2).single()
            assertEquals(related, extra.id)
            assertFalse(extra.excerpt.contains("астрограф"))
            val ref = extra.reference()
            assertEquals(related, resolveAiCenterReference(ref, listOf(checkNotNull(store.find(related)))))
            store.edit(related) { it.put("recoveryReadingText", "Заменённый текст") }
            assertNull(resolveAiCenterReference(ref, listOf(checkNotNull(store.find(related)))))
        }
    }

    @Test fun graphUsesCorrectionsAndPdfPagesOnlyWhenTheirAttachmentsMatch() {
        fun asset(id: String, mime: String) = JSONObject().put("id", id).put("mimeType", mime)
            .put("role", "CONTENT").put("sha256", "current")
        val scan = LibraryEntry(JSONObject().put("id", "photo")
            .put("attachments", JSONArray().put(asset("source", "image/jpeg")))
            .put("recoveryMediaOcr", JSONObject().put("source", JSONObject().put("sha256", "current")
                .put("text", "Ошибочный текст").put("editedText", "Рефрактор телескоп"))))
        fun pdf(id: String, hash: String) = LibraryEntry(JSONObject().put("id", id)
            .put("attachments", JSONArray().put(asset("file", "application/pdf")))
            .put(ResearchPdfPagesKey, JSONArray().put(JSONObject().put("id", "file").put("sha256", hash)
                .put("page", 2).put("text", "Телескоп рефрактор и зеркало"))))
        val index = SemanticEvidence(listOf(scan, pdf("valid", "current"), pdf("stale", "replaced")))
        assertEquals("valid", index.neighbors("photo").single().id)
        assertTrue(index.neighbors("stale").isEmpty())
    }

    @Test fun matchesTwoConceptsAcrossLanguagesAndExplainsBothOriginals() {
        fun entry(id: String, text: String) = LibraryEntry(JSONObject().put("id", id).put("originalText", text))
        val first = entry("ru", "Бэкап и поиск офлайн")
        val second = entry("en", "Backup and retrieval offline")
        val weak = entry("noise", "Offline concert")
        val graph = AiConnectionGraph(listOf(first, second, weak), TagAliases(), emptySet())
        val edge = graph.neighbors(first, AiGraphFilter.Semantic).single()
        assertEquals("en", edge.entry.id)
        assertTrue(edge.reasons.single().contains("поиск ↔ retrieval"))
        assertEquals("Бэкап и поиск офлайн", edge.comparison?.left?.text)
        assertEquals("Backup and retrieval offline", edge.comparison?.right?.text)
        assertTrue(graph.referencePath("ru", "en").isEmpty())
    }

    @Test fun contentNeighborsAreExplainedAndNeverBecomeReferencePaths() {
        LibraryStore(ApplicationProvider.getApplicationContext<Context>()).use { store ->
            fun save(text: String) = checkNotNull(store.find(store.saveSharedContent(text, JSONArray())))
            val center = save("Телескоп и оптика для астрономии")
            val weak = save("Оптика смартфона")
            val outside = save("Телескоп и оптика для наблюдений")
            val videoId = store.saveUrl("https://youtu.be/dQw4w9WgXcQ")
            assertTrue(store.saveVideoTranscript(videoId, null, null, parseAiTranscript("Телескоп и оптика для съёмки"),
                "https://youtu.be/dQw4w9WgXcQ"))
            val graph = AiConnectionGraph(listOf(center, weak, checkNotNull(store.find(videoId))), TagAliases(), emptySet())
            val edge = graph.neighbors(center, AiGraphFilter.Semantic).single()
            assertEquals(videoId, edge.entry.id)
            assertTrue(edge.reasons.single().contains("телескоп"))
            assertTrue(edge.reasons.single().contains("оптика"))
            assertTrue(graph.neighbors(outside).isEmpty())
            assertTrue(graph.neighbors(center, AiGraphFilter.References).isEmpty())
            assertTrue(graph.referencePath(center.id, videoId).isEmpty())
            val turn = RecoveryAiTurn("Телескоп", "Ответ", references = listOf(checkNotNull(center.defaultResearchSource())),
                completedAt = 1000L)
            val suggestion = historyRecommendation(listOf(center, weak, checkNotNull(store.find(videoId))),
                listOf(AiChatHistoryEntry("library", "Вопрос", listOf(turn))), TagAliases(), emptySet(), 2000L)
            assertEquals(videoId, suggestion?.entry?.id)
        }
    }
}
