package com.inspira.app.recovery

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayOutputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CapturePlacementTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun localDestinationUsesEvidenceAndPrioritizesAnInstructionOverLeisure() {
        assertNull(suggestCaptureDestination("Reels", emptyList()))
        assertEquals(CaptureDestination.Collections, suggestCaptureDestination("Юмор и танцевальный ролик", emptyList())?.destination)
        assertEquals(CaptureDestination.Library, suggestCaptureDestination("Урок: как снять танцевальный ролик", emptyList())?.destination)
        val scan = ImportFile(Uri.parse("content://fixture/document"), "Скан договора.pdf", "application/pdf", null, true)
        assertEquals(CaptureDestination.Notes, suggestCaptureDestination("", listOf(scan))?.destination)
        assertNull(suggestCaptureDestination("", listOf(scan.copy(name = "Пособие.pdf"))))
    }

    @Test fun localCaptureRanksOnlyUnambiguousTargetsAndKeepsPublicCaptionsOutOfPersonalNotes() {
        val trips = LibraryCollection("trips", "Travel Inspiration", 0)
        val astronomy = suggestCaptureDestination("How to photograph the night sky with a telescope", emptyList(),
            topic = "Наука", sections = listOf("Night Sky", "Stars"), collections = listOf(trips))
        assertEquals(CaptureDestination.Library, astronomy?.destination)
        assertEquals("Night Sky", astronomy?.section)
        assertEquals("trips", suggestCaptureDestination("New travel inspiration from Peru", emptyList(),
            collections = listOf(trips))?.collectionId)
        assertNull(suggestCaptureDestination("New travel inspiration from Peru", emptyList(),
            collections = listOf(trips, trips.copy(id = "other")))?.collectionId)
        assertNull(suggestCaptureDestination("Personal note: save this", emptyList()))
        assertNull(suggestCaptureDestination("GIVEAWAY: win our recipe box", emptyList()))
        LibraryStore(context).use { store ->
            val id = store.saveSharedContent("Поездка в Перу", JSONArray(), saveInNotes = true)
            val recommendation = suggestCaptureDestination("Travel inspiration", emptyList(),
                userText = "Заметка для себя: Поездка в Перу", notes = store.entries.value)
            assertEquals(CaptureDestination.Notes, recommendation?.destination)
            assertEquals(id, recommendation?.noteId)
        }
    }

    @Test fun aMaterialAndItsAttachmentsRemainSingleAcrossDestinations() = LibraryStore(context).use { store ->
        val gallery = store.createCollection("Сборник")
        val reference = store.saveSharedContent("Существующая заметка", JSONArray(), saveInNotes = true)
        val original = context.cacheDir.resolve("capture-asset").apply { writeText("immutable bytes") }
        val sha = hash(original)
        original.copyTo(store.mediaRoot.resolve(sha))
        val asset = JSONObject().put("id", "test-asset").put("sha256", sha).put("fileName", "$sha.pdf")
            .put("mimeType", "application/pdf").put("role", "CONTENT").put("byteSize", original.length())
        val material = store.saveSharedContent("Материал", JSONArray().put(asset), "Работа",
            collectionIds = setOf(gallery), topicSection = "Подготовка", importEdits = ImportEdits(note = "Мой комментарий",
                capturePlacement = CapturePlacement(inLibrary = true, inNotes = true, noteId = reference)))
        assertEquals(setOf(gallery), store.collectionsFor(material))
        assertEquals(listOf(material), store.find(reference)?.noteMaterialIds)
        assertEquals(0, store.find(reference)?.attachments?.size)
        assertEquals("Подготовка", store.find(material)?.topicSection)
        assertEquals("Мой комментарий", store.find(material)?.note)
        assertEquals(listOf(sha), store.mediaRoot.listFiles().orEmpty().filter { it.isFile }.map { it.name })
        store.setMembership(gallery, material, false)
        assertEquals(listOf(material), store.find(reference)?.noteMaterialIds)
        assertTrue(catalogCaptureEntries(store.entries.value, store.collections.value, emptySet()).any { it.id == material })
    }

    @Test fun outsideLibraryRemainsDiscoverableWhenItsLastDestinationDisappears() = LibraryStore(context).use { store ->
        val before = store.saveSharedContent("Старая запись", JSONArray())
        val gallery = store.createCollection("Подборка")
        val id = store.saveSharedContent("Развлечения", JSONArray(), collectionIds = setOf(gallery),
            importEdits = ImportEdits(capturePlacement = CapturePlacement(inLibrary = false)))
        fun visible() = catalogCaptureEntries(store.entries.value, store.collections.value, emptySet()).map(LibraryEntry::id)
        assertEquals(listOf(before), visible())
        store.setMembership(gallery, id, false)
        assertEquals(setOf(before, id), visible().toSet())
        assertNotNull(store.find(id))
    }

    @Test fun invalidNoteRollsBackNewLinkAndCollectionMembership() = LibraryStore(context).use { store ->
        val regular = store.saveSharedContent("Обычная запись", JSONArray())
        val gallery = store.createCollection("Подборка")
        val url = "https://fixture.invalid/invalid-note"
        assertThrows(IllegalArgumentException::class.java) {
            store.saveLinks(listOf(url), collectionIds = setOf(gallery), importEdits = ImportEdits(
                capturePlacement = CapturePlacement(inNotes = true, noteId = regular)))
        }
        assertNull(store.findImportLink(url))
        assertTrue(store.memberIds(gallery).isEmpty())
    }

    @Test fun restoresNoteLinkToMatchingLocalCanonicalMaterial() {
        val originalUrl = "https://fixture.invalid/reference?utm_source=old"
        val (archiveBytes, note, originalRecord) = LibraryStore(context, projectId = "8822dced-52de-4f0e-91c5-1385e4f65490").use { source ->
            val original = source.saveLinks(listOf(originalUrl), importEdits = ImportEdits(
                capturePlacement = CapturePlacement(inLibrary = false, inNotes = true))).single()
            val reference = source.entries.value.single { it.noteMaterialIds == listOf(original) }
            Triple(ByteArrayOutputStream().also(source::exportArchive).toByteArray(), reference.id, source.find(original)!!.json)
        }
        LibraryStore(context).use { target ->
            val local = "382cd310-bbeb-4c6e-8aa3-18fcb382d386"
            target.upsert(LibraryEntry(originalRecord.put("id", local)))
            target.importPortableArchive(archiveBytes.inputStream())
            assertEquals(listOf(local), target.find(note)?.noteMaterialIds)
            target.importPortableArchive(archiveBytes.inputStream())
            assertEquals(listOf(local), target.find(note)?.noteMaterialIds)
            assertEquals(2, target.entries.value.size)
        }
        LibraryStore(context).use { target ->
            assertNotNull(target.find(note)?.noteMaterialIds?.singleOrNull()?.let(target::find))
        }
    }

    @Test fun localFileJobsReadOldDraftsAndRetainNewPlacement() {
        val placement = CapturePlacement(false, true, "existing-note")
        val draft = ImportFileDraft(listOf("content://example/document"), emptySet(), "Договор.pdf", "", null, null,
            emptyList(), emptySet(), ImportEdits(capturePlacement = placement), generalCollection = true)
        assertEquals(placement, ImportFileDraft.decode(draft.encode()).edits.capturePlacement)
        assertTrue(ImportFileDraft.decode(draft.encode()).generalCollection)
        val old = draft.encode().apply { remove("placement"); remove("generalCollection") }
        assertEquals(CapturePlacement(), ImportFileDraft.decode(old).edits.capturePlacement)
        assertFalse(ImportFileDraft.decode(old).generalCollection)
    }

    @Test fun backgroundDuplicateConnectsTheExistingFileToRequestedDestinations() = LibraryStore(context).use { store ->
        val note = store.saveSharedContent("План", JSONArray(), saveInNotes = true)
        val gallery = store.createCollection("Документы")
        val asset = JSONObject().put("id", "pdf").put("role", "CONTENT").put("mimeType", "application/pdf")
            .put("sha256", "3".repeat(64))
        val attachments = JSONArray().put(asset)
        val original = store.saveSharedContent("", attachments)
        val job = store.putFileJob(ImportFileDraft(listOf("content://fixture/document"), emptySet(), "Договор.pdf", "",
            null, null, emptyList(), setOf(gallery), ImportEdits(capturePlacement = CapturePlacement(false, true, note))))
        store.claimFileJob(job.id, job.revision)
        val completed = store.finishFileJob(job.id, job.revision, attachments)
        assertEquals(ImportFileState.DUPLICATE, completed?.state)
        assertEquals(original, completed?.materialId)
        assertEquals(listOf(original), store.find(note)?.noteMaterialIds)
        assertEquals(setOf(gallery), store.collectionsFor(original))
        assertFalse(store.find(original)!!.captureOutsideLibrary)
        assertEquals(2, store.entries.value.size)
    }
}
