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

    @Test fun queuedNoteDraftAndMaterialCommentRemainSeparate() = LibraryStore(context).use { store ->
        store.createNoteFolder("Работа")
        val placement = CapturePlacement(inNotes = true,
            newNote = CaptureNoteDraft("Текст заметки", "Работа", pinned = true))
        val decoded = CapturePlacement.decode(placement.encode())
        assertEquals(placement, decoded)
        val id = store.saveSharedContent("Материал", JSONArray(), importEdits =
            ImportEdits(note = "Комментарий", capturePlacement = decoded))
        assertEquals("Комментарий", store.find(id)?.note)
        val note = store.entries.value.single { id in it.noteMaterialIds }
        assertEquals("Текст заметки", note.readerBody)
        assertEquals("Работа", note.noteFolder)
        assertTrue(note.notePinned)
    }

    @Test fun localDestinationUsesEvidenceAndPrioritizesAnInstructionOverLeisure() {
        assertNull(suggestCaptureDestination("Reels", emptyList()))
        assertEquals(CaptureDestination.Collections, suggestCaptureDestination("Юмор и танцевальный ролик", emptyList())?.destination)
        assertEquals(CaptureDestination.Library, suggestCaptureDestination("Урок: как снять танцевальный ролик", emptyList())?.destination)
        val scan = ImportFile(Uri.parse("content://fixture/document"), "Скан договора.pdf", "application/pdf", null, true)
        assertEquals(CaptureDestination.Notes, suggestCaptureDestination("", listOf(scan))?.destination)
        assertNull(suggestCaptureDestination("", listOf(scan.copy(name = "Пособие.pdf"))))
    }

    @Test fun starterCollectionsAreSuggestedOnlyWhenContentDisambiguatesThem() {
        val collections = starterCollections.map { LibraryCollection(it.name, it.name, 0) }
        fun suggest(text: String) = suggestCaptureDestination(text, emptyList(), collections = collections)
        assertEquals("Музыка и танцы", suggest("Свежий танцевальный ролик")?.collectionId)
        assertEquals("Путешествия", suggest("Карелия, красивые пейзажи")?.collectionId)
        assertNull(suggest("Юмор и танцевальный ролик")?.collectionId)
        assertEquals(CaptureDestination.Library, suggest("Урок: как снять танцевальный ролик")?.destination)
        assertNull(suggest("Reels")?.collectionId)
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

    @Test fun attachingAnOriginalRecoversTheSameMaterialFromProject() = LibraryStore(context).use { store ->
        val collection = store.createCollection("Документы")
        val note = store.saveSharedContent("Инструкции", JSONArray(), saveInNotes = true)
        val url = "https://vk.com/wall-123456_9"
        val id = store.saveLinks(listOf(url), topic = "Работа", collectionIds = setOf(collection),
            importEdits = ImportEdits(capturePlacement = CapturePlacement(inNotes = true, noteId = note))).single()
        store.edit(id) { it.put("state", "FAILED").put("error", "HTTP 403") }
        val failed = checkNotNull(store.find(id))
        assertNotNull(failed.catalogProjectReason())
        store.retryExistingImports(mapOf(id to failed.importRevision))
        val retry = checkNotNull(store.find(id))
        assertEquals("QUEUED", retry.state)
        assertEquals(failed.importRevision + 1, retry.importRevision)
        assertEquals(url, retry.url)
        store.edit(id) { it.put("state", "FAILED").put("error", "HTTP 403") }
        assertNotNull(store.find(id)?.catalogProjectReason())

        val bitmap = android.graphics.Bitmap.createBitmap(32, 24, android.graphics.Bitmap.Config.ARGB_8888)
        val local = context.cacheDir.resolve("capture-recovery.png")
        local.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        val sha = hash(local)
        local.copyTo(store.mediaRoot.resolve(sha))
        val original = JSONObject().put("id", "recovered-image").put("sha256", sha).put("fileName", "$sha.png")
            .put("mimeType", "image/png").put("role", "CONTENT")
        store.attachFiles(id, listOf(original))
        store.attachFiles(id, listOf(original))

        val restored = checkNotNull(store.find(id))
        assertNull(restored.catalogProjectReason())
        assertNull(restored.catalogCoverIssue(store))
        assertEquals(url, restored.url)
        assertEquals("Работа", restored.topic)
        assertEquals(setOf(collection), store.collectionsFor(id))
        assertEquals(listOf(id), store.find(note)?.noteMaterialIds)
        assertEquals(sha, restored.attachments.single().text("sha256"))
        assertEquals(2, store.entries.value.size)
    }

    @Test fun projectDistinguishesPosterFromVideoAndPreservesSourcePlaybackAndHiddenIntent() = LibraryStore(context).use { store ->
        val url = "https://www.instagram.com/reel/ProjectPosterExample/"
        val id = store.saveUrl(url)
        val poster = storedProjectImage(store, "poster", 0xff0055aa.toInt()).put("role", "POSTER")
        val other = storedProjectImage(store, "another-photo", 0xffbb1100.toInt())
        val video = context.cacheDir.resolve("project-video.mp4").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val digest = hash(video)
        video.copyTo(store.mediaRoot.resolve(digest))
        val localVideo = JSONObject().put("id", "clip").put("sha256", digest).put("mimeType", "video/mp4")
            .put("byteSize", video.length()).put("role", "CONTENT")
        store.edit(id) { it.put("state", "PARTIAL").put("attachments", JSONArray().put(poster))
            .put("webPublication", JSONObject().put("description", "Подпись ролика").put("instagramExpectedAssets", 1)) }
        assertNull(store.find(id)?.catalogProjectReason())
        assertEquals("Видео не загружено", store.find(id)?.catalogCoverIssue(store))
        store.attachFiles(id, listOf(other))
        assertEquals("Видео не загружено", store.find(id)?.catalogCoverIssue(store))
        store.attachFiles(id, listOf(localVideo))
        assertNull(store.find(id)?.catalogCoverIssue(store))
        assertEquals("PARTIAL", store.find(id)?.state)
        store.hideMedia(id, "clip")
        assertNull(store.find(id)?.catalogCoverIssue(store))

        val youtube = store.saveUrl("https://youtu.be/abcdefghijk")
        store.edit(youtube) { it.put("state", "PARTIAL").put("error", "YouTube воспроизводит ролик в источнике.") }
        assertNull(store.find(youtube)?.catalogProjectReason())
        assertNull(store.find(youtube)?.catalogCoverIssue(store))
    }

    @Test fun projectKeepsKnownCarouselSlotsAndRecognizesRestoredBytes() = LibraryStore(context).use { store ->
        val url = "https://www.instagram.com/p/ProjectCarouselExample/"
        val id = store.saveUrl(url)
        val first = storedProjectImage(store, "first-slide", 0xff008855.toInt())
        val second = storedProjectImage(store, "second-slide", 0xff7700bb.toInt())
        val other = storedProjectImage(store, "unrelated-slide", 0xff888888.toInt())
        val sourceFile = checkNotNull(store.localFile(second))
        val bytes = sourceFile.readBytes()
        assertTrue(sourceFile.delete())
        store.edit(id) { it.put("state", "PARTIAL").put("attachments", JSONArray().put(first).put(second))
            .put("webPublication", JSONObject().put("requestedUrl", url).put("instagramKind", "CAROUSEL")
                .put("instagramExpectedAssets", 2).put("instagramOriginalIds", JSONArray(listOf("first-slide", "second-slide")))) }
        assertEquals("Загружено оригиналов: 1 из 2", store.find(id)?.catalogCoverIssue(store))
        store.attachFiles(id, listOf(other))
        assertEquals("Загружено оригиналов: 1 из 2", store.find(id)?.catalogCoverIssue(store))
        sourceFile.writeBytes(bytes)
        store.attachFiles(id, listOf(second))
        assertNull(store.find(id)?.catalogCoverIssue(store))
        assertEquals(listOf("first-slide", "second-slide"), galleryAssets(store.find(id)!!, null).map { it.text("id") })

        val pin = LibraryEntry(JSONObject().put("sourceUrl", "https://www.pinterest.com/pin/12345/")
            .put("state", "READY").put("attachments", JSONArray().put(first))
            .put("webPublication", JSONObject().put("pinterestExpectedAssets", 2)
                .put("readerBlocks", JSONArray(List(2) { JSONObject().put("kind", "IMAGE").put("attachmentId", "first-slide") }))))
        assertNull(pin.projectOriginals(store)?.reason)
    }

    private fun storedProjectImage(store: LibraryStore, id: String, color: Int): JSONObject {
        val bitmap = android.graphics.Bitmap.createBitmap(32, 24, android.graphics.Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(color)
        val image = context.cacheDir.resolve("$id.png")
        image.outputStream().use { assertTrue(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
        bitmap.recycle()
        val digest = hash(image)
        image.copyTo(store.mediaRoot.resolve(digest), overwrite = true)
        return JSONObject().put("id", id).put("sha256", digest).put("mimeType", "image/png")
            .put("byteSize", image.length()).put("role", "CONTENT")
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
