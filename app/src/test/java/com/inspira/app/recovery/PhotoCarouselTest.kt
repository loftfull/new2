package com.inspira.app.recovery

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PhotoCarouselTest {
    private lateinit var context: Context
    private lateinit var store: LibraryStore

    @Before fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase("recovery-library.db")
        store = LibraryStore(context)
    }

    @After fun close() = store.close()

    @Test fun savesOrderedSlidesWithPerPhotoOriginAndReusesTheOriginalFiles() {
        val one = photo("one", "first file")
        val two = photo("two", "second file")
        val duplicate = photo("same", "first file")
        val first = post("first", one, two)
        val second = post("second", duplicate)
        val initial = store.entries.value.associate { it.id to it.json.toString() }
        val before = store.mediaRoot.list().orEmpty().toSet()
        val order = listOf(choice(second, duplicate), choice(first, two), choice(first, one))
        val id = store.savePhotoCarousel(order, "Кадры с прогулки #Чужаяметка", "Город", "Вечер",
            CarouselImportOrganization(tags = listOf("Моя подборка")))
        val carousel = requireNotNull(store.find(id))
        assertEquals("Город", carousel.topic)
        assertEquals("Вечер", carousel.json.getJSONObject("recoveryTopicSection").getString("name"))
        assertEquals("Карусель", carousel.format)
        assertEquals("Кадры с прогулки #Чужаяметка", carousel.title)
        assertEquals(listOf("Моя подборка"), carousel.tags)
        assertTrue(carousel.json.optBoolean(ConfirmedImportTagsKey))
        assertEquals("READY", carousel.state)
        assertFalse(carousel.collectionOnly)
        assertTrue(carousel.url.isEmpty())
        assertTrue(id in store.search("прогулки"))
        val gallery = galleryAssets(carousel, null)
        assertEquals(order, gallery.map { asset -> carouselPhotoOrigin(asset)!!.let {
            CarouselPhotoSelection(it.materialId, it.attachmentId, it.sha256)
        } })
        assertEquals(listOf("https://example.org/second", "https://example.org/first", "https://example.org/first"),
            gallery.map { carouselPhotoOrigin(it)?.url })
        assertEquals(3, gallery.map { it.text("id") }.distinct().size)
        assertEquals(store.localFile(gallery.first()), store.localFile(gallery.last()))
        assertEquals(before, store.mediaRoot.list().orEmpty().toSet())
        assertEquals(initial, store.entries.value.filter { it.id != id }.associate { it.id to it.json.toString() })

        store.hideMedia(id, gallery.first().text("id"))
        assertEquals(gallery.drop(1).map { it.text("id") }, galleryAssets(store.find(id)!!, null).map { it.text("id") })
        assertEquals(initial, store.entries.value.filter { it.id != id }.associate { it.id to it.json.toString() })
    }

    @Test fun oneInvalidSelectionDoesNotSaveAnything() {
        val a = photo("a", "first photo")
        val b = photo("b", "second photo")
        val first = post("a", a)
        val second = post("b", b)
        val selected = listOf(choice(first, a), choice(second, b))
        val initial = store.entries.value.map(LibraryEntry::id).toSet()
        assertThrows(IllegalArgumentException::class.java) { store.savePhotoCarousel(listOf(selected.first()), "", null) }
        assertThrows(IllegalArgumentException::class.java) { store.savePhotoCarousel(List(2) { selected.first() }, "", null) }
        store.hideMedia(second, b.text("id"))
        assertThrows(IllegalStateException::class.java) { store.savePhotoCarousel(selected, "", null) }
        store.restoreHiddenMedia(second)
        store.localFile(b)!!.writeText("invalid bytes")
        assertThrows(IllegalStateException::class.java) { store.savePhotoCarousel(selected, "", null) }
        assertEquals(initial, store.entries.value.map(LibraryEntry::id).toSet())
    }

    @Test fun sharedBlobIsHashedOnceOutsideTheStoreMonitor() {
        val first = photo("one-shared", "shared pixels")
        val second = photo("two-shared", "shared pixels")
        val one = post("one-shared", first)
        val two = post("two-shared", second)
        val calls = mutableListOf<String>()
        val id = store.savePhotoCarousel(listOf(choice(one, first), choice(two, second)), "", null, null) { file ->
            assertFalse(Thread.holdsLock(store))
            calls += file.name
            hash(file)
        }
        assertEquals(listOf(first.text("sha256")), calls)
        assertEquals(2, galleryAssets(store.find(id)!!, null).size)
    }

    @Test fun photoHiddenDuringVerificationIsRejectedBeforeInsert() {
        val first = photo("still", "first selected photo")
        val second = photo("hidden-later", "second selected photo")
        val one = post("still", first)
        val two = post("hidden-later", second)
        assertThrows(IllegalStateException::class.java) {
            store.savePhotoCarousel(listOf(choice(one, first), choice(two, second)), "", null, null) { file ->
                assertFalse(Thread.holdsLock(store))
                if (file.name == second.text("sha256")) store.hideMedia(two, second.text("id"))
                hash(file)
            }
        }
        assertEquals(setOf(one, two), store.entries.value.map(LibraryEntry::id).toSet())
    }

    @Test fun changedFileVersionAfterItsHashIsRejectedBeforeInsert() {
        val first = photo("verified-first", "first photo")
        val second = photo("verified-last", "other photo")
        val one = post("verified-first", first)
        val two = post("verified-last", second)
        assertThrows(IllegalStateException::class.java) {
            store.savePhotoCarousel(listOf(choice(one, first), choice(two, second)), "", null, null) { file ->
                if (file.name == second.text("sha256")) {
                    val earlier = store.localFile(first)!!
                    earlier.writeText("first PHOTO") // Deliberately keep the length unchanged.
                    check(earlier.setLastModified(earlier.lastModified() + 5_000))
                }
                hash(file)
            }
        }
        assertEquals(setOf(one, two), store.entries.value.map(LibraryEntry::id).toSet())
    }

    @Test fun candidatesSkipHiddenSnapshotsMissingFilesAndVideoCoversButIncludeFrames() {
        val hidden = photo("hidden", "hidden")
        val snapshot = photo("snapshot", "snapshot")
        val unavailable = photo("unavailable", "missing")
        val frame = photo("frame", "captured frame").put("role", "FRAME")
        val cover = photo("cover", "video poster").put("role", "POSTER")
        val video = photo("video", "video fixture").put("mimeType", "video/mp4")
        val id = post("filtered", hidden, snapshot, unavailable, frame, cover, video)
        store.hideMedia(id, hidden.text("id"))
        store.edit(id) { it.put("recoverySnapshotAttachmentId", snapshot.text("id")) }
        assertTrue(store.localFile(unavailable)!!.delete())
        val candidates = carouselPhotoCandidates(listOf(store.find(id)!!), store)
        assertEquals(listOf(choice(id, frame)), candidates.map(CarouselPhotoCandidate::selection))
        assertEquals(CarouselPhotoSource.VideoFrame, candidates.single().source)
    }

    @Test fun candidatesExposeNestedSlidesIndividuallyAndSkipPostersOfUnloadedVideos() {
        val first = photo("child-first", "first selected photo")
        val second = photo("child-second", "another selected photo")
        val original = post("origin", first, second)
        val originalSelection = listOf(choice(original, second), choice(original, first))
        val album = store.savePhotoCarousel(originalSelection, "Подборка", null)
        val poster = photo("unloaded-poster", "external video poster").put("role", "POSTER")
        val video = store.saveUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ")
        store.attachFiles(video, listOf(poster))

        val snapshots = listOf(album, video).map { checkNotNull(store.find(it)) }
        val candidates = carouselPhotoCandidates(snapshots, store)
        assertTrue(candidates.all { it.selection.materialId == album && it.source == CarouselPhotoSource.Carousel })
        assertEquals(listOf(1, 2), candidates.map(CarouselPhotoCandidate::sourcePosition))
        assertEquals(originalSelection.map(CarouselPhotoSelection::sha256), candidates.map { it.selection.sha256 })

        val nested = store.savePhotoCarousel(candidates.map(CarouselPhotoCandidate::selection), "", null)
        store.setDeleted(original, true)
        store.setDeleted(album, true)
        val slides = galleryAssets(checkNotNull(store.find(nested)), null)
        assertEquals(originalSelection.map(CarouselPhotoSelection::sha256), slides.map { it.text("sha256") })
        assertTrue(slides.all { store.localFile(it)?.isFile == true })
    }

    @Test fun exportAndImportPreserveSlidesAndDeduplicatePayloadFiles() {
        val a = photo("source-a", "shared file")
        val b = photo("source-b", "shared file")
        val one = post("zip-a", a)
        val two = post("zip-b", b)
        val id = store.savePhotoCarousel(listOf(choice(two, b), choice(one, a)), "", null)
        val bytes = ByteArrayOutputStream().also(store::exportArchive).toByteArray()
        val filenames = ZipInputStream(bytes.inputStream()).use { zip ->
            buildList { while (true) add(zip.nextEntry?.name ?: break) }
        }
        assertEquals(1, filenames.count { it.startsWith("library-media/") && it != "library-media/" })
        store.close()
        context.deleteDatabase("recovery-library.db")
        store = LibraryStore(context)
        assertEquals(3, store.importArchive(bytes.inputStream()))
        val carousel = store.find(id)!!
        assertEquals("Карусель · 2 фото", carousel.title)
        assertEquals("Без темы", carousel.topic)
        assertEquals(listOf(two, one), galleryAssets(carousel, null).map { carouselPhotoOrigin(it)?.materialId })
    }

    @Test fun restoreMapsVerifiedSameLinkOriginToTheLocalMaterialAndAttachment() {
        val a = photo("original", "existing photo")
        val b = photo("another", "other photo")
        val one = post("canonical", a)
        val two = post("other", b)
        val id = store.savePhotoCarousel(listOf(choice(one, a), choice(two, b)), "", null)
        val bytes = ByteArrayOutputStream().also(store::exportArchive).toByteArray()
        store.close()
        context.deleteDatabase("recovery-library.db")
        store = LibraryStore(context)
        val replacementAsset = photo("known-local", "existing photo")
        val replacement = post("canonical", replacementAsset)
        assertEquals(2, store.importArchive(bytes.inputStream()))
        val slide = galleryAssets(store.find(id)!!, null).first()
        assertEquals(replacement, carouselPhotoOrigin(slide)?.materialId)
        assertEquals("known-local", carouselPhotoOrigin(slide)?.attachmentId)
        assertEquals(one, slide.getJSONObject("recoveryCarouselOriginalOrigin").getString("materialId"))
    }

    @Test fun replacementKeepsTheImmutableSlideOriginAndNestedAlbumsRetainTheSourceUrl() {
        val sourcePhoto = photo("source", "original image")
        val otherPhoto = photo("other", "another image")
        val source = post("source-photo", sourcePhoto)
        val other = post("other-photo", otherPhoto)
        val album = store.savePhotoCarousel(listOf(choice(source, sourcePhoto), choice(other, otherPhoto)), "Первый альбом", null)
        val slide = galleryAssets(store.find(album)!!, null).first()
        val anchor = requireNotNull(carouselPhotoOrigin(slide))
        assertEquals(source, anchor.materialId)
        assertEquals("https://example.org/source-photo", anchor.url)

        fun replace(current: JSONObject, name: String): JSONObject {
            val temporary = context.cacheDir.resolve("$name.png").apply { writeText(name) }
            val asset = JSONObject().put("id", name).put("sha256", hash(temporary)).put("fileName", temporary.name)
                .put("mimeType", "image/png").put("byteSize", temporary.length())
                .put("sourceAttachmentId", current.text("id")).put("sourceSha256", current.text("sha256"))
                .put("recoveryCarouselOrigin", JSONObject().put("materialId", "wrong-source"))
            return store.replaceImage(album, slide.text("id"), PreparedImage(asset, temporary))
        }
        val firstEdit = replace(slide, "first-edit")
        val secondEdit = replace(firstEdit, "second-edit")
        assertEquals(anchor, carouselPhotoOrigin(firstEdit))
        assertEquals(anchor, carouselPhotoOrigin(secondEdit))
        assertEquals(slide.text("id"), secondEdit.text("id"))
        assertEquals(anchor.sha256, secondEdit.text("recoveryOriginalSha256"))
        assertNotEquals(anchor.sha256, secondEdit.text("sha256"))

        val nested = store.savePhotoCarousel(listOf(choice(album, secondEdit), choice(other, otherPhoto)), "Второй альбом", null)
        val nestedSlide = galleryAssets(store.find(nested)!!, null).first()
        val nestedOrigin = requireNotNull(carouselPhotoOrigin(nestedSlide))
        assertEquals(album, nestedOrigin.materialId)
        assertEquals(secondEdit.text("recoveryRenderedVariantId"), nestedOrigin.attachmentId)
        assertEquals(secondEdit.text("sha256"), nestedOrigin.sha256)
        assertEquals(anchor.url, nestedOrigin.url)
        assertEquals(anchor.materialId, nestedSlide.getJSONObject("recoveryCarouselOriginalOrigin").getString("materialId"))
        assertEquals(anchor.sha256, nestedSlide.getJSONObject("recoveryCarouselOriginalOrigin").getString("sha256"))
        assertEquals(store.localFile(secondEdit), store.localFile(nestedSlide))

        store.restoreImage(album, slide.text("id"))
        val restored = galleryAssets(store.find(album)!!, null).first()
        assertEquals(anchor, carouselPhotoOrigin(restored))
        assertEquals(slide.text("sha256"), restored.text("sha256"))
        assertEquals(nestedOrigin, carouselPhotoOrigin(galleryAssets(store.find(nested)!!, null).first()))
    }

    private fun post(path: String, vararg assets: JSONObject): String = store.saveUrl("https://example.org/$path").also {
        store.attachFiles(it, assets.toList())
    }

    private fun photo(id: String, fixture: String): JSONObject {
        val temp = context.cacheDir.resolve("carousel-fixture-$id").apply { writeText(fixture) }
        val sha = hash(temp)
        val blob = store.mediaRoot.resolve(sha)
        if (!blob.exists()) temp.copyTo(blob)
        return JSONObject().put("id", id).put("sha256", sha).put("fileName", "$id.png").put("role", "CONTENT")
            .put("mimeType", "image/png").put("byteSize", blob.length())
    }

    private fun choice(id: String, photo: JSONObject) = CarouselPhotoSelection(id, photo.text("id"), photo.text("sha256"))
}
