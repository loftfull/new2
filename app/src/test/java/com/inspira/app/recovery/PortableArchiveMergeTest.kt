package com.inspira.app.recovery

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayOutputStream
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class PortableArchiveMergeTest {
    private lateinit var app:Context
    private val stores=mutableListOf<LibraryStore>()
    @Before fun setup(){app=ApplicationProvider.getApplicationContext()}
    @After fun close(){stores.forEach{it.close()}}
    @Test fun directoriesMustBeEmptyEvenWhenTheManifestIsValid() {
        val out = ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(out).use { zip ->
            zip.putNextEntry(java.util.zip.ZipEntry("library-media/"))
            zip.write(42)
            zip.closeEntry()
            zip.putNextEntry(java.util.zip.ZipEntry("library.json"))
            zip.write("""{"format":"inspira-library","schemaVersion":6,"entries":[]}""".toByteArray())
        }
        val target = project()
        assertThrows(IllegalArgumentException::class.java) { target.importPortableArchive(out.toByteArray().inputStream()) }
    }

    private fun project()=LibraryStore(app,projectId=UUID.randomUUID().toString()).also(stores::add)
    private fun photo(store:LibraryStore,id:String,contents:String="same immutable portable media"):JSONObject{
        val file=app.cacheDir.resolve("portable-$id").apply{writeText(contents)};val sha=hash(file);file.copyTo(store.mediaRoot.resolve(sha),overwrite=true)
        return JSONObject().put("id",id).put("fileName","$id.png").put("mimeType","image/png").put("displayName","photo.png").put("role","CONTENT").put("sha256",sha).put("byteSize",file.length())
    }
    private fun archive(store:LibraryStore)=ByteArrayOutputStream().also(store::exportArchive).toByteArray()

    @Test fun starterCollectionsAreSeededOncePerProfileAndKeepExistingNames() {
        val source = project()
        val existing = source.createCollection("ЮМОР")
        source.ensureStarterCollections()
        assertEquals(4, source.collections.value.size)
        assertEquals(existing, source.collections.value.single { it.name.equals("Юмор", true) }.id)
        assertTrue(source.collections.value.all { it.count == 0 })
        source.ensureStarterCollections()
        val restored = project()
        restored.importPortableArchive(archive(source).inputStream())
        restored.ensureStarterCollections()
        assertEquals(source.collections.value.map { it.id }.toSet(), restored.collections.value.map { it.id }.toSet())
        val independent = project()
        independent.ensureStarterCollections()
        assertEquals(starterCollections.map { it.name }, independent.collections.value.map { it.name })
        assertTrue(source.collections.value.none { row -> independent.collections.value.any { it.id == row.id } })
        val blank = project()
        blank.importPortableArchive(archive(project()).inputStream())
        blank.ensureStarterCollections()
        assertTrue(blank.collections.value.isEmpty())
    }

    @Test fun materialOrderRetainsTrashPositionAndRemapsArchiveAliases() {
        val source = project()
        val collection = source.createCollection("Ручная подборка")
        val ids = (1..3).map { number ->
            source.saveUrl("https://example.org/ordered/$number").also { id ->
                source.edit(id) { it.put("savedAt", number) }
                source.setMembership(collection, id, true)
            }
        }
        fun order() = source.collections.value.single().settings.materialOrder
        source.moveCollectionMaterial(collection, ids[0], -1)
        source.moveCollectionMaterial(collection, ids[0], -1)
        assertEquals(listOf(ids[0], ids[2], ids[1]), order())
        source.setDeleted(ids[0], true)
        source.moveCollectionMaterial(collection, ids[1], -1)
        source.setDeleted(ids[0], false)
        assertEquals(ids, order())
        val target = project()
        val alias = target.saveUrl("https://example.org/ordered/2")
        target.edit(alias) { it.put("savedAt", 2) }
        target.importPortableArchive(archive(source).inputStream())
        assertEquals(listOf(ids[0], alias, ids[2]), target.collections.value.single().settings.materialOrder)
        target.removeCollectionMembers(collection, setOf(alias))
        assertEquals(listOf(ids[0], ids[2]), target.collections.value.single().settings.materialOrder)
        assertNotNull(target.find(alias))
    }
    @Test fun conflictingPrivateNotesAbortWholeMergeAndCanBeRetainedInSeparateProject(){
        val source=project();val id=source.saveUrl("https://example.org/portable-note");source.edit(id){it.put("note","Archive private note")};val extra=source.saveUrl("https://example.org/unrelated-new")
        val bytes=archive(source);val target=project();val local=target.saveUrl("https://example.org/portable-note");target.edit(local){it.put("note","Local private note")};val before=target.find(local)!!.json.toString()
        val failure=assertThrows(ArchiveMergeConflictException::class.java){target.importPortableArchive(bytes.inputStream())}
        assertTrue(failure.report.conflicts.any{it.kind=="material"&&it.fields.contains("note")});assertEquals(before,target.find(local)!!.json.toString());assertEquals(1,target.entries.value.size);assertNull(target.find(extra))
        val separate=project();val result=separate.importPortableArchive(bytes.inputStream());assertEquals(2,result.visibleImported);assertEquals("Archive private note",separate.find(id)!!.note);assertEquals("Local private note",target.find(local)!!.note)
    }
    @Test fun sameBytesAndMetadataWithDifferentLocalIdsAreExactDuplicateNotConflict(){
        val source=project();val old=source.saveUrl("https://example.org/portable-equal");source.attachFiles(old,listOf(photo(source,"archive-asset")));val bytes=archive(source)
        val target=project();val local=target.saveUrl("https://example.org/portable-equal?utm_source=other-phone");target.attachFiles(local,listOf(photo(target,"local-asset")));val before=target.find(local)!!.json.toString()
        val report=target.importPortableArchive(bytes.inputStream());assertEquals(0,report.imported);assertEquals(1,report.skipped);assertTrue(report.conflicts.isEmpty());assertEquals(before,target.find(local)!!.json.toString());assertEquals(1,target.entries.value.size)
    }
    @Test fun localTombstoneCannotBeSilentlyReactivatedOrChangedByPortableMerge(){
        val source=project();source.saveUrl("https://example.org/portable-deleted");val bytes=archive(source)
        val target=project();val local=target.saveUrl("https://example.org/portable-deleted");target.setDeleted(local,true)
        val before=target.readableDatabase.rawQuery("SELECT payload,deleted FROM materials WHERE id=?",arrayOf(local)).use{it.moveToFirst();it.getString(0) to it.getLong(1)}
        val failure=assertThrows(ArchiveMergeConflictException::class.java){target.importPortableArchive(bytes.inputStream())};assertTrue(failure.report.conflicts.any{it.fields.contains("deleted")});assertNull(target.find(local))
        val after=target.readableDatabase.rawQuery("SELECT payload,deleted FROM materials WHERE id=?",arrayOf(local)).use{it.moveToFirst();it.getString(0) to it.getLong(1)};assertEquals(before,after)
    }
    @Test fun historiesMergeWithoutSecretsOrReplacingMaterialAndRemainIdempotent(){
        val source=project();val id=source.saveUrl("https://example.org/portable-history");val event=DownloadEvent(UUID.randomUUID().toString(),1000,1,DownloadOutcome.Ready,DownloadContents(0,0,0,true))
        source.edit(id){it.put("recoveryDownloadHistory",JSONArray().put(event.json().put("apiKey","DO_NOT_EXPORT_SECRET").put("rawResponse","private provider response")))}
        app.getSharedPreferences("private-provider-settings",Context.MODE_PRIVATE).edit().putString("apiKey","PREFS_SECRET_NOT_PORTABLE").commit()
        val bytes=archive(source);java.util.zip.ZipInputStream(bytes.inputStream()).use{zip->zip.nextEntry;val manifest=zip.readBytes().toString(Charsets.UTF_8);assertFalse(manifest.contains("DO_NOT_EXPORT_SECRET"));assertFalse(manifest.contains("PREFS_SECRET_NOT_PORTABLE"));assertFalse(manifest.contains("private provider response"))}
        val target=project();val local=target.saveUrl("https://example.org/portable-history");val localEvent=event.copy(id=UUID.randomUUID().toString(),at=2000);target.edit(local){it.put("recoveryDownloadHistory",JSONArray().put(localEvent.json()))}
        val report=target.importPortableArchive(bytes.inputStream());assertEquals(1,report.historiesMerged);assertEquals(2,target.find(local)!!.json.getJSONArray("recoveryDownloadHistory").length());assertEquals(0,target.importPortableArchive(bytes.inputStream()).historiesMerged)
    }
    @Test fun conflictingCollectionSettingsAreReportedBeforeAnyMaterialIsInserted(){
        val source=project();source.createCollection("Shared collection");val fresh=source.saveUrl("https://example.org/not-partially-installed");val bytes=archive(source)
        val target=project();val collection=target.createCollection("Shared collection");target.setCollectionPinned(collection,true);val before=target.collections.value
        val failure=assertThrows(ArchiveMergeConflictException::class.java){target.importPortableArchive(bytes.inputStream())};assertTrue(failure.report.conflicts.any{it.kind=="collection"});assertEquals(before,target.collections.value);assertNull(target.find(fresh))
    }
    @Test fun verifiedPortableStubEnrichmentIsReportedWithoutReplacingMatchingPrivateNote(){
        val source=project();val id=source.saveUrl("https://example.org/portable-stub");source.attachFiles(id,listOf(photo(source,"stub-source")));source.edit(id){it.put("note","Same private note")};val bytes=archive(source)
        val target=project();val local=target.saveUrl("https://example.org/portable-stub");target.edit(local){it.put("note","Same private note")}
        val report=target.importPortableArchive(bytes.inputStream())
        assertEquals(1,report.enriched);assertEquals(0,report.imported);assertEquals(0,report.skipped);assertEquals("Same private note",target.find(local)!!.note);assertEquals(1,target.find(local)!!.attachments.size)
        assertNotNull(target.localFile(target.find(local)!!.attachments.single()))
    }

    @Test fun duplicateShaAssetIdsNeverCollapseDifferentOcrEditsDuringComparison(){
        val source=project();val id=source.saveUrl("https://example.org/portable-ambiguous-scan");val first=photo(source,"archive-first");val second=JSONObject(first.toString()).put("id","archive-second")
        source.edit(id){it.put("attachments",JSONArray(listOf(first,second))).put("recoveryMediaOcr",JSONObject().put("archive-first",JSONObject().put("sha256",first.text("sha256")).put("text","archive first scan")).put("archive-second",JSONObject().put("sha256",first.text("sha256")).put("text","same second scan")))}
        val bytes=archive(source);val target=project();val local=target.saveUrl("https://example.org/portable-ambiguous-scan");val one=photo(target,"local-first");val two=JSONObject(one.toString()).put("id","local-second")
        target.edit(local){it.put("attachments",JSONArray(listOf(one,two))).put("recoveryMediaOcr",JSONObject().put("local-first",JSONObject().put("sha256",one.text("sha256")).put("text","local first scan")).put("local-second",JSONObject().put("sha256",one.text("sha256")).put("text","same second scan")))}
        val before=target.find(local)!!.json.toString()
        assertThrows(ArchiveMergeConflictException::class.java){target.importPortableArchive(bytes.inputStream())}
        assertEquals(before,target.find(local)!!.json.toString())
    }

    @Test fun unrelatedReusedIdOffersTypedConflictWithoutChangingCurrentProject(){
        val source=project();val id=source.saveUrl("https://example.org/portable-reused-id");val bytes=archive(source)
        val target=project();val record=JSONObject().put("id",id).put("sourceUrl","https://example.org/unrelated-current").put("originalText","Unrelated original").put("title","Current").put("note","Private").put("savedAt",1).put("attachments",JSONArray()).put("state","READY")
        target.upsert(LibraryEntry(record));val before=target.find(id)!!.json.toString()
        val failure=assertThrows(ArchiveMergeConflictException::class.java){target.importPortableArchive(bytes.inputStream())}
        assertTrue(failure.report.conflicts.any{it.fields.contains("id")&&it.fields.contains("sourceUrl")});assertEquals(before,target.find(id)!!.json.toString())
    }

    @Test fun explicitReaderDeletionAndRawOfflineArticleEnrichAnEmptyStubTogether(){
        val source=project();val id=source.saveUrl("https://example.org/portable-reader-deletion")
        source.edit(id){it.put("webPublication",JSONObject().put("readableText","rawarchivedreaderneedle").put("description","rawarchivedreaderneedle")).put("state","READY")}
        source.setReaderBody(id,"");val bytes=archive(source)
        val target=project();val local=target.saveUrl("https://example.org/portable-reader-deletion")
        val report=target.importPortableArchive(bytes.inputStream())
        assertEquals(1,report.enriched);assertTrue(target.find(local)!!.hasReaderBodyOverride);assertEquals("",target.find(local)!!.readerBody)
        assertEquals("rawarchivedreaderneedle",target.find(local)!!.web!!.text("readableText"));assertTrue(target.search("rawarchivedreaderneedle").isEmpty())
        target.setReaderBody(local,null);assertEquals("rawarchivedreaderneedle",target.find(local)!!.readerBody)
    }

    @Test fun divergentLegacyAliasesAndTombstoneAliasesCannotLoseDataInAnEmptyProject(){
        val source=project();val id=source.saveUrl("https://example.org/portable-legacy-alias");source.edit(id){it.put("note","first private version")};val bytes=archive(source)
        for(deletedAlias in listOf(false,true)){
            val manifest=java.util.zip.ZipInputStream(bytes.inputStream()).use{z->z.nextEntry;JSONObject(z.readBytes().toString(Charsets.UTF_8))}
            val alias=JSONObject(manifest.getJSONArray("entries").getJSONObject(0).toString()).put("id",UUID.randomUUID().toString())
            if(deletedAlias)manifest.put("recoveryDeletedEntries",JSONArray().put(JSONObject().put("payload",alias).put("deletedAt",2000)))
            else manifest.getJSONArray("entries").put(alias.put("note","second private version"))
            val legacy=ByteArrayOutputStream().also{out->java.util.zip.ZipOutputStream(out).use{z->z.putNextEntry(java.util.zip.ZipEntry("library.json"));z.write(manifest.toString().toByteArray(Charsets.UTF_8));z.closeEntry()}}.toByteArray()
            val target=project();val failure=assertThrows(ArchiveMergeConflictException::class.java){target.importPortableArchive(legacy.inputStream())}
            assertTrue(failure.report.conflicts.any{it.kind=="archive"});assertTrue(failure.message!!.contains("конфликтующих версий"));assertTrue(target.entries.value.isEmpty())
        }
    }

    @Test fun modernInstagramArchiveReusesLegacyLocalPostAndPreservesItsTombstone() {
        val source = project()
        val archivedId = source.saveUrl("https://www.instagram.com/reel/LegacyArchivePost/")
        val bytes = archive(source)
        val target = project()
        val localId = target.saveUrl("https://www.instagram.com/reel/LegacyArchivePost/")
        // A previous database stored the author-prefixed route in its URL index.
        target.writableDatabase.execSQL("UPDATE materials SET url=? WHERE id=?",
            arrayOf("https://www.instagram.com/author/reel/LegacyArchivePost", localId))

        val duplicate = target.importPortableArchive(bytes.inputStream())
        assertEquals(1, duplicate.skipped)
        assertEquals(0, duplicate.imported)
        assertEquals(listOf(localId), target.entries.value.map { it.id })
        assertNull(target.find(archivedId))

        target.setDeleted(localId, true)
        val conflict = assertThrows(ArchiveMergeConflictException::class.java) {
            target.importPortableArchive(bytes.inputStream())
        }
        assertTrue(conflict.report.conflicts.any { it.localId == localId && "deleted" in it.fields })
        assertTrue(target.entries.value.isEmpty())
        assertNull(target.find(archivedId))
    }

    @Test fun instagramArchivePrefersActiveRouteAliasOverExactTombstone() {
        val source = project()
        val target = project()
        val post = "https://www.instagram.com/p/ArchiveRouteAlias/"
        val reel = "https://www.instagram.com/reel/ArchiveRouteAlias/"
        fun record(url: String) = LibraryEntry(JSONObject().put("id", UUID.randomUUID().toString())
            .put("sourceUrl", url).put("originalText", url).put("title", "Данные Instagram")
            .put("state", "READY").put("attachments", JSONArray()))
        val archiveEntry = record(post)
        val tombstone = record(post)
        val active = record(reel)
        source.upsert(archiveEntry)
        target.upsert(tombstone)
        target.setDeleted(tombstone.id, true)
        target.upsert(active)

        val report = target.importPortableArchive(archive(source).inputStream())

        assertEquals(1, report.skipped)
        assertEquals(listOf(active.id), target.entries.value.map { it.id })
        assertNull(target.find(tombstone.id))
        assertNull(target.find(archiveEntry.id))
    }

    @Test fun differingInstagramRoutesInOneArchiveAreReportedBeforeInsertingAnything() {
        val source = project()
        val target = project()
        for ((route, note) in listOf("p" to "Первая версия", "reel" to "Вторая версия")) {
            val url = "https://www.instagram.com/$route/ArchiveDifferentNotes/"
            source.upsert(LibraryEntry(JSONObject().put("id", UUID.randomUUID().toString())
                .put("sourceUrl", url).put("originalText", url).put("title", "Один материал")
                .put("note", note).put("state", "READY").put("attachments", JSONArray())))
        }

        val error = assertThrows(ArchiveMergeConflictException::class.java) {
            target.importPortableArchive(archive(source).inputStream())
        }

        assertTrue(error.report.conflicts.any { it.kind == "archive" && it.fields == listOf("note") })
        assertTrue(target.entries.value.isEmpty())
    }

    @Test fun corruptExistingBlobAbortsBeforePublishingAnyNewFile() {
        val source = project()
        val id = source.saveUrl("https://example.org/portable-corrupt-destination")
        val first = photo(source, "new-file", "verified first archive media")
        val second = photo(source, "existing-file", "verified second archive media")
        source.attachFiles(id, listOf(first, second))
        val bytes = archive(source)
        val target = project()
        val newFile = target.mediaRoot.resolve(first.text("sha256"))
        val corruptFile = target.mediaRoot.resolve(second.text("sha256"))
        assertTrue(newFile.delete())
        corruptFile.writeText("pre-existing damaged media")

        assertThrows(IllegalArgumentException::class.java) { target.importPortableArchive(bytes.inputStream()) }

        assertFalse(newFile.exists())
        assertEquals("pre-existing damaged media", corruptFile.readText())
        assertNull(target.find(id))
        assertTrue(target.entries.value.isEmpty())
    }

    @Test fun exportedLongUnicodeAttachmentNamesRestoreWithoutBecomingDiskPaths() {
        val source = project()
        val id = source.saveUrl("https://example.org/portable-long-attachment-name")
        val name = "ч".repeat(150) + ".png"
        val asset = photo(source, "long-name").put("fileName", name).put("displayName", name)
        source.attachFiles(id, listOf(asset))

        val target = project()
        val report = target.importPortableArchive(archive(source).inputStream())

        assertEquals(1, report.visibleImported)
        val restored = target.find(id)!!.attachments.single()
        assertEquals(name, restored.text("fileName"))
        assertEquals(asset.text("sha256"), hash(checkNotNull(target.localFile(restored))))
    }

}
