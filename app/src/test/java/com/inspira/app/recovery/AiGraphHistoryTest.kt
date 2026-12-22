package com.inspira.app.recovery

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AiGraphHistoryTest {
    @Test fun ratingsAreGroupedByTaskAndIgnoreDuplicateStaleAndUnrelatedVotes() {
        val now = 2_000_000_000_000L
        val helpful = RecoveryAiTurn("Вопрос", "Ответ", requestedModel = "sample/model:free", completedAt = now,
            provider = RecoveryAiProvider.OpenRouter, helpful = true)
        val history = AiChatHistoryEntry("library", "Оценки", listOf(helpful, helpful,
            helpful.copy(id = "2"), helpful.copy(id = "3", helpful = false), helpful.copy(id = "4", photoTitle = "Фото"),
            helpful.copy(id = "5", completedAt = now - 31L * 86_400_000L),
            helpful.copy(id = "6", provider = RecoveryAiProvider.Custom)))
        assertEquals(mapOf("sample/model:free" to 66), aiChatQualityScores(listOf(history), false, null, now))
        assertTrue(aiChatQualityScores(listOf(history), true, null, now).isEmpty())
    }

    @Test fun graphPlanAlwaysUsesTheCenterAndOnlyItsAvailableNeighbors() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        LibraryStore(app).use { store ->
            val ids = (1..6).map { store.saveSharedContent("Материал $it о ремонте и строительстве", JSONArray()) }
            val center = ids.first()
            val excluded = ids.last()
            val pack = checkNotNull(store.chatResearchContext("План", "Связи", ids.dropLast(1).toSet(), false,
                orderedSources = listOf(center, excluded, ids[1], ids[2], ids[3], ids[4])))
            assertEquals(ids.take(4), pack.second.map(AiCenterSource::id))
            assertNull(store.chatResearchContext("План", "Связи", ids.drop(1).toSet(), false, orderedSources = ids))
            assertNull(store.chatResearchContext("План", "Связи", setOf(center), false, orderedSources = ids))
        }
    }

    @Test fun voiceOwnerChangesWithConversationAndHistoryPreferenceIsPerProfile() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val session = RecoveryAiChatSession(RecoveryAiSettings(app), RecoveryAiClient(app), CoroutineScope(Dispatchers.Unconfined))
        val initialOwner = session.voiceDraftOwner
        session.selectConversationScope("notes")
        val notesOwner = session.voiceDraftOwner
        assertNotEquals(initialOwner, notesOwner)
        session.startNewConversation()
        assertNotEquals(notesOwner, session.voiceDraftOwner)

        val profile = java.util.UUID.randomUUID().toString()
        val settings = AiChatHistoryStore(app, profile)
        assertTrue(settings.recommendationsEnabled)
        settings.recommendationsEnabled = false
        assertFalse(AiChatHistoryStore(app, profile).recommendationsEnabled)
        assertTrue(AiChatHistoryStore(app, "").recommendationsEnabled)
        settings.dismissedRecommendations = setOf("hidden-material")
        assertEquals(setOf("hidden-material"), AiChatHistoryStore(app, profile).dismissedRecommendations)
        assertTrue(AiChatHistoryStore(app, "").dismissedRecommendations.isEmpty())
    }

    @Test fun voiceContractUsesAndroidResultAndRejectsCancellationOrEmptyText() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val contract = AiVoiceInput()
        val request = contract.createIntent(app, Unit)
        assertEquals(RecognizerIntent.ACTION_RECOGNIZE_SPEECH, request.action)
        assertTrue(request.getBooleanExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false))
        fun result(text: String) = Intent().putStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS, arrayListOf(text))
        assertEquals("Проверка", contract.parseResult(Activity.RESULT_OK, result(" Проверка ")))
        assertNull(contract.parseResult(Activity.RESULT_CANCELED, result("Проверка")))
        assertNull(contract.parseResult(Activity.RESULT_OK, result("")))
    }
    @Test fun graphIncludesVerifiedProvenanceInBothDirectionsAndRespectsScope() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        LibraryStore(app).use { store ->
            val id = store.saveSharedContent("Источник для графа", JSONArray())
            val source = checkNotNull(store.find(id))
            val result = checkNotNull(store.find(store.saveContextualAiTurn(RecoveryAiTurn("Вопрос", "Ответ", references =
                listOf(checkNotNull(source.defaultResearchSource()))))))
            val graph = AiConnectionGraph(listOf(result, source), TagAliases(), emptySet())
            assertTrue(graph.neighbors(result).single().reasons.contains("Исходник результата AI"))
            assertEquals(result.id, graph.neighbors(source).single().entry.id)
            val next = checkNotNull(store.find(store.saveContextualAiTurn(RecoveryAiTurn("Следующий вопрос", "Следующий ответ",
                references = listOf(checkNotNull(result.defaultResearchSource()))))))
            val connected = AiConnectionGraph(listOf(result, source, next), TagAliases(), emptySet())
            assertEquals(listOf(source.id, result.id, next.id), connected.referencePath(source.id, next.id).map(LibraryEntry::id))
            assertTrue(graph.referencePath(source.id, next.id).isEmpty())
            assertTrue(AiConnectionGraph(listOf(result), TagAliases(), emptySet()).neighbors(result).isEmpty())
        }
    }

    @Test fun historyPrefersARelevantUnreadMaterialAndIgnoresExpiredOrExcludedSources() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        LibraryStore(app).use { store ->
            val focus = store.saveSharedContent("Первый урок по керамике", JSONArray())
            val related = store.saveSharedContent("Второй урок по керамике", JSONArray())
            listOf(focus, related).forEach { id -> store.edit(id) { it.put("topic", "Керамика").put("recoveryTopicEdited", true) } }
            val entries = listOf(focus, related).map { checkNotNull(store.find(it)) }
            val now = 2_000_000_000_000L
            val turn = RecoveryAiTurn("Вопрос", "Ответ", references = listOf(checkNotNull(entries.first().defaultResearchSource())),
                completedAt = now - 86_400_000)
            fun result(values: List<LibraryEntry>, request: RecoveryAiTurn, dismissed: Set<String> = emptySet()) = historyRecommendation(values,
                listOf(AiChatHistoryEntry("library", "Керамика", listOf(request))), TagAliases(), emptySet(), now, dismissed)
            assertEquals(related, result(entries, turn)?.entry?.id)
            assertEquals(focus, result(entries, turn, setOf(related))?.entry?.id)
            assertNull(result(entries, turn, setOf(related, focus)))
            assertEquals(focus, result(entries.take(1), turn)?.entry?.id)
            assertNull(result(entries.drop(1), turn))
            assertNull(result(entries, turn.copy(completedAt = now - 31L * 86_400_000)))
        }
    }
}
