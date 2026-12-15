package com.inspira.app.recovery

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

private const val AiHistoryPreferences = "recovery_ai_chat_history_v1"
private const val AiHistoryTurns = "turns"
internal const val AiHistoryTurnLimit = 50

/**
 * The assistant transcript outlives the process.
 *
 * The dialogue used to live only in the memory of the running process, so a
 * rotation, a crash or a low-memory kill silently threw away answers the user
 * had already paid for. The transcript is small, stays in the app-private
 * preferences next to the provider configuration and never leaves the device
 * without an explicit send, so it is safe to keep.
 *
 * Only the question, the answer and the *name* of the attached material are
 * stored. The body of the material is deliberately not copied here: it already
 * lives in the library database and must not be duplicated into a second,
 * export-independent store.
 */
internal class RecoveryAiChatHistory(context: Context) {
    private val preferences = context.applicationContext
        .getSharedPreferences(AiHistoryPreferences, Context.MODE_PRIVATE)

    fun load(): List<RecoveryAiTurn> {
        val stored = preferences.getString(AiHistoryTurns, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(stored)
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val question = item.optString("question").trim()
                val answer = item.optString("answer").trim()
                if (question.isEmpty() || answer.isEmpty()) return@mapNotNull null
                RecoveryAiTurn(question, answer, item.optJSONObject("source")?.let(::restoredSource))
            }
        }.getOrDefault(emptyList())
    }

    fun save(turns: List<RecoveryAiTurn>) {
        val array = JSONArray()
        turns.takeLast(AiHistoryTurnLimit).forEach { turn ->
            val item = JSONObject().put("question", turn.question).put("answer", turn.answer)
            turn.source?.let { source ->
                item.put("source", JSONObject().put("title", source.title).put("url", source.sourceUrl))
            }
            array.put(item)
        }
        preferences.edit().putString(AiHistoryTurns, array.toString()).apply()
    }

    fun clear() {
        preferences.edit().remove(AiHistoryTurns).apply()
    }

    /** The material itself is not restored: only the pointer the user sees in the transcript. */
    private fun restoredSource(source: JSONObject): RecoveryAiContext? {
        val title = source.optString("title").trim()
        if (title.isEmpty()) return null
        return RecoveryAiContext(title, source.optString("url"), "")
    }
}
