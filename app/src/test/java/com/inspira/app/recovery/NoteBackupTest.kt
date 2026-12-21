package com.inspira.app.recovery

import android.content.ClipData
import android.content.Context
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayOutputStream
import java.util.UUID
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@OptIn(ExperimentalTextApi::class)
class NoteBackupTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun clipboardDraftAndZipKeepFormattedTextAndNoteLinks() {
        val rich = requireNotNull(clipboardNoteText(ClipData.newHtmlText("formatted", "зделать сайт",
            "<b>зделать</b> <a href=\"https://example.org\">сайт</a>")))
        assertEquals(FontWeight.Bold, rich.spanStyles.first().item.fontWeight)
        assertEquals("https://example.org", rich.getUrlAnnotations(0, rich.length).single().item.url)
        val corrected = reviseNoteFormatting(rich, OcrProofreader(emptySet(), emptySet()), ProofreadingOptions())
        assertEquals("сделать сайт", corrected.text)
        assertEquals(FontWeight.Bold, corrected.spanStyles.first().item.fontWeight)
        assertEquals("сайт", corrected.getUrlAnnotations(0, corrected.length).single().let { corrected.text.substring(it.start, it.end) })
        val edited = TextFieldValue(AnnotatedString("До После"), TextRange(3)).insertNoteText(corrected)
        val formatting = noteFormatting(edited.annotatedString)
        val draft = NoteEditorDraft("План", edited.text, "Работа", true, null, false, emptyList(), emptyList(), formatting = formatting)
        val draftStorage = NoteDraftStorage(context, UUID.randomUUID().toString(), null)
        draftStorage.write(draft)
        assertEquals(draft, draftStorage.read())
        draftStorage.complete()

        LibraryStore(context, projectId = UUID.randomUUID().toString()).use { source ->
            val referenced = source.saveSharedContent("Ссылка на материал", JSONArray())
            val note = source.saveSharedContent(edited.text, JSONArray(), saveInNotes = true, configureNote = {
                it.put(NoteFormattingKey, formatting)
                it.putNoteMaterials(listOf(referenced))
                it.applyNoteOrganization("Работа", true, NoteView.Instructions)
            })
            val zip = ByteArrayOutputStream().also(source::exportArchive).toByteArray()
            LibraryStore(context, projectId = UUID.randomUUID().toString()).use { restored ->
                restored.importPortableArchive(zip.inputStream())
                val saved = checkNotNull(restored.find(note))
                assertEquals(edited.text, saved.readerBody)
                assertEquals(formatting, saved.json.text(NoteFormattingKey))
                assertEquals("Работа", saved.noteFolder)
                assertTrue(saved.notePinned)
                assertEquals(listOf(referenced), saved.noteMaterialIds)
            }
        }
    }

    @Test fun deviceSnapshotRestoresFreshHomeOnceWithoutReplacingLaterEdits() {
        val snapshot = context.filesDir.resolve("device-recovery/library.zip")
        snapshot.parentFile?.mkdirs()
        LibraryStore(context, projectId = UUID.randomUUID().toString()).use { source ->
            val note = source.saveSharedContent("Восстановленная заметка", JSONArray(), saveInNotes = true)
            source.exportArchive(snapshot.outputStream())
            assertTrue(restoreDeviceLibrarySnapshot(context))
            val home = LibraryStore.get(context)
            assertEquals("Восстановленная заметка", home.find(note)?.readerBody)
            home.edit(note) { it.put("title", "Поменял после восстановления") }
            assertFalse(restoreDeviceLibrarySnapshot(context))
            assertEquals("Поменял после восстановления", home.find(note)?.title)
        }
    }

    @Test fun deviceSnapshotDoesNotMergeIntoAnExistingDatabaseWithoutAStartupMarker() {
        val home = LibraryStore.get(context)
        val local = home.saveSharedContent("Локальная заметка", JSONArray(), saveInNotes = true)
        val snapshot = context.filesDir.resolve("device-recovery/library.zip")
        snapshot.parentFile?.mkdirs()
        LibraryStore(context, projectId = UUID.randomUUID().toString()).use { source ->
            val imported = source.saveSharedContent("Заметка из старой копии", JSONArray(), saveInNotes = true)
            source.exportArchive(snapshot.outputStream())
            assertFalse(restoreDeviceLibrarySnapshot(context))
            assertNotNull(home.find(local))
            assertNull(home.find(imported))
        }
    }
}
