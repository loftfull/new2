package com.inspira.app.recovery

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

internal const val NoteFolderKey = "recoveryNoteFolder"
internal const val NotePinnedKey = "recoveryNotePinned"
internal const val NoteKindKey = "recoveryNoteKind"
internal const val NoteMarkdownKey = "recoveryNoteMarkdown"

internal fun cleanNoteFolder(value: String): String = value.trim().replace(Regex("\\s+"), " ").take(80)
internal fun noteFolderKey(value: String): String = cleanNoteFolder(value).lowercase(Locale.ROOT)
internal val LibraryEntry.noteFolder get() = cleanNoteFolder(json.text(NoteFolderKey))
internal val LibraryEntry.notePinned get() = json.optBoolean(NotePinnedKey)
internal val LibraryEntry.noteModified get() = maxOf(savedAt, json.optLong("recoveryEditedAt"))
internal val LibraryEntry.authoredNote get() = savedInNotes && json.optBoolean("recoverySharedContent")

internal enum class NoteView(val label: String, val glyph: String) {
    All("Все", "list"), Important("Важные", "pin"), Documents("Документы", "document"),
    Scans("Сканы", "scan"), Instructions("Инструкции", "article"), Links("Ссылки", "link"),
}

internal fun matchesNoteView(entry: LibraryEntry, view: NoteView, linked: Map<String, LibraryEntry>): Boolean {
    if (view == NoteView.All) return true
    if (view == NoteView.Important) return entry.notePinned
    if (view == NoteView.Links) return entry.isNotesLink()
    if (entry.json.text(NoteKindKey) == view.name) return true
    val formats = when (view) {
        NoteView.Documents -> setOf("Документ")
        NoteView.Scans -> setOf("Скан")
        else -> return false
    }
    fun matchesFormat(material: LibraryEntry) =
        material.filterFormat() in formats || view == NoteView.Documents && material.content.any {
            it.text("mimeType").equals("application/pdf", ignoreCase = true)
        }
    return matchesFormat(entry) || entry.noteMaterialIds.any { linked[it]?.let(::matchesFormat) == true }
}

internal fun matchesNoteSearch(entry: LibraryEntry, query: String, linked: Map<String, LibraryEntry>): Boolean {
    val term = query.trim()
    if (term.isEmpty()) return true
    return sequenceOf(entry.title, entry.note, entry.readerBody, entry.noteFolder, entry.url)
        .plus(entry.noteMaterialIds.asSequence().mapNotNull { linked[it]?.title })
        .any { it.contains(term, ignoreCase = true) }
}

internal fun JSONObject.applyNoteOrganization(folder: String, pinned: Boolean, kind: NoteView?) {
    val name = cleanNoteFolder(folder)
    if (name.isBlank()) remove(NoteFolderKey) else put(NoteFolderKey, name)
    if (pinned) put(NotePinnedKey, true) else remove(NotePinnedKey)
    if (kind in setOf(NoteView.Documents, NoteView.Scans, NoteView.Instructions)) put(NoteKindKey, kind!!.name)
    else remove(NoteKindKey)
}

internal data class NoteEditorDraft(
    val title: String,
    val body: String,
    val folder: String,
    val pinned: Boolean,
    val kind: String?,
    val markdown: Boolean,
    val attachments: List<String>,
    val materialIds: List<String>,
    val baseMaterialIds: List<String> = materialIds,
    val baseFolder: String = folder,
    val basePinned: Boolean = pinned,
    val formatting: String = "",
    val baseAiTextFingerprint: String? = null,
    val autosaveNoteId: String? = null,
    val baseNoteFingerprint: String? = null,
) {
    fun encode() = JSONObject().put("title", title).put("body", body).put("folder", folder)
        .put("pinned", pinned).put("kind", kind).put("markdown", markdown)
        .put("attachments", JSONArray(attachments)).put("materialIds", JSONArray(materialIds))
        .put("baseMaterialIds", JSONArray(baseMaterialIds)).put("baseFolder", baseFolder).put("basePinned", basePinned)
        .put("formatting", formatting).put("baseAiTextFingerprint", baseAiTextFingerprint)
        .put("autosaveNoteId", autosaveNoteId).put("baseNoteFingerprint", baseNoteFingerprint)

    companion object {
        fun decode(raw: JSONObject) = NoteEditorDraft(raw.text("title"), raw.text("body"),
            raw.text("folder"), raw.optBoolean("pinned"), raw.text("kind").takeIf(String::isNotBlank),
            raw.optBoolean("markdown"), raw.optJSONArray("attachments")?.strings().orEmpty(),
            raw.optJSONArray("materialIds")?.strings().orEmpty(),
            (raw.optJSONArray("baseMaterialIds") ?: raw.optJSONArray("materialIds"))?.strings().orEmpty(),
            raw.optString("baseFolder", raw.text("folder")), raw.optBoolean("basePinned", raw.optBoolean("pinned")),
            raw.text("formatting"), raw.text("baseAiTextFingerprint").takeIf { it.matches(Regex("[a-f0-9]{64}")) },
            raw.text("autosaveNoteId").takeIf { value ->
                runCatching { java.util.UUID.fromString(value).toString() == value }.getOrDefault(false)
            }, raw.text("baseNoteFingerprint").takeIf { it.matches(Regex("[a-f0-9]{64}")) })
    }
}

internal class NoteDraftStorage(context: Context, projectId: String, noteId: String?) {
    private val directory = File(context.filesDir, "note-drafts/${projectId.ifBlank { "home" }}")
    private val key = noteId?.let { java.util.UUID.nameUUIDFromBytes(it.toByteArray()).toString() } ?: "new"
    private val draft = AtomicFile(File(directory, "$key.json"))
    private var completed = false
    val mediaRoot = File(directory, "$key-media")

    fun read(): NoteEditorDraft? = synchronized(lock) {
        runCatching { NoteEditorDraft.decode(JSONObject(String(draft.readFully(), Charsets.UTF_8))) }.getOrNull()
    }

    fun write(value: NoteEditorDraft) = synchronized(lock) {
        if (completed) return@synchronized
        check(directory.isDirectory || directory.mkdirs())
        val output = draft.startWrite()
        try {
            output.write(value.encode().toString().toByteArray(Charsets.UTF_8))
            draft.finishWrite(output)
        } catch (failure: Exception) {
            draft.failWrite(output)
            throw failure
        }
    }

    fun clearMetadata() = synchronized(lock) { if (!completed) draft.delete() }

    fun complete() = synchronized(lock) {
        completed = true
        draft.delete()
        mediaRoot.deleteRecursively()
    }

    private companion object { val lock = Any() }
}

internal fun insertNotePrefix(body: String, offset: Int, prefix: String): Pair<String, Int> {
    val position = offset.coerceIn(0, body.length)
    val start = body.lastIndexOf('\n', position - 1) + 1
    val next = body.substring(0, start) + prefix + body.substring(start)
    return next to (position + prefix.length)
}

internal fun NoteEditorDraft.materialsAgainst(current: List<String>): List<String> {
    val currentIds = current.toSet()
    val baseIds = baseMaterialIds.toSet()
    return (materialIds.filter { it in currentIds || it !in baseIds } + current.filterNot(baseIds::contains))
        .distinct()
}
