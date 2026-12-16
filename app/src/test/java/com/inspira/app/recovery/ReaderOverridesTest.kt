package com.inspira.app.recovery

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class ReaderOverridesTest {
    private lateinit var app: Context
    private lateinit var store: LibraryStore
    @Before fun setup() { app=ApplicationProvider.getApplicationContext();app.deleteDatabase("recovery-library.db");app.filesDir.resolve("library-media").deleteRecursively();store=LibraryStore(app) }
    @After fun close() { store.close() }
    private fun photo(id:String, body:String):JSONObject {
        val tmp=app.cacheDir.resolve("override-$id").apply { writeText(body) };val sha=hash(tmp)
        tmp.copyTo(store.mediaRoot.resolve(sha),overwrite=true)
        return JSONObject().put("id",id).put("sha256",sha).put("mimeType","image/png").put("fileName","$id.png").put("role","CONTENT").put("byteSize",tmp.length())
    }
    @Test fun captionOverrideAndExplicitDeletionSuppressRawFTSAndStructuredTextButRestoreExactOriginal() {
        val id=store.saveUrl("https://example.org/overrides")
        store.edit(id) { it.put("originalText","rawneedle").put("recoveryShareText","rawneedle").put("webPublication",JSONObject().put("readableText","rawneedle").put("description","rawneedle").put("readerBlocks",JSONArray().put(JSONObject().put("kind","PARAGRAPH").put("runs",JSONArray().put(JSONObject().put("text","rawneedle")))))) }
        val raw=store.find(id)!!.json.getJSONObject("webPublication").toString()
        store.setReaderBody(id,"editedneedle")
        assertEquals("editedneedle",store.find(id)!!.readerBody);assertEquals(listOf("editedneedle"),store.find(id)!!.readerBlocks.map { it.readerBlockText() })
        assertTrue(store.search("rawneedle").isEmpty());assertTrue(id in store.search("editedneedle"))
        store.setReaderBody(id,"");assertEquals("",store.find(id)!!.readerBody);assertTrue(store.find(id)!!.readerBlocks.isEmpty());assertTrue(store.search("rawneedle").isEmpty())
        store.setReaderBody(id,null);assertEquals("rawneedle",store.find(id)!!.readerBody);assertTrue(id in store.search("rawneedle"));assertEquals(raw,store.find(id)!!.json.getJSONObject("webPublication").toString())
    }
    @Test fun ordinaryInstagramCaptionOverrideSurvivesArchiveAndReimportWithoutTouchingRawCaption() {
        val id=store.saveUrl("https://www.instagram.com/p/OverrideCaption/")
        store.edit(id){it.put("publication",JSONObject().put("caption","rawcaptionneedle"))}
        store.setReaderBody(id,"editedcaptionneedle")
        val zip=ByteArrayOutputStream().also(store::exportArchive).toByteArray()
        store.close();app.deleteDatabase("recovery-library.db");store=LibraryStore(app);store.importArchive(zip.inputStream())
        assertEquals("editedcaptionneedle",store.find(id)!!.readerBody);assertEquals("rawcaptionneedle",store.find(id)!!.json.getJSONObject("publication").text("caption"));assertTrue(store.search("rawcaptionneedle").isEmpty());assertTrue(id in store.search("editedcaptionneedle"))
    }
    @Test fun replacementRendersStableOriginalIdAndRestoresOriginalBytesAfterArchive() {
        val id=store.saveUrl("https://example.org/photos");val original=photo("original","original pixels");store.attachFiles(id,listOf(original))
        val variant=photo("variant","edited pixels").put("role","EDITED").put("sourceAttachmentId","original").put("sourceSha256",original.text("sha256"))
        val temp=app.cacheDir.resolve("prepared").apply { writeText("edited pixels") }
        store.replaceImage(id,"original",PreparedImage(variant,temp))
        val current=store.find(id)!!.visualAttachments.single { it.text("id")=="original" }
        assertEquals(variant.text("sha256"),current.text("sha256"));assertEquals(original.text("sha256"),store.find(id)!!.attachments.first().text("sha256"));assertEquals("original pixels",store.localFile(original)!!.readText())
        val zip=ByteArrayOutputStream().also(store::exportArchive).toByteArray();store.close();app.deleteDatabase("recovery-library.db");store=LibraryStore(app);store.importArchive(zip.inputStream())
        assertEquals(variant.text("sha256"),store.find(id)!!.content.single().text("sha256"))
        store.restoreImage(id,"variant");assertEquals(original.text("sha256"),store.find(id)!!.content.single().text("sha256"))
    }
    @Test fun allPhotosAreSeparateCollectionOnlyCopiesWithAtomicIdempotentMembership() {
        val id=store.saveUrl("https://example.org/allphotos");val photos=listOf(photo("one","one"),photo("two","two"));store.attachFiles(id,photos)
        val c=store.createCollection("Photos");val before=store.find(id)!!.json.toString()
        val ids=store.savePhotosToCollection(id,c)
        assertEquals(2,ids.size);assertEquals(ids.toSet(),store.memberIds(c));assertTrue(ids.all { store.find(it)!!.collectionOnly });assertEquals(before,store.find(id)!!.json.toString())
        assertEquals(ids,store.savePhotosToCollection(id,c));assertEquals(setOf(c),store.collectionsWithAllPhotos(id));assertEquals(3,store.entries.value.size)
        assertThrows(Exception::class.java){store.savePhotosToCollection(id,"missing")};assertEquals(3,store.entries.value.size)
    }
    @Test fun upgradingPreviousReaderIndexRemovesSupersededRawCaptionWithoutChangingPayload() {
        val id=store.saveUrl("https://example.org/old-reader-index")
        store.edit(id){it.put("originalText","supersededneedle").put("recoveryReadingText","currentneedle")}
        val before=store.find(id)!!.json.toString()
        store.writableDatabase.execSQL("UPDATE material_fts SET body='supersededneedle' WHERE id=?",arrayOf(id))
        store.writableDatabase.version=2
        store.close();store=LibraryStore(app)
        assertTrue(store.search("supersededneedle").isEmpty());assertTrue(id in store.search("currentneedle"));assertEquals(before,store.find(id)!!.json.toString())
    }

    @Test fun failedPhotoBatchRollsBackNewCollectionEntriesAndPublishedState() {
        val id=store.saveUrl("https://example.org/batch-rollback")
        store.attachFiles(id,listOf(photo("first","first image"),photo("second","second image")))
        val entriesBefore=store.entries.value.map { it.json.toString() }
        store.writableDatabase.execSQL("CREATE TRIGGER fail_second_copy BEFORE INSERT ON collection_members WHEN (SELECT COUNT(*) FROM collection_members)>0 BEGIN SELECT RAISE(ABORT,'batch rejected'); END")
        val failure=assertThrows(android.database.SQLException::class.java){store.savePhotosToCollection(id,null,"Failed batch")}
        assertTrue(generateSequence<Throwable>(failure){it.cause}.any { it.message?.contains("batch rejected")==true })
        assertEquals(entriesBefore,store.entries.value.map { it.json.toString() });assertTrue(store.collections.value.isEmpty())
        assertEquals(1,store.readableDatabase.rawQuery("SELECT COUNT(*) FROM materials",null).use { it.moveToFirst();it.getInt(0) })
    }
    @Test fun replacementRejectsChangedSourceBeforeChangingCurrentRender() {
        val id=store.saveUrl("https://example.org/stale-photo");val original=photo("source","untouched pixels");store.attachFiles(id,listOf(original))
        val variant=photo("edited","edited pixels").put("role","EDITED").put("sourceAttachmentId","source").put("sourceSha256",original.text("sha256"))
        val temp=app.cacheDir.resolve("stale-edit").apply { writeText("edited pixels") }
        val before=store.find(id)!!.json.toString()
        store.localFile(original)!!.writeText("tampered pixels")
        assertThrows(IllegalStateException::class.java){store.replaceImage(id,"source",PreparedImage(variant,temp))}
        assertEquals(before,store.find(id)!!.json.toString());assertTrue(temp.isFile)
    }

    @Test fun originalAndReplacementOcrRemainSeparateAndSwitchBackRestoresEditedOriginalScan() {
        val id=store.saveUrl("https://example.org/scan-variants");val original=photo("ocr-source","original scan pixels");store.attachFiles(id,listOf(original))
        store.saveMediaOcr(id,original,"originalscanneedle",editedText="editedoriginalneedle")
        val variant=photo("ocr-edit","edited scan pixels").put("role","EDITED").put("sourceAttachmentId","ocr-source").put("sourceSha256",original.text("sha256"))
        val current=store.replaceImage(id,"ocr-source",PreparedImage(variant,app.cacheDir.resolve("ocr-edit-temp").apply { writeText("edited scan pixels") }))
        assertTrue(store.search("editedoriginalneedle").isEmpty())
        assertThrows(Exception::class.java){store.saveMediaOcr(id,original,"lateoldscan")}
        store.saveMediaOcr(id,current,"newscanneedle")
        store.editMediaOcr(id,current,"editednewneedle")
        assertTrue(id in store.search("editednewneedle"));assertTrue(store.search("editedoriginalneedle").isEmpty())
        store.restoreImage(id,"ocr-source")
        assertTrue(id in store.search("editedoriginalneedle"));assertTrue(store.search("editednewneedle").isEmpty())
        assertEquals("editedoriginalneedle",store.find(id)!!.json.getJSONObject("recoveryMediaOcr").getJSONObject("ocr-source").text("editedText"))
        assertThrows(Exception::class.java){store.editMediaOcr(id,current,"stalereplacement")}
    }

    @Test fun rescanningKeepsTheCorrectedTextActiveAndBothVersionsSurviveZip() {
        val id = store.saveUrl("https://example.org/scan-regions")
        val asset = photo("ocr-source", "same image pixels")
        store.attachFiles(id, listOf(asset))
        assertTrue(store.saveMediaOcr(id, asset, "firstscanword", editedText = "correctedscanword"))
        val before = store.find(id)!!.ocrVersions(asset).single().ocrRevision()
        assertFalse(store.saveMediaOcr(id, asset, "secondscanword", ImageEdit(left = .25f), editedText = "secondscanword"))
        assertFalse(store.saveMediaOcr(id, asset, "secondscanword", ImageEdit(left = .25f)))
        assertEquals(2, store.find(id)!!.ocrVersions(asset).size)
        assertTrue(id in store.search("correctedscanword"))
        assertFalse(id in store.search("secondscanword"))

        val zip = java.io.ByteArrayOutputStream().also(store::exportArchive).toByteArray()
        store.close()
        app.deleteDatabase("recovery-library.db")
        store = LibraryStore(app)
        store.importPortableArchive(zip.inputStream())
        val versions = store.find(id)!!.ocrVersions(asset)
        assertEquals(listOf("firstscanword", "secondscanword"), versions.map { it.text("text") })
        store.activateOcrVersion(id, asset, versions.last().ocrRevision())
        assertTrue(id in store.search("secondscanword"))
        assertThrows(IllegalStateException::class.java) { store.editMediaOcr(id, asset, "obsolete", before) }
        store.activateOcrVersion(id, asset, before)
        assertTrue(id in store.search("correctedscanword"))
    }

    @Test fun repeatedRawScanReusesItsRevisionAndAnOversizedHistoryDoesNotReplaceIt() {
        val id = store.saveUrl("https://example.org/repeated-scan")
        val asset = photo("ocr-source", "same image pixels")
        store.attachFiles(id, listOf(asset))
        store.saveMediaOcr(id, asset, "scanfirst")
        val original = store.find(id)!!.ocrVersions(asset).single().ocrRevision()
        store.saveMediaOcr(id, asset, "scansecond")
        store.saveMediaOcr(id, asset, "scanfirst")
        assertEquals(2, store.find(id)!!.ocrVersions(asset).size)
        assertEquals(original, store.find(id)!!.ocrVersions(asset).first().ocrRevision())
        val raw = "абвгд".repeat(19_999)
        store.saveMediaOcr(id, asset, raw + "1", editedText = raw + "2")
        store.saveMediaOcr(id, asset, raw + "3", editedText = raw + "4")
        val before = store.find(id)!!.ocrVersions(asset).map { it.ocrRevision() }
        assertThrows(IllegalArgumentException::class.java) { store.saveMediaOcr(id, asset, raw + "5", editedText = raw + "6") }
        assertEquals(before, store.find(id)!!.ocrVersions(asset).map { it.ocrRevision() })
    }

    @Test fun renderedReplacementCanBeReeditedAndSavedAsImageOrOcrCollectionPart() {
        val id=store.saveUrl("https://example.org/rendered-parts");val original=photo("source-part","source pixels");store.attachFiles(id,listOf(original))
        val variant=photo("variant-part","variant pixels").put("role","EDITED").put("sourceAttachmentId","source-part").put("sourceSha256",original.text("sha256"))
        val rendered=store.replaceImage(id,"source-part",PreparedImage(variant,app.cacheDir.resolve("part-v1").apply { writeText("variant pixels") }))
        val collection=store.createCollection("Current render")
        val plainId=store.savePartToCollection(id,PostPart.Media(rendered),collection)
        assertEquals(1,store.find(plainId)!!.visualAttachments.size)
        assertEquals("variant-part",store.find(plainId)!!.json.getJSONObject("recoveryPartOrigin").text("attachmentId"))
        val prepared=photo("second-variant","second variant pixels").put("role","EDITED").put("sourceAttachmentId","source-part").put("sourceSha256",rendered.text("sha256"))
        val imageId=store.savePartToCollection(id,PostPart.Media(prepared,PreparedImage(prepared,app.cacheDir.resolve("part-v2").apply { writeText("second variant pixels") })),collection)
        assertEquals(1,store.find(imageId)!!.visualAttachments.size)
        assertEquals("variant-part",store.find(imageId)!!.json.getJSONObject("recoveryPartOrigin").text("attachmentId"))
        val textId=store.savePartToCollection(id,PostPart.Text("user edited scan",rendered),collection)
        assertEquals("variant-part",store.find(textId)!!.json.getJSONObject("recoveryPartOrigin").text("attachmentId"))
        assertEquals("user edited scan",store.find(textId)!!.readerBody)
    }

    @Test fun photoHistorySwitchesBranchesAndRestoresPerVersionOcrAfterArchive() {
        val id = store.saveUrl("https://example.org/photo-versions")
        val original = photo("root", "original pixels")
        val unrelated = photo("unrelated", "another slide")
        store.attachFiles(id, listOf(original, unrelated))
        store.saveMediaOcr(id, original, "text from original")
        fun version(name: String, parent: JSONObject): PreparedImage {
            val bytes = "$name pixels"
            val asset = photo(name, bytes).put("role", "EDITED").put("sourceAttachmentId", parent.text("id"))
                .put("sourceSha256", parent.text("sha256"))
            return PreparedImage(asset, app.cacheDir.resolve("$name-temp").apply { writeText(bytes) })
        }
        val first = version("first", original)
        val rendered = store.replaceImage(id, "root", first)
        val next = version("next", rendered)
        assertEquals(rendered.text("sha256"), materialPhotoSource(store.find(id), next.asset)?.text("sha256"))
        store.saveMediaOcr(id, rendered, "text from first edit", editedText = "corrected first edition")
        store.replaceImage(id, "root", next)
        val side = version("side", original)
        store.addDerivedMedia(id, side.asset, side.file)
        val otherSlide = version("other-slide", unrelated)
        store.addDerivedMedia(id, otherSlide.asset, otherSlide.file)
        val history = photoVersions(store.find(id)!!, "root")!!
        assertEquals(listOf("root", "side", "next", "first"), history.versions.map { it.text("id") })
        assertEquals("next", history.activeId)
        assertThrows(IllegalStateException::class.java) { store.activatePhotoVersion(id, "root", "other-slide") }
        store.activatePhotoVersion(id, "root", "side")
        assertEquals(side.asset.text("sha256"), store.find(id)!!.content.first().text("sha256"))
        val zip = ByteArrayOutputStream().also(store::exportArchive).toByteArray()
        store.close()
        app.deleteDatabase("recovery-library.db")
        store = LibraryStore(app)
        store.importArchive(zip.inputStream())
        assertEquals("side", photoVersions(store.find(id)!!, "root")!!.activeId)
        store.activatePhotoVersion(id, "root", "first")
        assertTrue(id in store.search("corrected first edition"))
        store.activatePhotoVersion(id, "root", "root")
        assertTrue(id in store.search("text from original"))
        assertTrue(id !in store.search("corrected first edition"))
        assertEquals("original pixels", store.localFile(original)!!.readText())
    }

    @Test fun damagedHistoryFileCannotBecomeActive() {
        val id = store.saveUrl("https://example.org/damaged-history")
        val original = photo("root", "original")
        val variant = photo("bad", "bad version").put("role", "EDITED").put("sourceAttachmentId", "root")
            .put("sourceSha256", original.text("sha256"))
        store.attachFiles(id, listOf(original, variant))
        store.localFile(variant)!!.writeText("damaged")
        assertThrows(IllegalStateException::class.java) { store.activatePhotoVersion(id, "root", "bad") }
        assertEquals("root", photoVersions(store.find(id)!!, "root")!!.activeId)
    }

    @Test fun malformedReplacementMapFallsBackToRawOriginalWithoutForeignOrCyclicLineage() {
        val id=store.saveUrl("https://example.org/malformed-map");val original=photo("map-source","source image");val foreign=photo("foreign-edit","foreign image").put("role","EDITED").put("sourceAttachmentId","missing").put("sourceSha256",original.text("sha256"))
        store.attachFiles(id,listOf(original,foreign))
        store.edit(id){it.put("recoveryImageReplacements",JSONObject().put("map-source","foreign-edit"))}
        assertEquals(original.text("sha256"),store.find(id)!!.renderAttachment(original).text("sha256"))
        store.edit(id){record->record.getJSONArray("attachments").objects().first {it.text("id")=="foreign-edit"}.put("sourceAttachmentId","foreign-edit").put("sourceSha256",foreign.text("sha256"))}
        assertEquals(original.text("sha256"),store.find(id)!!.renderAttachment(original).text("sha256"))
    }
    @Test fun replacingHigherQualityInstagramReimportKeepsBothOriginalFilesAndEditedBody() {
        val id=store.saveUrl("https://www.instagram.com/p/QualityReplacement/")
        val low=photo("low-quality","low source pixels");val high=photo("high-quality","high source pixels")
        store.attachFiles(id,listOf(low));store.setReaderBody(id,"personalcaptionneedle")
        store.edit(id){mergePublication(it,JSONObject().put("instagramKind","CAROUSEL").put("instagramOriginalIds",JSONArray(listOf("low-quality"))),JSONArray())}
        store.edit(id){mergePublication(it,JSONObject().put("instagramKind","CAROUSEL").put("instagramOriginalIds",JSONArray(listOf("high-quality"))).put("description","new server caption"),JSONArray(listOf(high)))}
        val edited=photo("quality-edit","edited high pixels").put("role","EDITED").put("sourceAttachmentId","high-quality").put("sourceSha256",high.text("sha256"))
        store.replaceImage(id,"high-quality",PreparedImage(edited,app.cacheDir.resolve("high-edit").apply {writeText("edited high pixels")}))
        assertEquals(edited.text("sha256"),store.find(id)!!.renderAttachment(high).text("sha256"))
        assertEquals("low source pixels",store.localFile(low)!!.readText());assertEquals("high source pixels",store.localFile(high)!!.readText())
        assertEquals("personalcaptionneedle",store.find(id)!!.readerBody);assertTrue(store.search("new server caption").isEmpty())
        assertEquals(listOf("high-quality"),store.find(id)!!.collectionPhotos.map {it.text("id")})
        val collection=store.createCollection("HQ selected")
        val copies=store.savePhotosToCollection(id,collection)
        assertEquals(1,copies.size);assertEquals(edited.text("sha256"),store.find(copies.single())!!.content.single().text("sha256"))
    }

}
