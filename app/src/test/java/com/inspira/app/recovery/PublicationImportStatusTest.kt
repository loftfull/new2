package com.inspira.app.recovery

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.SocketTimeoutException
import java.net.URLEncoder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PublicationImportStatusTest {
    private lateinit var store: LibraryStore
    private val pinUrl = "https://www.pinterest.com/pin/123456789/"
    private val slideUrls = (1..3).map { "https://i.pinimg.com/originals/$it.jpg" }

    @Before fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        app.deleteDatabase("recovery-library.db")
        app.filesDir.resolve("library-media").deleteRecursively()
        store = LibraryStore(app)
    }

    @After fun tearDown() = store.close()

    private fun pinHtml(): ByteArray {
        val pinId = "123456789"
        val metadata = URLEncoder.encode("""{"variables":{"pinId":"$pinId"}}""", "UTF-8")
        val slides = JSONArray(slideUrls.map { url -> JSONObject().put("images_orig", JSONObject().put("url", url)) })
        val pin = JSONObject().put("entityId", pinId).put("title", "Карусель")
            .put("carouselData", JSONObject().put("carouselSlots", slides))
        val response = JSONObject().put("data", JSONObject().put("v3GetPinQueryv2", JSONObject().put("data", pin)))
        return """<script data-relay-completed-request="true">window.__PWS_RELAY_REGISTER_COMPLETED_REQUEST__("$metadata", $response);</script>"""
            .toByteArray()
    }

    private suspend fun importPin(id: String, unavailable: String? = null, html: ByteArray = pinHtml()): Boolean =
        applyImportedPage(store, checkNotNull(store.find(id)), html, "text/html", pinUrl) { url, role ->
            if (url == unavailable) throw SocketTimeoutException("Временная ошибка")
            val index = slideUrls.indexOf(url)
            check(index >= 0)
            val temporary = store.mediaRoot.resolve("test-slide").apply { writeText(url) }
            val digest = hash(temporary)
            val permanent = store.mediaRoot.resolve(digest)
            if (permanent.exists()) temporary.delete() else check(temporary.renameTo(permanent))
            JSONObject().put("id", "slide-$index").put("role", role).put("mimeType", "image/jpeg")
                .put("sha256", digest).put("originUrl", url)
        }

    @Test fun retainedPinterestFileKeepsCompleteStatusAfterTransientDownloadFailure() = runBlocking {
        val id = store.saveUrl(pinUrl)
        assertFalse(importPin(id))
        store.requestImportRetry(id)

        assertFalse(importPin(id, slideUrls[1]))

        val saved = checkNotNull(store.find(id))
        assertEquals("READY", saved.state)
        assertEquals("", saved.error)
        assertEquals(listOf("slide-0", "slide-1", "slide-2"), galleryAssets(saved, null).map { it.text("id") })
    }

    @Test fun missingPinterestFileStaysPartialAndRetriesUntilTheFileReturns() = runBlocking {
        val id = store.saveUrl(pinUrl)
        importPin(id)
        val middle = checkNotNull(store.find(id)).content.single { it.text("id") == "slide-1" }
        assertTrue(checkNotNull(store.localFile(middle)).delete())

        assertTrue(importPin(id, slideUrls[1]))
        assertEquals("PARTIAL", store.find(id)?.state)
        assertEquals("Сохранено слайдов: 2 из 3.", store.find(id)?.error)

        assertFalse(importPin(id))
        assertEquals("READY", store.find(id)?.state)
    }

    @Test fun corruptPinterestFileIsNotCountedAfterNetworkFailure() = runBlocking {
        val id = store.saveUrl(pinUrl)
        importPin(id)
        val middle = checkNotNull(store.find(id)).content.single { it.text("id") == "slide-1" }
        val local = checkNotNull(store.localFile(middle))
        local.writeBytes(ByteArray(local.length().toInt()))
        assertTrue(importPin(id, slideUrls[1]))
        assertEquals("PARTIAL", store.find(id)?.state)
        assertEquals("Сохранено слайдов: 2 из 3.", store.find(id)?.error)
    }

    @Test fun previouslySavedHiddenPinterestSlideDoesNotMakeSnapshotPartial() = runBlocking {
        val id = store.saveUrl(pinUrl)
        importPin(id)
        store.hideMedia(id, "slide-1")

        assertFalse(importPin(id, html = "<html></html>".toByteArray()))

        val saved = checkNotNull(store.find(id))
        assertEquals("READY", saved.state)
        assertEquals(listOf("slide-0", "slide-2"), galleryAssets(saved, null).map { it.text("id") })
    }

    @Test fun weakerInstagramResponseCannotReplaceAnOfflineCarouselWithOneSlide() = runBlocking {
        val url = "https://www.instagram.com/p/StillACarousel/"
        val id = store.saveUrl(url)
        suspend fun save(count: Int, unavailable: Int? = null, refreshed: Boolean = false) {
            val media = InstagramPublicMedia("Author", "Caption", if (count > 1) "CAROUSEL" else "PHOTO", count,
                (1..count).map { InstagramAsset("IMAGE", "https://scontent.cdninstagram.com/$it.jpg" +
                    if (refreshed) "?token=changed" else "") })
            applyImportedPage(store, checkNotNull(store.find(id)), byteArrayOf(), "text/html", url,
                getInstagramEmbed = { media }) { address, role ->
                val fileName = address.substringBefore('?').substringAfterLast('/')
                if (fileName == "$unavailable.jpg") throw SocketTimeoutException()
                val temp = store.mediaRoot.resolve("instagram-slide").apply { writeText(address.substringBefore('?')) }
                val digest = installVerifiedMediaDownload(temp, store.mediaRoot).name
                temp.delete()
                JSONObject().put("id", fileName).put("role", role)
                    .put("mimeType", "image/jpeg").put("sha256", digest).put("originUrl", address)
            }
        }
        save(3, unavailable = 3)
        assertEquals("PARTIAL", store.find(id)?.state)
        save(3, unavailable = 1, refreshed = true)
        val recovered = checkNotNull(store.find(id))
        assertEquals("READY", recovered.state)
        assertEquals(listOf("1.jpg", "2.jpg", "3.jpg"), galleryAssets(recovered, null).map { it.text("id") })
        save(3)
        store.setReaderBody(id, "Моя редакция подписи")
        applyImportedPage(store, checkNotNull(store.find(id)), byteArrayOf(), "text/html", url) { _, _ ->
            error("A blank response has no download URLs")
        }
        assertEquals("READY", store.find(id)?.state)
        assertEquals("Моя редакция подписи", store.find(id)?.readerBody)
        assertEquals(id, store.saveUrl("https://www.instagram.com/reel/StillACarousel/?igsh=test"))
        save(1)
        val saved = checkNotNull(store.find(id))
        assertEquals("READY", saved.state)
        assertEquals("CAROUSEL", saved.web?.text("instagramKind"))
        assertEquals(3, saved.web?.optInt("instagramExpectedAssets"))
        assertEquals(listOf("1.jpg", "2.jpg", "3.jpg"), galleryAssets(saved, null).map { it.text("id") })

        assertTrue(checkNotNull(store.localFile(saved.content.last())).delete())
        applyImportedPage(store, checkNotNull(store.find(id)), byteArrayOf(), "text/html", url) { _, _ ->
            error("A blank response has no download URLs")
        }
        assertEquals("PARTIAL", store.find(id)?.state)
        assertEquals("Сохранено медиа: 2 из 3.", store.find(id)?.error)
        save(1)
        assertEquals("PARTIAL", store.find(id)?.state)
        assertEquals("Сохранено медиа: 2 из 3.", store.find(id)?.error)
    }

    @Test fun vcEditorialPhotoWinsOverUnknownBrandedMetadata() {
        val first = "https://leonardo.osnova.io/photo.jpg"
        val html = """
            <meta property="og:image" content="https://vc.ru/static/shared-preview.jpg">
            <div class="content"><div class="content__body"><article class="content__blocks">
            <p>Первый абзац публикации.</p><img src="$first"></article></div></div>
        """.trimIndent()
        val page = extractPage(html, "https://vc.ru/ai/42-models")
        assertEquals(first, page.cover)
        assertTrue(page.coverAlternates.none { "shared-preview" in it })
    }

    @Test fun changedArticleBodyIsAvailableInHistoryWithoutMarkingOfflineCopyPartial() = runBlocking {
        val url = "https://example.org/updated-article"
        val id = store.saveUrl(url)
        suspend fun importArticle(body: String): Boolean = applyImportedPage(store, checkNotNull(store.find(id)),
            "<article><p>$body</p></article>".toByteArray(), "text/html", url) { _, _ -> error("Unexpected media") }

        assertFalse(importArticle("Исходный текст сохранён офлайн."))
        assertFalse(importArticle("Обновлённый текст доступен в версиях."))

        val saved = checkNotNull(store.find(id))
        assertEquals("READY", saved.state)
        assertEquals("", saved.error)
        assertEquals("Исходный текст сохранён офлайн.", saved.readerBody)
        assertEquals("Обновлённый текст доступен в версиях.",
            saved.json.optJSONArray("webPublicationVersions")?.optJSONObject(0)?.text("readableText"))
    }

}
