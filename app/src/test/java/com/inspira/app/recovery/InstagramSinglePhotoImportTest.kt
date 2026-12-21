package com.inspira.app.recovery

import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class InstagramSinglePhotoImportTest {
    private val url = "https://www.instagram.com/p/DgPDTjqzI-V/"
    private val caption = "30 Professional Micro interection buttons for Ui Designers 😀"
    private lateinit var store: LibraryStore
    private lateinit var context: Context
    @Before fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase("recovery-library.db")
        store = LibraryStore(context)
    }
    @After fun cleanup() { store.close(); context.deleteDatabase("recovery-library.db") }

    // Minimal structure captured from the public 2026-12-12 GraphImage embed responses.
    private fun embed(image: String, captioned: Boolean = false) = """
        <div class="Embed" data-permalink="$url" data-media-type="GraphImage">
          <a class="UsernameText">gfx.om</a><img class="EmbeddedMediaImage" src="$image">
          ${if (captioned) "<div class=\"Caption\"><a class=\"CaptionUsername\">gfx.om</a><br><br>$caption<div class=\"CaptionComments\"><a>View all comments</a></div></div>" else ""}
        </div><script>PolarisEmbedSimple {"contextJSON":null}</script>
    """.trimIndent()

    @Test fun entersFromTheFullSharedLinkWithItsQueryParameter() {
        val original = "$url?bqrl=dWN2NWczaGt4bG9x"
        assertEquals(url, canonicalUrl(original))
        val id = store.saveUrl(original)
        assertEquals(id, store.saveUrl(url))
        assertEquals(url, canonicalUrl(store.find(id)!!.url))
    }

    @Test fun captionedSingleImageKeepsOnlySourceCaptionNotUsernameOrCommentChrome() {
        val media = instagramEmbedMedia(embed("https://scontent.cdninstagram.com/photo.jpg", true), url + "embed/captioned/", url)!!
        assertEquals("PHOTO", media.kind)
        assertEquals(1, media.count)
        assertEquals(caption, media.caption)
        assertEquals("gfx.om", media.author)
    }

    @Test fun matchingPostPermalinkCanCorrectAReelAliasButNotAConfirmedVideo() = runBlocking {
        val alias = url.replace("/p/", "/reel/")
        val id = store.saveUrl(alias)
        val image = "https://scontent.cdninstagram.com/photo.jpg"
        val photo = instagramEmbedMedia(embed(image, true), alias + "embed/", alias)!!
        val temp = java.io.File.createTempFile("alias-photo", ".png", store.mediaRoot)
        val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        temp.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        val sha = hash(temp)
        temp.renameTo(store.mediaRoot.resolve(sha))
        val asset = JSONObject().put("id", "downloaded-photo").put("originUrl", image).put("sha256", sha)
            .put("fileName", "$sha.png").put("mimeType", "image/png").put("width", 8).put("height", 8)
        val page = "<meta property=\"og:url\" content=\"$url\">".toByteArray()
        // Earlier versions stored a video hint when the shared route was /reel/ and only a poster was present.
        store.edit(id) { record -> record.put("state", "PARTIAL").put("webPublication", JSONObject()
            .put("requestedUrl", alias).put("instagramKind", "VIDEO").put("instagramExpectedAssets", 1)) }
        applyImportedPage(store, store.find(id)!!, page, "text/html", alias, getInstagramEmbed = { photo }) { _, role ->
            asset.put("role", role)
        }
        val saved = store.find(id)!!
        assertEquals("READY", saved.state)
        assertEquals("Фото", saved.format)
        assertFalse(saved.expectsInstagramVideo())
        assertFalse(saved.isReel())
        assertEquals(id, store.saveUrl(url))

        store.edit(id) { record -> record.getJSONObject("webPublication").put("instagramKind", "VIDEO")
            .put("instagramVideoVerified", true) }
        applyImportedPage(store, store.find(id)!!, page, "text/html", alias, getInstagramEmbed = { photo }) { _, _ ->
            error("A photo must not replace a confirmed video")
        }
        assertEquals("PARTIAL", store.find(id)?.state)
        assertTrue(store.find(id)!!.expectsInstagramVideo())
    }

    @Test fun failedSingleImageCdnUsesSameVerifiedPostCaptionedEmbedAndBecomesReady() = runBlocking {
        val first = "https://scontent.cdninstagram.com/photo.jpg"
        val fallback = "https://scontent-ord5-2.cdninstagram.com/photo.jpg"
        val id = store.saveUrl(url)
        var captionedLoads = 0
        val attempts = mutableListOf<String>()
        val canonical = "<meta property=\"og:url\" content=\"$url\"><meta property=\"og:description\" content=\"Source caption\">"
        val retry = applyImportedPage(store, store.find(id)!!, canonical.toByteArray(), "text/html; charset=utf-8", url,
            getInstagramEmbed = { instagramEmbedMedia(embed(first), url + "embed/", url) },
            getCaptionedEmbed = { captionedLoads++; instagramEmbedMedia(embed(fallback,true), url + "embed/captioned/",url) }) { address, role ->
            attempts += address
            if (address == first) throw IOException("Temporary public CDN failure")
            assertEquals(fallback,address)
            val bitmap = Bitmap.createBitmap(8,8,Bitmap.Config.ARGB_8888)
            val temp = java.io.File.createTempFile("single-photo", ".png",store.mediaRoot)
            temp.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) };bitmap.recycle()
            val sha = hash(temp);temp.renameTo(store.mediaRoot.resolve(sha))
            JSONObject().put("id","downloaded-photo").put("originUrl",address).put("sha256",sha)
                .put("fileName","$sha.png").put("byteSize",store.mediaRoot.resolve(sha).length())
                .put("mimeType","image/png").put("role",role).put("width",8).put("height",8)
        }
        assertFalse(retry)
        assertEquals(listOf(first,fallback),attempts)
        assertEquals(1,captionedLoads)
        val saved = store.find(id)!!
        assertEquals("READY",saved.state)
        assertEquals(url,saved.url)
        assertEquals(1,saved.content.size)
        assertEquals(fallback,saved.content.single().text("originUrl"))
        assertNotNull(store.localFile(saved.content.single()))
    }

    @Test fun instagramKeepsJpegRenditionFromHeicPathWhileGenericArticlesKeepTheirFormatRules() {
        val rendition = "https://scontent.cdninstagram.com/photo.heic?stp=dst-jpg_e35"
        val source = embed(rendition)
        val document = org.jsoup.Jsoup.parse(source, url)
        val img = checkNotNull(document.selectFirst("img"))
        assertTrue(articleImageUrls(img, img).isEmpty())
        val media = checkNotNull(instagramEmbedMedia(source, url + "embed/", url))
        assertEquals(rendition, media.assets.single().url)
        assertNull(instagramEmbedMedia(embed("https://example.org/photo.heic?stp=dst-jpg"), url + "embed/", url))
    }

    @Test fun capturedPublicResponsesSaveTheFullSharedPostOffline() = runBlocking {
        val capture = System.getenv("INSTA_SINGLE_PHOTO_CAPTURE")?.let { java.io.File(it) }
        org.junit.Assume.assumeTrue(capture?.resolve("public-photo.jpg")?.isFile == true)
        val directory = checkNotNull(capture)
        val id = store.saveUrl("$url?bqrl=dWN2NWczaGt4bG9x")
        val original = directory.resolve("public-photo.jpg")
        val digest = hash(original)
        val local = original.copyTo(store.mediaRoot.resolve(digest), overwrite = true)
        val media = instagramEmbedMedia(directory.resolve("embed.html").readText(), url + "embed/", url)
        assertNotNull(media)
        assertEquals("PHOTO", media?.kind)
        assertEquals(1, media?.count)
        val retry = applyImportedPage(store, store.find(id)!!, directory.resolve("canonical.html").readBytes(),
            "text/html; charset=utf-8", url, getInstagramEmbed = { media }, getCaptionedEmbed = {
                instagramEmbedMedia(directory.resolve("captioned.html").readText(), url + "embed/captioned/", url)
            }) { address, role ->
            assertTrue(isInstagramMediaUrl(address))
            JSONObject().put("id", "live-single-photo").put("originUrl", address).put("role", role)
                .put("sha256", digest).put("mimeType", "image/jpeg").put("fileName", "$digest.jpg")
                .put("byteSize", local.length()).put("width", 1440).put("height", 1799)
        }
        assertFalse(retry)
        val saved = store.find(id)!!
        assertEquals("READY", saved.state)
        assertEquals(1, saved.content.size)
        assertEquals(digest, saved.content.single().text("sha256"))
        assertEquals(220463L, store.localFile(saved.content.single())?.length())
    }

    @Test fun mismatchedEmbedCannotSupplySingleImageFallback() {
        val wrong = embed("https://scontent.cdninstagram.com/photo.jpg").replace("DgPDTjqzI-V","DifferentPost")
        assertNull(instagramEmbedMedia(wrong,url + "embed/",url))
    }
}
