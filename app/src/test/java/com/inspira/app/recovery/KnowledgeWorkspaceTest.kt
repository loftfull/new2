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
import java.io.ByteArrayOutputStream
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class KnowledgeWorkspaceTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Test fun noteFoldersRoundTripAndRenameAndRemoveWithoutDeletingTrashedNotes() {
        LibraryStore(context, projectId = UUID.randomUUID().toString()).use { source ->
            source.createNoteFolder("Работа")
            source.createNoteFolder("  Пустая   папка  ")
            val material = source.saveSharedContent("Инструкция для команды", JSONArray())
            val noteId = source.saveSharedContent("", JSONArray(), saveInNotes = true, configureNote = {
                it.applyNoteOrganization("работа", true, NoteView.Instructions)
                it.putNoteMaterials(listOf(material))
                it.put(NoteMarkdownKey, true)
            })
            val blocked = runCatching { source.changeNoteFolder("Работа", "пустая папка") }
            assertTrue(blocked.isFailure)
            assertEquals("работа", source.find(noteId)?.noteFolder)
            source.setDeleted(noteId, true)
            source.changeNoteFolder("Работа", "Команда")
            source.setDeleted(noteId, false)
            assertEquals("Команда", source.find(noteId)?.noteFolder)
            val archive = ByteArrayOutputStream().also(source::exportArchive).toByteArray()
            LibraryStore(context, projectId = UUID.randomUUID().toString()).use { target ->
                assertTrue(target.noteFolders.value.isEmpty())
                repeat(2) { target.importPortableArchive(archive.inputStream()) }
                assertEquals(setOf("Команда", "Пустая папка"), target.noteFolders.value.toSet())
                val restored = checkNotNull(target.find(noteId))
                assertTrue(restored.notePinned)
                assertFalse(restored.favorite)
                assertTrue(restored.json.optBoolean(NoteMarkdownKey))
                assertEquals(listOf(material), restored.noteMaterialIds)
                assertNull(restored.catalogProjectReason())
                assertTrue(matchesNoteSearch(restored, "для команды", target.entries.value.associateBy(LibraryEntry::id)))
                target.setDeleted(noteId, true)
                target.changeNoteFolder("команда", null)
                target.setDeleted(noteId, false)
                assertEquals("", target.find(noteId)?.noteFolder)
                assertTrue(target.find(noteId)?.notePinned == true)
                assertNotNull(target.find(material))
            }
        }
    }

    @Test fun draftsPersistInOneProfileMergeNewReferencesAndCannotReappearAfterSave() {
        val profile = UUID.randomUUID().toString()
        val first = NoteDraftStorage(context, profile, "note")
        val base = List(110) { "old-$it" }
        val draft = NoteEditorDraft("Инструкция", "- [ ] Проверить", "Работа", true, "Instructions", true,
            emptyList(), base.drop(1) + "new-local", base)
        first.write(draft)
        assertNull(NoteDraftStorage(context, "different-profile", "note").read())
        assertNull(NoteDraftStorage(context, profile, "different-note").read())
        val reopened = NoteDraftStorage(context, profile, "note")
        assertEquals(draft, reopened.read())
        val current = base - "old-1" + "new-share"
        assertEquals(base.drop(2) + listOf("new-local", "new-share"), reopened.read()?.materialsAgainst(current))
        reopened.complete()
        reopened.write(draft)
        assertNull(NoteDraftStorage(context, profile, "note").read())
        assertEquals("Задачи\n- [ ] Тест" to 14, insertNotePrefix("Задачи\nТест", 8, "- [ ] "))
    }

    @Test fun mixedAttachmentNotesAppearUnderDocumentsAndRulesArePerProfile() {
        val entry = LibraryEntry(JSONObject().put("id", "mixed").put("recoverySavedInNotes", true)
            .put("attachments", JSONArray()
                .put(JSONObject().put("mimeType", "image/png").put("role", "CONTENT"))
                .put(JSONObject().put("mimeType", "application/pdf").put("role", "CONTENT"))))
        assertTrue(matchesNoteView(entry, NoteView.Documents, emptyMap()))
        assertFalse(matchesNoteView(entry, NoteView.Important, emptyMap()))
        val profile = UUID.randomUUID().toString()
        val key = checkNotNull(captureRuleKey(listOf("https://www.instagram.com/reel/fixture/"), false, null))
        val settings = ImportPreferences(context, profile)
        settings.saveCaptureRule(key, CaptureDestination.Collections)
        assertEquals(CaptureDestination.Collections, ImportPreferences(context, profile).captureRules()[key])
        assertTrue(ImportPreferences(context, "unrelated").captureRules().isEmpty())
        assertNull(captureRuleKey(listOf("https://example.com", "https://other.example"), false, null))
        assertNull(captureRuleKey(listOf("https://example.com"), true, null))
        assertEquals("Файлы", captureRuleKey(emptyList(), true, null))
        settings.saveCaptureRule(key, null)
        assertTrue(settings.captureRules().isEmpty())
    }
}
