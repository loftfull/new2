package com.inspira.app.recovery

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject

internal data class AiChatHistoryEntry(val scope: String, val title: String, val turns: List<RecoveryAiTurn>)

internal class AiChatHistoryStore(context: Context, projectId: String) {
    init { require(validLibraryProjectId(projectId)) }
    private val file = AtomicFile(context.noBackupFilesDir.resolve("ai-chat-${projectId.ifBlank { "home" }}.json"))
    private val preferences = context.getSharedPreferences("ai-recommendation-settings", Context.MODE_PRIVATE)
    private val recommendationsKey = "history-recommendations:$projectId"
    var dismissedRecommendations: Set<String>
        get() = preferences.getStringSet("$recommendationsKey:dismissed", null).orEmpty().toSet()
        set(value) { preferences.edit().putStringSet("$recommendationsKey:dismissed", value).apply() }

    var recommendationsEnabled: Boolean
        get() = preferences.getBoolean(recommendationsKey, true)
        set(value) { preferences.edit().putBoolean(recommendationsKey, value).apply() }

    @Synchronized fun read(): List<AiChatHistoryEntry> = runCatching {
        val bytes = file.openRead().use { input ->
            if (input.channel.size() > 12_000_000) return emptyList()
            input.readBytes()
        }
        JSONArray(bytes.toString(Charsets.UTF_8)).objects().take(12).mapNotNull { item ->
            val key = item.text("scope").takeIf { it.isNotBlank() && it.length <= 8192 } ?: return@mapNotNull null
            val turns = item.optJSONArray("turns")?.objects().orEmpty().take(20).mapNotNull turn@ { raw ->
                val question = raw.text("question").takeIf(String::isNotBlank) ?: return@turn null
                val answer = raw.text("answer").takeIf(String::isNotBlank) ?: return@turn null
                val id = raw.text("id").takeIf { it.length == 36 } ?: return@turn null
                RecoveryAiTurn(question, answer, photoTitle = raw.text("photoTitle").ifBlank { null },
                    requestedModel = raw.text("model").ifBlank { null }, id = id,
                    references = raw.optJSONArray("references")?.objects().orEmpty().take(4).map { aiSourceFromReference(it) },
                    indexedSources = raw.optBoolean("indexedSources"), action = MaterialAiAction.entries.firstOrNull { it.name == raw.text("action") },
                    completedAt = raw.optLong("completedAt"),
                    provider = RecoveryAiProvider.entries.firstOrNull { it.name == raw.text("provider") },
                    helpful = if (raw.has("helpful")) raw.optBoolean("helpful") else null)
            }
            item.text("title").takeIf { it.isNotBlank() && turns.isNotEmpty() }?.let { AiChatHistoryEntry(key, it, turns) }
        }
    }.getOrDefault(emptyList())

    @Synchronized fun write(history: List<AiChatHistoryEntry>) {
        val data = JSONArray(history.take(12).map { entry ->
            JSONObject().put("scope", entry.scope).put("title", entry.title).put("turns",
                JSONArray(entry.turns.takeLast(20).map { turn ->
                    JSONObject().put("id", turn.id).put("question", turn.question)
                        .put("answer", turn.answer).put("photoTitle", turn.photoTitle).put("model", turn.requestedModel)
                        .put("indexedSources", turn.indexedSources)
                        .put("action", turn.action?.name)
                        .put("completedAt", turn.completedAt).put("provider", turn.provider?.name)
                        .put("helpful", turn.helpful)
                        .put("references", JSONArray(turn.references.take(4).map(AiCenterSource::reference)))
                }))
        }).toString().toByteArray(Charsets.UTF_8)
        require(data.size <= 12_000_000)
        val output = file.startWrite()
        try { output.write(data); file.finishWrite(output) }
        catch (failure: Exception) { file.failWrite(output); throw failure }
    }
}
