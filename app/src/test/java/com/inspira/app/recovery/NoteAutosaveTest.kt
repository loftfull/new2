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
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NoteAutosaveTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun draftPromotesAttachmentAndReplaysExactlyOneNoteAfterReopening() {
        val profile = UUID.randomUUID().toString()
        val storage = NoteDraftStorage(context, profile, null)
        assertTrue(storage.mediaRoot.mkdirs())
        val staged = storage.mediaRoot.resolve("incoming").apply { writeText("private attachment") }
        val sha = hash(staged)
        val named = storage.mediaRoot.resolve(sha)
        assertTrue(staged.renameTo(named))
        val attachment = JSONObject().put("id", "asset").put("sha256", sha).put("byteSize", named.length())
        val id = UUID.randomUUID().toString()
        val draft = NoteEditorDraft("План", "  **Формат**\n", "Работа", true, null, true,
            listOf(attachment.toString()), emptyList(), autosaveNoteId = id)
        storage.write(draft)
        LibraryStore(context, projectId = profile).use { store ->
            val saved = store.commitAuthoredNoteDraft(draft, storage.mediaRoot, null)
            assertTrue(saved.matchesCommittedNoteDraft(draft))
            assertEquals(id, saved.id)
            assertEquals(draft.body, saved.readerBody)
            assertEquals("private attachment", store.localFile(saved.attachments.single())?.readText())
        }
        LibraryStore(context, projectId = profile).use { reopened ->
            val replay = reopened.commitAuthoredNoteDraft(checkNotNull(storage.read()), storage.mediaRoot, null)
            assertEquals(id, replay.id)
            assertTrue(replay.aiNoteVersions().isEmpty())
            storage.complete()
            assertEquals("private attachment", reopened.localFile(replay.attachments.single())?.readText())
        }
    }

    @Test fun missingMediaAndConcurrentRecordDoNotOverwriteSavedTextOrRecreateDeletedNote() {
        val profile = UUID.randomUUID().toString()
        val storage = NoteDraftStorage(context, profile, null)
        LibraryStore(context, projectId = profile).use { store ->
            val id = store.saveSharedContent("Исходник", JSONArray(), saveInNotes = true)
            val original = checkNotNull(store.find(id))
            val missing = JSONObject().put("id", "missing").put("sha256", "a".repeat(64))
            val draft = NoteEditorDraft(original.title, "Новая версия", "", false, null, false,
                listOf(missing.toString()), emptyList(), baseNoteFingerprint = original.noteEditableFingerprint())
            storage.write(draft)
            assertThrows(IllegalStateException::class.java) { store.commitAuthoredNoteDraft(draft, storage.mediaRoot, id) }
            assertEquals("Исходник", store.find(id)?.readerBody)
            assertEquals(draft, storage.read())
            val committed = store.commitAuthoredNoteDraft(draft.copy(attachments = emptyList()), storage.mediaRoot, id)
            assertEquals("Новая версия", committed.readerBody)
            assertEquals(listOf("Исходник"), committed.aiNoteVersions().map { it.text.body })
            val legacy = draft.copy(title = committed.title, body = committed.readerBody, attachments = emptyList(),
                folder = "Устаревшая папка", baseNoteFingerprint = null, baseAiTextFingerprint = committed.aiNoteText().fingerprint())
            assertThrows(IllegalStateException::class.java) { store.commitAuthoredNoteDraft(legacy, storage.mediaRoot, id) }
            assertEquals("", store.find(id)?.noteFolder)
            val cleared = store.commitAuthoredNoteDraft(legacy.copy(title = "", folder = "",
                baseNoteFingerprint = committed.noteEditableFingerprint()), storage.mediaRoot, id)
            assertEquals("", cleared.title)
            assertEquals("Новая версия", cleared.readerBody)
            store.edit(id) { it.put("title", "Другая правка") }
            assertThrows(IllegalStateException::class.java) {
                store.commitAuthoredNoteDraft(draft.copy(attachments = emptyList()), storage.mediaRoot, id)
            }
            assertThrows(IllegalStateException::class.java) {
                store.commitAuthoredNoteDraft(draft.copy(attachments = emptyList()), storage.mediaRoot, UUID.randomUUID().toString())
            }
            assertEquals("Другая правка", store.find(id)?.title)
        }
    }

    @Test fun backgroundSavesCoalesceTypingButAnotherEditingSessionKeepsItsOwnCheckpoint() {
        LibraryStore(context, projectId = UUID.randomUUID().toString()).use { store ->
            val id = store.saveSharedContent("Первая версия", JSONArray(), saveInNotes = true)
            val original = checkNotNull(store.find(id))
            val scratch = NoteDraftStorage(context, store.projectId, id).mediaRoot
            val baseline = NoteEditorDraft(original.title, "Быстрая правка", "", false, null, false,
                emptyList(), emptyList(), baseNoteFingerprint = original.noteEditableFingerprint())
            val intermediate = store.commitAuthoredNoteDraft(baseline, scratch, id, "editor-session-one")
            val finished = store.commitAuthoredNoteDraft(baseline.copy(body = "Готовый текст",
                baseNoteFingerprint = intermediate.noteEditableFingerprint()), scratch, id, "editor-session-one")
            assertEquals(listOf("Первая версия"), finished.aiNoteVersions().map { it.text.body })
            val nextSession = store.commitAuthoredNoteDraft(baseline.copy(body = "Правки после открытия",
                baseNoteFingerprint = finished.noteEditableFingerprint()), scratch, id, "editor-session-two")
            assertEquals(listOf("Готовый текст", "Первая версия"), nextSession.aiNoteVersions().map { it.text.body })
        }
    }
}
