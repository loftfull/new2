package com.inspira.app.recovery

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

private const val AiNoteVersionsKey = "recoveryAiNoteVersions"
private const val AiNoteVersionCount = 12
private const val AiNoteVersionBudget = 512 * 1024

internal data class AiNoteText(val body: String, val formatting: String, val markdown: Boolean) {
    fun fingerprint(): String = java.security.MessageDigest.getInstance("SHA-256")
        .digest(JSONArray(listOf(body, formatting, markdown)).toString().toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 255) }
}

internal data class AiNoteVersion(val id: String, val savedAt: Long, val text: AiNoteText) {
    fun encode() = JSONObject().put("id", id).put("savedAt", savedAt)
        .put("body", text.body).put("formatting", text.formatting).put("markdown", text.markdown)
}

internal val LibraryEntry.isAiResultNote: Boolean
    get() = authoredNote && AiCenterTask.entries.any { it.name == json.text("recoveryAiTask") }

internal fun LibraryEntry.aiNoteText(): AiNoteText =
    AiNoteText(readerBody, json.text(NoteFormattingKey), json.optBoolean(NoteMarkdownKey))

internal fun LibraryEntry.aiNoteVersions(): List<AiNoteVersion> {
    if (!isAiResultNote) return emptyList()
    val rows = json.optJSONArray(AiNoteVersionsKey) ?: return emptyList()
    return (0 until minOf(rows.length(), AiNoteVersionCount)).mapNotNull { index ->
        val row = rows.optJSONObject(index) ?: return@mapNotNull null
        val id = row.text("id")
        val body = row.opt("body") as? String ?: return@mapNotNull null
        val formatting = row.text("formatting")
        val timestamp = row.optLong("savedAt", 0)
        if (id.isBlank() || id.length > 64 || timestamp <= 0 || body.length > 200_000 || formatting.length > 192_000) {
            return@mapNotNull null
        }
        AiNoteVersion(id, timestamp, AiNoteText(body, formatting, row.optBoolean("markdown")))
    }.distinctBy(AiNoteVersion::id)
}

internal fun JSONObject.preserveAiNoteVersion(current: LibraryEntry, next: AiNoteText) {
    if (!current.isAiResultNote || current.aiNoteText() == next) return
    val previous = AiNoteVersion(UUID.randomUUID().toString(), current.noteModified.coerceAtLeast(1), current.aiNoteText())
    val versions = JSONArray()
    var budget = AiNoteVersionBudget
    // Keep the newest revision even when an unusually long formatted body consumes the history budget.
    for (version in (listOf(previous) + current.aiNoteVersions()).take(AiNoteVersionCount)) {
        val row = version.encode()
        budget -= row.toString().toByteArray(Charsets.UTF_8).size
        if (versions.length() > 0 && budget < 0) break
        versions.put(row)
    }
    put(AiNoteVersionsKey, versions)
}

internal fun LibraryStore.clearAiNoteVersions(id: String) {
    edit(id, requirePresent = true) {
        check(LibraryEntry(it).isAiResultNote) { "История этой заметки недоступна" }
        it.remove(AiNoteVersionsKey)
    }
}
