package com.inspira.app.recovery

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayOutputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CollectionProjectionTest {
    @Test fun generalCollectionIsLazySharedAndOnlyUsedWhenNoFolderIsChosen() {
        store.let { store ->
            val folder = store.createCollection("Папка для импорта")
            val first = store.saveLinks(listOf("https://example.org/general-target"), generalCollection = true).single()
            val second = store.saveSharedContent("Локальный текст", JSONArray(), generalCollection = true)
            val explicit = store.saveLinks(listOf("https://example.org/explicit-target"),
                collectionIds = setOf(folder), generalCollection = true).single()
            val onlyTopic = store.saveLinks(listOf("https://example.org/topic-target"), topic = "Фото").single()
            val general = store.collections.value.single { it.name == GENERAL_COLLECTION_NAME }
            assertEquals(setOf(first, second), store.memberIds(general.id))
            assertEquals(setOf(folder), store.collectionsFor(explicit))
            assertTrue(store.collectionsFor(onlyTopic).isEmpty())
            assertEquals("Фото", store.find(onlyTopic)?.topic)
            store.setMaterialTopic(onlyTopic, "Учёба")
            assertEquals("Учёба", store.find(onlyTopic)?.topic)
            store.setMaterialTopic(onlyTopic, null)
            assertFalse(store.find(onlyTopic)!!.json.optBoolean("recoveryTopicEdited"))
        }
    }

    private lateinit var context: Context
    private lateinit var store: LibraryStore

    @Before fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase("recovery-library.db")
        store = LibraryStore(context)
    }

    @After fun close() = store.close()

    private fun photo(id: String, bytes: String): JSONObject {
        val file = context.cacheDir.resolve("projection-$id").apply { writeText(bytes) }
        val sha = hash(file)
        file.copyTo(store.mediaRoot.resolve(sha), overwrite = true)
        return JSONObject().put("id", id).put("sha256", sha).put("mimeType", "image/png")
            .put("fileName", "$id.png").put("role", "CONTENT").put("byteSize", file.length())
    }

    @Test fun collectionPhotoAndStyleRoundTripWithAnEmptyCollection() {
        val id = store.createCollection("Авто")
        val prepared = context.cacheDir.resolve("collection-prepared.jpg").apply { writeText("prepared cover bytes") }
        store.setCollectionCover(id, CollectionCover(CoverPreset.Auto, CoverStyle.Warm), prepared)
        val edited = store.collections.value.single()
        assertEquals(0, edited.count)
        assertEquals(hash(prepared), edited.cover.photoSha)
        val zip = ByteArrayOutputStream().also(store::exportArchive).toByteArray()
        store.close()
        context.deleteDatabase("recovery-library.db")
        check(context.filesDir.resolve("library-media/${edited.cover.photoSha}").delete())
        store = LibraryStore(context)
        assertEquals(0, store.importArchive(zip.inputStream()))
        assertEquals(edited, store.collections.value.single())
        assertEquals("prepared cover bytes", store.collectionCoverFile(edited.cover)?.readText())
        store.setCollectionCover(id, CollectionCover())
        assertEquals(CollectionCover(), store.collections.value.single().cover)
    }

    @Test fun openingVersionFourAddsDefaultCoversWithoutLosingMembership() {
        val entry = store.saveUrl("https://example.org/version-four-collection")
        val id = store.createCollection("Архив", entry)
        store.writableDatabase.apply {
            execSQL("ALTER TABLE collections RENAME TO collections_with_covers")
            execSQL("CREATE TABLE collections(id TEXT PRIMARY KEY NOT NULL,name TEXT NOT NULL UNIQUE)")
            execSQL("INSERT INTO collections(id,name) SELECT id,name FROM collections_with_covers")
            execSQL("DROP TABLE collections_with_covers")
            version = 4
        }
        store.close()
        store = LibraryStore(context)
        store.refresh()
        assertEquals(setOf(entry), store.memberIds(id))
        assertEquals(LibraryCollection(id, "Архив", 1, visibleMembers = setOf(entry)), store.collections.value.single())
    }

    @Test fun migrationRebuildsPhotoProvenanceAndKeepsCurrentFtsAndArchiveFields() {
        val source = store.saveUrl("https://example.org/old-projection")
        val asset = photo("old-photo", "old photo pixels")
        store.attachFiles(source, listOf(asset))
        store.setReaderBody(source, "editedneedle")
        val collection = store.createCollection("Recovered collection")
        val copy = store.savePartToCollection(source, PostPart.Media(asset), collection)
        val payload = store.find(copy)!!.json.toString()
        for (oldVersion in 1..3) {
            val db = store.writableDatabase
            db.execSQL("DROP TABLE collection_photo_copies")
            db.execSQL("DROP INDEX collection_members_by_material")
            if (oldVersion < 3) {
                db.execSQL("UPDATE material_fts SET body='expiredneedle' WHERE id=?", arrayOf(source))
            }
            db.version = oldVersion
            store.close()
            store = LibraryStore(context)

            assertEquals(7, store.readableDatabase.version)
            assertEquals(setOf(collection), store.collectionsWithAllPhotos(source))
            assertEquals(setOf(collection), store.collectionsFor(copy))
            assertEquals(setOf(source), store.search("editedneedle"))
            assertTrue(store.search("expiredneedle").isEmpty())
            assertEquals(payload, store.find(copy)!!.json.toString())
        }
    }

    @Test fun onlyCopiesOfCurrentPhotosFromThisPostCountAcrossCollectionsAndRestore() {
        val source = store.saveUrl("https://example.org/projected-photos")
        val first = photo("first", "first photo pixels")
        val second = photo("second", "second photo pixels")
        store.attachFiles(source, listOf(first, second))

        val all = store.createCollection("All")
        val some = store.createCollection("Some")
        val wrongSource = store.createCollection("Wrong source")
        val unrelated = store.saveUrl("https://example.org/other-photos")
        store.attachFiles(unrelated, listOf(first, second))
        store.savePhotosToCollection(unrelated, wrongSource)
        val firstCopy = store.savePartToCollection(source, PostPart.Media(first), all)
        val secondCopy = store.savePartToCollection(source, PostPart.Media(second), all)
        store.savePartToCollection(source, PostPart.Media(first), some)
        store.savePartToCollection(source, PostPart.Media(first), some)
        assertEquals(setOf(all), store.collectionsWithAllPhotos(source))
        val entries = store.entries.value
        assertEquals(listOf(firstCopy, secondCopy), store.savePhotosToCollection(source, all))
        assertSame(entries, store.entries.value)

        store.setDeleted(secondCopy, true)
        assertTrue(store.collectionsWithAllPhotos(source).isEmpty())
        store.hideMedia(source, "second")
        assertEquals(setOf(all, some), store.collectionsWithAllPhotos(source))
        store.restoreHiddenMedia(source)
        store.setDeleted(secondCopy, false)
        assertEquals(setOf(all), store.collectionsWithAllPhotos(source))

        val edited = photo("edited-first", "edited first pixels").put("sourceAttachmentId", "first")
            .put("sourceSha256", first.text("sha256"))
        val temporary = context.cacheDir.resolve("edited-preview").apply { writeText("edited first pixels") }
        store.replaceImage(source, "first", PreparedImage(edited, temporary))
        assertTrue(store.collectionsWithAllPhotos(source).isEmpty())
        val current = store.savePhotosToCollection(source, all)
        assertEquals(secondCopy, current.last())
        assertFalse(firstCopy == current.first())
        assertEquals(setOf(all), store.collectionsWithAllPhotos(source))

        val archive = ByteArrayOutputStream().also(store::exportArchive).toByteArray()
        store.close()
        context.deleteDatabase("recovery-library.db")
        store = LibraryStore(context)
        store.importArchive(archive.inputStream())
        assertEquals(setOf(all), store.collectionsWithAllPhotos(source))
        assertEquals(current, store.savePhotosToCollection(source, all))
    }

    @Test fun membershipOnlyWritesPublishCountsWithoutRebuildingCatalog() {
        val source = store.saveUrl("https://example.org/collection-membership")
        val entries = store.entries.value
        val collection = store.createCollection("Membership")
        assertSame(entries, store.entries.value)

        store.setMembership(collection, source, true)
        assertEquals(setOf(collection), store.collectionsFor(source))
        assertEquals(1, store.collections.value.single().count)
        assertSame(entries, store.entries.value)

        store.setMembership(collection, source, false)
        assertTrue(store.collectionsFor(source).isEmpty())
        assertEquals(0, store.collections.value.single().count)
        assertSame(entries, store.entries.value)
    }

    @Test fun oneMaterialAndItsMediaAreSharedByMultipleCollections() {
        val image = photo("common", "single offline image")
        val first = store.createCollection("Первая")
        val second = store.createCollection("Вторая")
        val id = store.saveSharedContent("Один материал", org.json.JSONArray().put(image), collectionIds = setOf(first, second))
        assertEquals(listOf(id), store.entries.value.map(LibraryEntry::id))
        assertEquals(setOf(first, second), store.collectionsFor(id))
        assertEquals(listOf(image.text("sha256")), store.mediaRoot.listFiles().orEmpty().map { it.name })
        store.setMaterialCollections(id, setOf(second), setOf(first, second))
        assertEquals(emptySet<String>(), store.memberIds(first))
        assertEquals(setOf(id), store.memberIds(second))
        assertTrue(store.localFile(image)!!.isFile)
    }

    @Test fun smartMembershipReactsToTagsAndTrashWithSameCount() {
        val first = store.saveUrl("https://example.org/one")
        val second = store.saveUrl("https://example.org/two")
        store.setMaterialTags(first, listOf("Якорь"))
        val smart = store.createCollection("По метке", rule = CollectionRule(tag = "Якорь"))
        assertEquals(setOf(first), store.memberIds(smart))
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) { store.setMembership(smart, second, true) }
        store.setMaterialTags(first, emptyList())
        store.setMaterialTags(second, listOf("якорь"))
        assertEquals(setOf(second), store.memberIds(smart))
        assertEquals(1, store.collections.value.single().count)
        assertTrue(store.collectionsFor(second).isEmpty())
        store.setDeleted(second, true)
        assertEquals(emptySet<String>(), store.memberIds(smart))
        store.setDeleted(second, false)
        assertEquals(setOf(second), store.memberIds(smart))
    }

    @Test fun versionFiveMigratesExistingCoverAndPersistsHierarchyAndManualOrder() {
        val first = store.createCollection("Альфа")
        val second = store.createCollection("Бета")
        val cover = CollectionCover(CoverPreset.Auto, CoverStyle.Warm)
        store.setCollectionCover(first, cover)
        store.writableDatabase.apply {
            execSQL("ALTER TABLE collections RENAME TO collections_with_settings")
            execSQL("CREATE TABLE collections(id TEXT PRIMARY KEY NOT NULL,name TEXT NOT NULL UNIQUE,cover TEXT NOT NULL DEFAULT '')")
            execSQL("INSERT INTO collections(id,name,cover) SELECT id,name,cover FROM collections_with_settings")
            execSQL("DROP TABLE collections_with_settings")
            version = 5
        }
        store.close()
        store = LibraryStore(context)
        store.refresh()
        assertEquals(cover, store.collections.value.first().cover)
        val child = store.createCollection("Ребёнок", parentId = first)
        val third = store.createCollection("Гамма")
        store.moveCollection(second, -1)
        store.setCollectionPinned(third, true)
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) { store.setCollectionParent(first, child) }
        store.close()
        store = LibraryStore(context)
        store.refresh()
        assertEquals(listOf(third, second, first), store.collections.value.filter { it.settings.parentId == null }.map { it.id })
        assertEquals(first, store.collections.value.single { it.id == child }.settings.parentId)
    }
}
