package com.inspira.app.recovery

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayOutputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class ArchiveOriginRemapTest {
    private lateinit var context:Context
    private lateinit var store:LibraryStore
    @Before fun setup(){context=ApplicationProvider.getApplicationContext();context.deleteDatabase("recovery-library.db");store=LibraryStore(context)}
    @After fun close(){store.close()}
    private fun photo(id:String):JSONObject {
        val file=context.cacheDir.resolve("origin-photo-$id").apply{writeText("same immutable photo")};val sha=hash(file)
        file.copyTo(store.mediaRoot.resolve(sha),overwrite=true)
        return JSONObject().put("id",id).put("sha256",sha).put("mimeType","image/png").put("fileName","$id.png").put("role","CONTENT").put("byteSize",file.length())
    }
    private data class Bundle(val bytes:ByteArray,val source:String,val photo:String,val scan:String,val asset:JSONObject)
    private fun bundle():Bundle {
        val source=store.saveUrl("https://example.org/remapped-source?utm_source=archive")
        val asset=photo("archive-photo");store.attachFiles(source,listOf(asset))
        val collection=store.createCollection("Project")
        val photo=store.savePartToCollection(source,PostPart.Media(asset),collection)
        val scan=store.savePartToCollection(source,PostPart.Text("user edited OCR needle",asset),collection)
        store.edit(source){it.put("savedAt",1)} // Force fragments before their parent in archive order.
        val bytes=ByteArrayOutputStream().also(store::exportArchive).toByteArray()
        store.close();context.deleteDatabase("recovery-library.db");store=LibraryStore(context)
        return Bundle(bytes,source,photo,scan,asset)
    }
    private fun changeManifest(bytes:ByteArray, change:(JSONObject)->Unit):ByteArray {
        val entries=linkedMapOf<String,ByteArray>()
        java.util.zip.ZipInputStream(bytes.inputStream()).use { zip->while(true){val e=zip.nextEntry?:break;entries[e.name]=zip.readBytes()} }
        val root=JSONObject(entries.getValue("library.json").toString(Charsets.UTF_8));change(root);entries["library.json"]=root.toString().toByteArray(Charsets.UTF_8)
        return ByteArrayOutputStream().also { out->java.util.zip.ZipOutputStream(out).use { zip->entries.forEach { (name,body)->zip.putNextEntry(java.util.zip.ZipEntry(name));zip.write(body);zip.closeEntry() } } }.toByteArray()
    }
    @Test fun duplicateCanonicalParentRemapsNewPhotoAndOcrOriginsAndProjectionButKeepsLocalNotesAndCover(){
        val archive=bundle();val local=store.saveUrl("https://example.org/remapped-source?utm_source=local")
        val localAsset=photo("local-photo");store.attachFiles(local,listOf(localAsset));store.edit(local){it.put("note","Retain local private note")}
        val collection=store.createCollection("Project")
        val coverFile=context.cacheDir.resolve("local-cover").apply{writeText("local cover pixels")}
        store.setCollectionCover(collection,CollectionCover(CoverPreset.Auto,CoverStyle.Warm),coverFile)
        val before=store.find(local)!!.json.toString();val cover=store.collections.value.single().cover
        assertEquals(2,store.importArchive(archive.bytes.inputStream()))
        assertEquals(before,store.find(local)!!.json.toString());assertEquals(cover,store.collections.value.single().cover)
        for(id in listOf(archive.photo,archive.scan)){
            val entry=store.find(id)!!;val origin=entry.json.getJSONObject("recoveryPartOrigin")
            assertEquals(local,origin.text("materialId"));assertEquals("local-photo",origin.text("attachmentId"));assertEquals(localAsset.text("sha256"),origin.text("sha256"))
            assertEquals(archive.source,entry.json.getJSONObject("recoveryPartOriginSnapshot").text("materialId"))
            assertEquals("archive-photo",entry.json.getJSONObject("recoveryPartOriginSnapshot").text("attachmentId"))
        }
        assertEquals("user edited OCR needle",store.find(archive.scan)!!.readerBody)
        assertEquals(setOf(collection),store.collectionsWithAllPhotos(local))
        val count=store.entries.value.size
        assertEquals(listOf(archive.photo),store.savePhotosToCollection(local,collection));assertEquals(count,store.entries.value.size)
        assertEquals(0,store.importArchive(archive.bytes.inputStream()));assertEquals(before,store.find(local)!!.json.toString())
    }
    @Test fun ambiguousHashKeepsHistoricalOriginAndCannotClaimLocalPhotoMembership(){
        val archive=bundle();val local=store.saveUrl("https://example.org/remapped-source")
        val first=photo("first-local");val second=JSONObject(first.toString()).put("id","second-local")
        store.edit(local){it.put("attachments",JSONArray(listOf(first,second)))}
        store.importArchive(archive.bytes.inputStream())
        val origin=store.find(archive.photo)!!.json.getJSONObject("recoveryPartOrigin")
        assertEquals(archive.source,origin.text("materialId"));assertEquals("archive-photo",origin.text("attachmentId"))
        assertTrue(store.collectionsWithAllPhotos(local).isEmpty())
    }
    @Test fun existingEditedFragmentsAndDeletedCanonicalParentAreNeverRewritten(){
        val archive=bundle();val local=store.saveUrl("https://example.org/remapped-source")
        val localAsset=photo("local-photo");store.attachFiles(local,listOf(localAsset))
        val existing=JSONObject().put("id",archive.photo).put("title","Private fragment").put("note","Keep this edit").put("recoveryPartKind","Фото").put("savedAt",1).put("attachments",JSONArray().put(JSONObject(localAsset.toString())))
            .put("recoveryPartOrigin",JSONObject().put("materialId",local).put("attachmentId","local-photo").put("sha256",localAsset.text("sha256")))
        store.upsert(LibraryEntry(existing));store.setDeleted(local,true)
        val before=store.find(archive.photo)!!.json.toString()
        store.importArchive(archive.bytes.inputStream())
        assertNull(store.find(local));assertEquals(before,store.find(archive.photo)!!.json.toString())
        assertEquals(local,store.find(archive.scan)!!.json.getJSONObject("recoveryPartOrigin").text("materialId"))
    }
    @Test fun trueLinkStubReceivesVerifiedOfflineArchiveContentWithoutReplacingManualFields(){
        val archive=bundle();val local=store.saveUrl("https://example.org/remapped-source?utm_source=local")
        store.edit(local){it.put("note","Private note").put("title","My title").put("topic","My topic").put("tags",JSONArray(listOf("manual"))).put("favorite",true).put("localFutureField","keep")}
        val before=store.find(local)!!
        store.importArchive(archive.bytes.inputStream())
        val restored=store.find(local)!!
        for (key in listOf("id", "sourceUrl", "title", "note", "topic", "tags", "favorite", "savedAt", "localFutureField")) {
            assertEquals(key, before.json.opt(key)?.toString(), restored.json.opt(key)?.toString())
        }
        assertEquals(archive.asset.text("sha256"),restored.content.single().text("sha256"))
        assertNotNull(store.localFile(restored.content.single()))
        assertEquals(local,store.find(archive.photo)!!.json.getJSONObject("recoveryPartOrigin").text("materialId"))
        val snapshot=restored.json.toString();assertEquals(0,store.importArchive(archive.bytes.inputStream()));assertEquals(snapshot,store.find(local)!!.json.toString())
    }

    @Test fun deletedArchivedAliasDoesNotFillActiveLocalStub(){
        val archive=bundle()
        val deleted=changeManifest(archive.bytes){root->val rows=root.getJSONArray("entries").objects();val parent=rows.single {it.text("id")==archive.source};root.put("entries",JSONArray(rows.filter {it.text("id")!=archive.source}));root.put("recoveryDeletedEntries",JSONArray().put(JSONObject().put("payload",parent).put("deletedAt",1000)))}
        val local=store.saveUrl("https://example.org/remapped-source");store.edit(local){it.put("note","Keep my active stub")};val before=store.find(local)!!.json.toString()
        store.importArchive(deleted.inputStream())
        assertEquals(before,store.find(local)!!.json.toString());assertTrue(store.find(local)!!.attachments.isEmpty())
    }

    @Test fun localOriginalMatchingTheTitleIsPreserved() {
        val archive = bundle()
        val local = store.saveUrl("https://example.org/remapped-source")
        val original = "Local text stored as the title and body"
        store.edit(local) { it.put("title", original).put("originalText", original) }
        val before = store.find(local)!!.json.toString()

        store.importArchive(archive.bytes.inputStream())

        assertEquals(before, store.find(local)!!.json.toString())
        assertEquals(archive.source, store.find(archive.photo)!!.json.getJSONObject("recoveryPartOrigin").text("materialId"))
    }

    @Test fun canonicalGroupUsesFreshAliasInsteadOfUnrelatedCollidingId(){
        val archive=bundle();val alias="available-archive-alias"
        val changed=changeManifest(archive.bytes){root->val parent=root.getJSONArray("entries").objects().single {it.text("id")==archive.source};root.getJSONArray("entries").put(JSONObject(parent.toString()).put("id",alias).put("attachments",JSONArray()))}
        val unrelated=JSONObject().put("id",archive.source).put("sourceUrl","https://example.org/unrelated-local").put("originalText","https://example.org/unrelated-local").put("note","Unrelated private note").put("title","Unrelated").put("savedAt",1).put("attachments",JSONArray()).put("state","READY")
        store.upsert(LibraryEntry(unrelated));val before=store.find(archive.source)!!.json.toString()
        store.importArchive(changed.inputStream())
        assertEquals(before,store.find(archive.source)!!.json.toString());assertEquals(1,store.find(alias)!!.attachments.size)
        assertEquals(alias,store.find(archive.photo)!!.json.getJSONObject("recoveryPartOrigin").text("materialId"))
        assertTrue(store.collectionsWithAllPhotos(alias).isNotEmpty())
    }
    @Test fun malformedHistoricalUrlRetainsSnapshotInsteadOfAbortingValidArchive(){
        val archive=bundle();val changed=changeManifest(archive.bytes){root->root.getJSONArray("entries").objects().filter {it.has("recoveryPartOrigin")}.forEach {it.getJSONObject("recoveryPartOrigin").put("url","http://[broken historical URL")}}
        val local=store.saveUrl("https://example.org/remapped-source");store.attachFiles(local,listOf(photo("local-photo")))
        store.importArchive(changed.inputStream())
        val origin=store.find(archive.photo)!!.json.getJSONObject("recoveryPartOrigin")
        assertEquals(archive.source,origin.text("materialId"));assertEquals("http://[broken historical URL",origin.text("url"))
    }

}
