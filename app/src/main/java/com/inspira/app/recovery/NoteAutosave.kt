package com.inspira.app.recovery

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

private const val NoteAutosaveKey = "recoveryNoteAutosave"

private fun noteWriteFingerprint(data: Any): String =
    MessageDigest.getInstance("SHA-256").digest(data.toString().toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 255) }

internal fun LibraryEntry.noteEditableFingerprint(): String = noteWriteFingerprint(JSONArray(listOf(
    title, aiNoteText().fingerprint(), noteFolder, notePinned, json.text(NoteKindKey),
    JSONArray(attachments), JSONArray(noteMaterialIds),
)))

internal val NoteEditorDraft.hasSaveableContent: Boolean
    get() = title.isNotBlank() || body.isNotBlank() || attachments.isNotEmpty() || materialIds.isNotEmpty()

private fun NoteEditorDraft.autosaveFingerprint(): String = noteWriteFingerprint(JSONArray(listOf(
    title, body, folder, pinned, kind, markdown, JSONArray(attachments), JSONArray(materialIds), formatting,
)))

internal fun LibraryEntry.matchesCommittedNoteDraft(draft: NoteEditorDraft): Boolean {
    val previous = json.optJSONObject(NoteAutosaveKey) ?: return false
    return previous.text("write") == draft.autosaveFingerprint() && previous.text("saved") == noteEditableFingerprint()
}

internal fun LibraryStore.commitAuthoredNoteDraft(
    draft: NoteEditorDraft, draftMedia: File, existingId: String?, editSessionId: String? = null, checkActive: () -> Unit = {},
): LibraryEntry = synchronized(this) {
    checkActive()
    val id = existingId ?: checkNotNull(draft.autosaveNoteId) { "Черновик не подготовлен" }
    val current = find(id)
    check(current != null || existingId == null && draft.baseNoteFingerprint == null) {
        "Заметка больше недоступна. Черновик сохранён."
    }
    check(current == null || current.authoredNote) { "Запись изменилась. Черновик сохранён." }
    check(current != null || draft.hasSaveableContent) { "Добавьте заголовок, текст или вложение." }
    val writeId = draft.autosaveFingerprint()
    if (current != null) {
        val fingerprint = current.noteEditableFingerprint()
        if (current.matchesCommittedNoteDraft(draft)) return@synchronized current
        check(draft.baseNoteFingerprint == fingerprint) {
            "Заметка уже изменена. Черновик сохранён."
        }
    }

    val assets = draft.attachments.map(::JSONObject)
    for (asset in assets) {
        checkActive()
        val sha = asset.text("sha256")
        check(sha.matches(Regex("[a-f0-9]{64}"))) { "Одно из вложений недоступно. Добавьте его снова." }
        fun matches(file: File) = file.isFile && file.length() > 0 &&
            (!asset.has("byteSize") || file.length() == asset.optLong("byteSize"))
        val staged = draftMedia.resolve(sha)
        val installed = localFile(asset)
        if (installed != null && matches(installed) && (!staged.isFile || hash(installed) == sha)) continue
        check(matches(staged) && hash(staged) == sha) { "Вложение повреждено или недоступно. Добавьте его снова." }
        val temp = File.createTempFile(".note-", ".part", mediaRoot)
        try {
            staged.inputStream().use { input ->
                temp.outputStream().use { output -> copyBounded(input, output, staged.length(), checkActive) }
            }
            check(hash(temp) == sha) { "Вложение изменилось при сохранении." }
            checkActive()
            check(installVerifiedMediaDownload(temp, mediaRoot).name == sha) { "Вложение изменилось при сохранении." }
        } finally { temp.delete() }
    }
    fun configure(record: JSONObject) {
        val working = AiNoteText(draft.body, draft.formatting, draft.markdown)
        val previous = current?.json?.optJSONObject(NoteAutosaveKey)
        val existingCheckpoint = current != null && previous != null && editSessionId != null &&
            previous.text("session") == editSessionId && previous.text("saved") == current.noteEditableFingerprint() &&
            previous.optBoolean("checkpoint")
        val preserveVersion = current != null && current.aiNoteText() != working && !existingCheckpoint
        if (preserveVersion && current != null) record.preserveAiNoteVersion(current, working)
        if (current != null || draft.title.isNotBlank()) record.put("title", draft.title.trim()).put("recoveryTitleOrigin", "user")
        record.applyNoteOrganization(draft.folder, draft.pinned, NoteView.entries.firstOrNull { it.name == draft.kind })
        if (draft.markdown) record.put(NoteMarkdownKey, true) else record.remove(NoteMarkdownKey)
        if (draft.formatting.isBlank()) record.remove(NoteFormattingKey) else record.put(NoteFormattingKey, draft.formatting)
        if (draft.materialIds.isEmpty()) record.remove(NoteMaterialsKey) else record.putNoteMaterials(draft.materialIds)
        if (current == null) record.put("originalText", draft.body)
        else if (draft.body != current.readerBody) record.put("recoveryReadingText", draft.body).put(READER_LITERAL_EDIT_KEY, true)
        record.put(NoteAutosaveKey, JSONObject().put("write", writeId)
            .put("session", editSessionId).put("checkpoint", preserveVersion || existingCheckpoint)
            .put("saved", LibraryEntry(record).noteEditableFingerprint()))
    }
    val attachments = JSONArray(assets)
    checkActive()
    if (current == null) saveSharedContent(draft.body.ifBlank { draft.title }, attachments,
        importEdits = ImportEdits(title = draft.title), saveInNotes = true, noteId = id, configureNote = ::configure)
    else edit(id, requirePresent = true) { it.put("attachments", attachments); configure(it) }
    checkNotNull(find(id)) { "Не удалось прочитать сохранённую заметку" }
}
