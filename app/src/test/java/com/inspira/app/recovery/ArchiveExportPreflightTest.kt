package com.inspira.app.recovery

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class ArchiveExportPreflightTest {
    private lateinit var app:Context
    private lateinit var store:LibraryStore
    @Before fun setup(){app=ApplicationProvider.getApplicationContext();app.deleteDatabase("recovery-library.db");app.filesDir.resolve("library-media").deleteRecursively();store=LibraryStore(app)}
    @After fun close(){store.close()}
    private fun attached(name:String="photo.png"):Pair<String,JSONObject>{
        val id=store.saveUrl("https://example.org/export")
        val temp=app.cacheDir.resolve("export-fixture").apply{writeText("immutable export bytes")};val sha=hash(temp)
        temp.copyTo(store.mediaRoot.resolve(sha),overwrite=true)
        val asset=JSONObject().put("id","photo").put("fileName",name).put("sha256",sha).put("mimeType","image/png").put("byteSize",temp.length()).put("role","CONTENT")
        store.attachFiles(id,listOf(asset));return id to asset
    }
    @Test fun unsafeDotFilenameFailsBeforeExistingExportApiWritesAnyBytes(){
        attached(".");val out=ByteArrayOutputStream()
        assertThrows(Exception::class.java){store.exportArchive(out)}
        assertEquals(0,out.size())
    }
    @Test fun preparedSnapshotDoesNotRefreshFlowsAndKeepsMetadataConsistentAcrossEdits(){
        val(id,_)=attached();store.edit(id){it.put("note","snapshot note")};val c=store.createCollection("Snapshot collection",id)
        val before=store.entries.value;val collections=store.collections.value
        val prepared=store.prepareArchiveExport()
        assertSame(before,store.entries.value);assertSame(collections,store.collections.value)
        store.edit(id){it.put("note","later note")};store.setMembership(c,id,false)
        val out=ByteArrayOutputStream();prepared.writeTo(out)
        val manifest=ZipInputStream(out.toByteArray().inputStream()).use{zip->assertEquals("library.json",zip.nextEntry.name);JSONObject(zip.readBytes().toString(Charsets.UTF_8))}
        assertEquals("snapshot note",manifest.getJSONArray("entries").getJSONObject(0).text("note"))
        assertEquals(1,manifest.getJSONArray("recoveryMembers").length())
        assertEquals("later note",store.find(id)!!.note)
    }
    @Test fun missingOrChangedFileNeverOpensDestinationAndDoesNotCreateTemporaryArchive(){
        val(_,asset)=attached();val prepared=store.prepareArchiveExport()
        val file=store.localFile(asset)!!;file.writeText("tampered export bytes")
        var opened=false
        assertThrows(Exception::class.java){prepared.writeTo{opened=true;ByteArrayOutputStream()}}
        assertFalse(opened)
        assertThrows(Exception::class.java){store.prepareArchiveExport()}
        file.delete()
        assertThrows(Exception::class.java){store.prepareArchiveExport()}
    }
    @Test fun validPreparedArchiveRoundTripsDeletedRecordsCollectionsAndMedia(){
        val(id,asset)=attached();val c=store.createCollection("Retained collection",id);store.setDeleted(id,true)
        val out=ByteArrayOutputStream();store.prepareArchiveExport().writeTo{out}
        store.close();app.deleteDatabase("recovery-library.db");store=LibraryStore(app)
        store.importArchive(out.toByteArray().inputStream())
        assertNull(store.find(id));assertEquals(setOf(id),store.memberIds(c))
        assertEquals("immutable export bytes",store.localFile(asset)!!.readText())
    }

    @Test fun archivePreparationAcceptsAProjectLargerThanTheOldLimit() {
        val size = 60L * 1024 * 1024
        for (index in 1..9) {
            val id = store.saveUrl("https://example.org/large-archive-$index")
            val temporary = app.cacheDir.resolve("large-test-attachment")
            java.io.RandomAccessFile(temporary, "rw").use { file ->
                file.setLength(size)
                file.writeInt(index)
            }
            val digest = hash(temporary)
            assertTrue(temporary.renameTo(store.mediaRoot.resolve(digest)))
            store.attachFiles(id, listOf(JSONObject().put("id", "asset-$index").put("fileName", "$index.mp4")
                .put("sha256", digest).put("byteSize", size).put("mimeType", "video/mp4").put("role", "CONTENT")))
        }
        val archive = ByteArrayOutputStream().also(store::exportArchive)
        assertTrue(store.mediaRoot.deleteRecursively())
        val destination = LibraryStore(app, projectId = "5045da3a-3bd3-4ad0-9cb6-dfe75399b6f8")
        destination.use { restored ->
            assertEquals(9, restored.importPortableArchive(archive.toByteArray().inputStream()).visibleImported)
            assertEquals(9, restored.entries.value.size)
            assertTrue(restored.entries.value.all { restored.localFile(it.attachments.single())?.length() == size })
        }
    }
}
