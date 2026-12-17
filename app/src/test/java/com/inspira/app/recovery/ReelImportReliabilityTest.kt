package com.inspira.app.recovery

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class ReelImportReliabilityTest {
    private lateinit var store: LibraryStore
    private lateinit var context: Context
    @Before fun setup() { context=ApplicationProvider.getApplicationContext(); context.deleteDatabase("recovery-library.db"); store=LibraryStore(context) }
    @After fun cleanup() { store.close(); context.deleteDatabase("recovery-library.db") }
    private fun storedVideo(bytes:ByteArray=byteArrayOf(1,2,3), origin:String="https://video.cdninstagram.com/clip.mp4"):JSONObject {
        val temp=File.createTempFile("reel-test",".mp4",store.mediaRoot).apply{writeBytes(bytes)}
        val sha=hash(temp);temp.renameTo(store.mediaRoot.resolve(sha))
        return JSONObject().put("id","clip").put("sha256",sha).put("fileName","$sha.mp4").put("byteSize",bytes.size)
            .put("mimeType","video/mp4").put("role","CONTENT").put("originUrl",origin)
    }
    @Test fun staleReadyAndPartialReelsRecoverButCancellationAndHiddenIntentRemain() {
        val id=store.saveUrl("https://www.instagram.com/reel/RecoverVideo/")
        store.edit(id){it.put("state","READY").put("note","Моя заметка")}
        assertTrue(needsInstagramVideoRecovery(store.find(id)!!,store))
        val asset=storedVideo();store.attachFiles(id,listOf(asset))
        assertFalse(needsInstagramVideoRecovery(store.find(id)!!,store))
        store.localFile(asset)!!.writeBytes(byteArrayOf(9,8,7)) // same length, wrong bytes
        assertTrue(needsInstagramVideoRecovery(store.find(id)!!,store))
        store.edit(id){it.put("state","CANCELLED")}
        assertFalse(needsInstagramVideoRecovery(store.find(id)!!,store))
        store.edit(id){it.put("state","PARTIAL").put("recoveryHiddenMedia",JSONArray().put(JSONObject().put("id","clip")))}
        assertFalse(needsInstagramVideoRecovery(store.find(id)!!,store))
        assertEquals("Моя заметка",store.find(id)!!.note)
    }
    @Test fun emptyResponseCannotConfirmACorruptedReelAsAvailableOffline() = runBlocking {
        val url = "https://www.instagram.com/reel/RecoverVideo/"
        val id = store.saveUrl(url)
        val asset = storedVideo()
        store.attachFiles(id, listOf(asset))
        suspend fun retry() = applyImportedPage(store, store.find(id)!!, byteArrayOf(), "text/html", url) { _, _ ->
            error("No downloads on an empty response")
        }
        retry()
        assertEquals("READY", store.find(id)?.state)
        checkNotNull(store.localFile(asset)).writeBytes(byteArrayOf(7, 8, 9))
        retry()
        assertEquals("PARTIAL", store.find(id)?.state)
    }

    @Test fun usableVideoRejectsEmptyTruncatedAndWrongDigestCache() {
        val asset=storedVideo();val file=store.localFile(asset)!!
        assertNotNull(store.usableVideoFile(asset,true))
        file.writeBytes(byteArrayOf())
        assertNull(store.usableVideoFile(asset))
        file.writeBytes(byteArrayOf(1,2))
        assertNull(store.usableVideoFile(asset))
        file.writeBytes(byteArrayOf(9,8,7))
        assertNotNull(store.usableVideoFile(asset)) // Cheap UI check; import explicitly verifies the hash.
        assertNull(store.usableVideoFile(asset,true))
    }

    @Test fun instagramPlayerChoosesTheCurrentOriginalBeforeAnOlderLocalVideo() {
        val older = storedVideo().put("id", "older")
        val current = storedVideo(byteArrayOf(4, 5, 6)).put("id", "current")
        for (kind in listOf("p", "reel")) {
            val entry = LibraryEntry(JSONObject()
                .put("sourceUrl", "https://www.instagram.com/$kind/CurrentClip/")
                .put("attachments", JSONArray().put(older).put(current))
                .put("webPublication", JSONObject().put("instagramOriginalIds", JSONArray().put("current"))))
            assertEquals("current", entry.localInstagramVideo(store)?.text("id"))
            val currentFile = checkNotNull(store.localFile(current))
            currentFile.writeBytes(byteArrayOf())
            assertEquals("older", entry.localInstagramVideo(store)?.text("id"))
            currentFile.writeBytes(byteArrayOf(4, 5, 6))
        }
    }
    @Test fun verifiedDownloadAtomicallyRepairsItsCorruptContentAddressedFile() {
        val original=storedVideo();val target=store.localFile(original)!!
        target.writeBytes(byteArrayOf(7,8,9))
        val fresh=File.createTempFile("verified-repair",".mp4",store.mediaRoot).apply{writeBytes(byteArrayOf(1,2,3))}
        val installed=installVerifiedMediaDownload(fresh,store.mediaRoot)
        assertEquals(target,installed)
        assertEquals(original.text("sha256"),hash(installed))
        assertArrayEquals(byteArrayOf(1,2,3),installed.readBytes())
    }
    @Test fun mergingVerifiedSameBytesRepairsMetadataWithoutChangingIdentityOrUserFields() {
        val fresh=storedVideo().put("id","fresh-download").put("width",720).put("height",1280).put("durationMs",12_000L)
        val old=JSONObject(fresh.toString()).put("id","stable-attachment").put("byteSize",100L).put("mimeType","video/unknown")
            .put("displayName","Моё имя.mp4").put("sourceAttachmentId","original-parent")
        val record=JSONObject().put("note","Моя заметка").put("attachments",JSONArray().put(old))
            .put("recoveryMediaOcr",JSONObject().put("stable-attachment","Сохранённый текст"))
        val web=JSONObject().put("instagramKind","VIDEO").put("readerBlocks",JSONArray().put(JSONObject().put("kind","VIDEO").put("attachmentId","fresh-download")))
        assertNull(store.usableVideoFile(old))
        mergePublication(record,web,JSONArray().put(fresh))
        val retained=record.getJSONArray("attachments").getJSONObject(0)
        assertNotNull(store.usableVideoFile(retained,true))
        assertEquals("stable-attachment",retained.text("id"))
        assertEquals("Моё имя.mp4",retained.text("displayName"))
        assertEquals("original-parent",retained.text("sourceAttachmentId"))
        assertEquals("Моя заметка",record.text("note"))
        assertEquals("Сохранённый текст",record.getJSONObject("recoveryMediaOcr").text("stable-attachment"))
        assertEquals("stable-attachment",web.getJSONArray("readerBlocks").getJSONObject(0).text("attachmentId"))
    }
    @Test fun aPhotoPostIsNotRequeuedAsAMissingReel() {
        val id=store.saveUrl("https://www.instagram.com/p/OnlyPhoto/");store.edit(id){it.put("state","PARTIAL")}
        assertFalse(needsInstagramVideoRecovery(store.find(id)!!,store))
    }

    @Test fun previewOnlyResponseKeepsThePosterAndReportsPartialImport() = runBlocking {
        val url = "https://www.instagram.com/p/Df_7Qn1KBJe/?jplx=MTFxZHJtamJjZmhiMg=="
        val canonical = "https://www.instagram.com/tereza_inbox/p/Df_7Qn1KBJe/"
        val poster = "https://image.cdninstagram.com/poster.jpg"
        val id = store.saveUrl(url)
        val html = """
            <meta property="og:url" content="$canonical">
            <meta property="og:type" content="article">
            <meta name="medium" content="image">
            <meta property="og:image" content="$poster">
            <meta property="og:description" content="Мясо по-грузински">
        """.trimIndent()
        val image = storedVideo(origin = poster).put("mimeType", "image/jpeg").put("role", "POSTER")
        val retry = applyImportedPage(store, store.find(id)!!, html.toByteArray(), "text/html", canonical,
            downloadVideo = { error("The page exposes no video") }) { address, role ->
            assertEquals(poster, address)
            assertEquals("POSTER", role)
            image
        }
        val saved = store.find(id)!!
        assertFalse(retry)
        assertEquals("PARTIAL", saved.state)
        assertEquals("Сохранена обложка. Instagram не предоставил файл публикации.", saved.error)
        assertEquals("POSTER", saved.localCover(store)?.text("role"))
    }

    @Test fun sameShortcodeAllowsReelMetadataAndRejectsOtherPosts() {
        val url = "https://www.instagram.com/p/VideoAsPost/"
        val reel = "https://www.instagram.com/author/reel/VideoAsPost/"
        val bytes = """
            <meta property="og:url" content="$reel">
            <meta name="medium" content="video">
            <meta property="og:image" content="https://image.cdninstagram.com/poster.jpg">
        """.trimIndent().toByteArray()
        val page = extractPageBytes(bytes, "text/html", reel, url)
        assertEquals("VIDEO", page.instagramKind)
        assertEquals(1, page.instagramExpectedAssets)
        assertNotNull(page.cover)
        assertNull(extractPageBytes(bytes, "text/html", reel, url.replace("VideoAsPost", "Different")).cover)
    }

    @Test fun videoEmbedWithoutFileStillSavesItsCaptionAndAuthor() = runBlocking {
        val url = "https://www.instagram.com/reel/CaptionOnly/"
        val id = store.saveUrl(url)
        applyImportedPage(store, store.find(id)!!, byteArrayOf(), "text/html", url,
            getInstagramEmbed = {
                InstagramPublicMedia("Автор", "Публичная подпись к ролику", "VIDEO", 1, emptyList())
            }) { _, _ -> error("The embed does not expose a file") }
        val saved = store.find(id)!!
        assertEquals("PARTIAL", saved.state)
        assertEquals("VIDEO", saved.web?.text("instagramKind"))
        assertEquals("Автор", saved.web?.text("author"))
        assertEquals("Публичная подпись к ролику", saved.readerTitle)
        assertEquals("Публичная подпись к ролику", saved.readerBody)
        assertTrue(saved.content.isEmpty())
    }

    @Test fun postRouteCanRecoverVideoFromThePublicReelAlias() = runBlocking {
        val url = "https://www.instagram.com/p/VideoAsPost/"
        val source = "https://video.cdninstagram.com/clip.mp4"
        val id = store.saveUrl(url)
        val bytes = """<meta property="og:url" content="$url">""".toByteArray()
        applyImportedPage(store, store.find(id)!!, bytes, "text/html", url,
            downloadVideo = { address -> assertEquals(source, address); storedVideo(origin = source) },
            getInstagramEmbed = { null }, getCaptionedEmbed = { null },
            getAlternateVideoEmbed = {
                InstagramPublicMedia("Автор", "", "VIDEO", 1, listOf(InstagramAsset("VIDEO", source)))
            }) { _, _ -> error("The public embed only exposes video") }
        assertEquals("READY", store.find(id)?.state)
        assertEquals("VIDEO", store.find(id)?.web?.text("instagramKind"))
    }
    @Test fun videoPostMetadataAllowsRepairWithoutTreatingEveryPhotoAsReel() {
        val url="https://www.instagram.com/p/VideoAsPost/"
        val id=store.saveUrl(url)
        store.edit(id){it.put("state","PARTIAL").put("webPublication",JSONObject().put("requestedUrl",url).put("instagramKind","VIDEO"))}
        assertTrue(needsInstagramVideoRecovery(store.find(id)!!,store))
        store.edit(id){it.getJSONObject("webPublication").put("requestedUrl","https://www.instagram.com/p/OtherPost/")}
        assertFalse(needsInstagramVideoRecovery(store.find(id)!!,store))
    }
    @Test fun singleVideoSharedAsPostUsesVerifiedCaptionedCdnFallback()=runBlocking {
        val url="https://www.instagram.com/p/VideoAsPost/";val first="https://video.cdninstagram.com/first.mp4";val second="https://video-alt.cdninstagram.com/second.mp4"
        val id=store.saveUrl(url);val asset=storedVideo(origin=second);val attempts=mutableListOf<String>()
        val primary="<meta property=\"og:url\" content=\"$url\"><meta property=\"og:description\" content=\"Caption\">"
        val retry=applyImportedPage(store,store.find(id)!!,primary.toByteArray(),"text/html",url,
            downloadVideo={address->attempts+=address;if(address==first)throw IOException("CDN temporarily unavailable");JSONObject(asset.toString())},
            getInstagramEmbed={InstagramPublicMedia("Author","Caption","VIDEO",1,listOf(InstagramAsset("VIDEO",first)))},
            getCaptionedEmbed={InstagramPublicMedia("Author","Caption","VIDEO",1,listOf(InstagramAsset("VIDEO",second)))}){_,_->error("No images")}
        assertEquals(listOf(first,second),attempts);assertFalse(retry)
        assertEquals("READY",store.find(id)!!.state)
    }
    @Test fun capturedPublicReelsReplayWithActualDownloadedVideoBytes()=runBlocking {
        val root=System.getenv("INSTA_REEL_CAPTURE_DIR")?.let(::File)
        Assume.assumeTrue(root?.resolve("download-validation.json")?.isFile==true)
        val directory=checkNotNull(root)
        for(code in listOf("DgEsIuyPyfM","Df7ftL_DvsE","DgrIRoNxfxF")) {
            val url="https://www.instagram.com/reel/$code/";val id=store.saveUrl(url)
            val source=directory.resolve("$code.mp4");assertTrue(source.length()>1_000_000)
            val sha=hash(source);source.copyTo(store.mediaRoot.resolve(sha),overwrite=true)
            fun embed(suffix:String)=instagramEmbedMedia(directory.resolve("$code-$suffix.html").readText(),url+if(suffix=="embed")"embed/"else"embed/captioned/",url)
            assertEquals("VIDEO",embed("embed")?.kind)
            val retry=applyImportedPage(store,store.find(id)!!,directory.resolve("$code-canonical.html").readBytes(),"text/html",url,
                downloadVideo={address->JSONObject().put("id","video-$code").put("sha256",sha).put("byteSize",source.length()).put("fileName","$sha.mp4")
                    .put("mimeType","video/mp4").put("role","CONTENT").put("originUrl",address).put("width",720).put("height",1280)},
                getInstagramEmbed={embed("embed")},getCaptionedEmbed={embed("captioned")}){_,_->throw IOException("Poster omitted in replay")}
            assertFalse(retry);assertEquals("READY",store.find(id)!!.state)
            assertEquals(sha,hash(store.usableVideoFile(store.find(id)!!.content.single(),true)!!))
        }
    }
}
