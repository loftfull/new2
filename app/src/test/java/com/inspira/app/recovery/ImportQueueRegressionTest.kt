package com.inspira.app.recovery

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ImportQueueRegressionTest {
    @Test fun maxMessageShellKeepsOnlyTheOriginalLink() = runBlocking {
        val url = "https://max.ru/c/-78461781216518/AaJo8FyrBfg"
        val shared = "$url?from=share"
        val shell = """
            <meta property="og:title" content="MAX — мессенджер">
            <meta property="og:image" content="https://max.ru/brand.png">
            <h1>Сообщение в MAX</h1><a href="https://web.max.ru/c/-78461781216518/AaJo8FyrBfg">Открыть</a>
        """.trimIndent()
        val context = ApplicationProvider.getApplicationContext<Context>()
        LibraryStore(context, projectId = UUID.randomUUID().toString()).use { store ->
            assertEquals(url, canonicalUrl("https://www.max.ru/c/-78461781216518/AaJo8FyrBfg/"))
            assertNull(maxMessagePath("https://max.ru.example.com/c/-78461781216518/AaJo8FyrBfg"))
            val id = store.saveUrl(shared)
            assertFalse(applyImportedPage(store, requireNotNull(store.find(id)), shell.toByteArray(), "text/html", url) { _, _ ->
                error("The messenger logo is not the publication")
            })
            val saved = requireNotNull(store.find(id))
            assertEquals(shared, saved.url)
            assertEquals(id, store.saveUrl(url))
            assertEquals("MAX", saved.catalogSourceKey())
            assertEquals("PARTIAL", saved.state)
            assertTrue(saved.error.contains("доступны в MAX"))
            assertTrue(saved.attachments.isEmpty())
        }
    }

    @Test fun videoIsPublishedWhileCarouselImagesAreStillLoading() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        LibraryStore(context, projectId = UUID.randomUUID().toString()).use { store ->
            val url = "https://www.instagram.com/p/VideoCheckpoint/"
            val id = store.saveUrl(url)
            val revision = requireNotNull(store.find(id)).importRevision
            val pending = requireNotNull(store.claimImport(id, revision))
            val imageUrl = "https://scontent.cdninstagram.com/photo.jpg"
            val videoUrl = "https://scontent.cdninstagram.com/clip.mp4"
            val image = JSONObject().put("kind", "IMAGE").put("imageOriginUrl", imageUrl)
            val video = JSONObject().put("kind", "VIDEO").put("embedOriginUrl", videoUrl)
            val page = ExtractedPage("Carousel", "", JSONArray().put(image).put(video), "", null, url,
                instagramKind = "CAROUSEL", instagramExpectedAssets = 2)
            val binary = java.io.File.createTempFile("clip", ".mp4", store.mediaRoot)
            binary.writeBytes(byteArrayOf(1, 2, 3, 4))
            val digest = hash(binary)
            check(binary.renameTo(store.mediaRoot.resolve(digest)))
            val attachment = JSONObject().put("id", "video").put("role", "CONTENT").put("mimeType", "video/mp4")
                .put("sha256", digest).put("byteSize", 4).put("fileName", "$digest.mp4").put("originUrl", videoUrl)
            val retry = applyImportedPage(store, pending, byteArrayOf(), "text/html", url, revision = revision,
                extracted = page, downloadVideo = { attachment }) { _, _ ->
                val saved = requireNotNull(store.find(id))
                assertEquals("PROCESSING", saved.state)
                assertEquals("video", saved.content.single().text("id"))
                assertEquals("video", galleryAssets(saved, null).single().text("id"))
                throw IOException("CDN timeout")
            }
            assertTrue(retry)
            assertEquals("PARTIAL", requireNotNull(store.find(id)).state)
        }
    }

    @Test fun networkWindowExpiresBeforeMakingTheNextRequest() {
        assertThrows(SocketTimeoutException::class.java) {
            PublicHttp.withDeadline(System.nanoTime() - 1L) { PublicHttp.fetch("https://www.instagram.com/", 1) }
        }
    }

    @Test fun slowMetadataLeavesAnIndependentBoundedWindowForCarouselMedia() {
        var now = 0L
        val window = InstagramNetworkWindow { now }
        now = java.util.concurrent.TimeUnit.SECONDS.toNanos(60)
        assertTrue(window.mediaDeadline(20) - now >= java.util.concurrent.TimeUnit.SECONDS.toNanos(180))
        val end = window.mediaDeadline(20)
        now += java.util.concurrent.TimeUnit.SECONDS.toNanos(30)
        assertEquals(end, window.mediaDeadline(20))
        assertTrue(window.metadataDeadline < now)
    }

    @Test fun carouselFallbackRequiresOneProvenSlideOfTheSameMediaKind() {
        val first = "https://scontent.cdninstagram.com/files/image.jpg?old"
        val mirror = InstagramAsset("IMAGE", "https://scontent-2.cdninstagram.com/files/image.jpg?new")
        val other = InstagramAsset("IMAGE", "https://scontent-2.cdninstagram.com/files/second.jpg")
        val carousel = InstagramPublicMedia("", "", "CAROUSEL", 2, listOf(mirror, other))
        assertEquals(mirror, matchingInstagramCarouselAsset(carousel, 2, "IMAGE", listOf(first)))
        assertNull(matchingInstagramCarouselAsset(carousel, 3, "IMAGE", listOf(first)))
        assertNull(matchingInstagramCarouselAsset(carousel, 2, "VIDEO", listOf(first)))
        assertNull(matchingInstagramCarouselAsset(carousel.copy(assets = listOf(mirror, mirror)), 2, "IMAGE", listOf(first)))
    }

    @Test fun ownTagCatalogIsProfileSpecificAndHidesWithoutEditingMaterials() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val project = UUID.randomUUID().toString()
        LibraryStore(context, projectId = project).use { store ->
            store.setCatalogTag("Мой новый тег", true)
            store.setCatalogTag("Старая метка", false)
        }
        LibraryStore(context, projectId = project).use { store ->
            assertEquals(listOf("Мой новый тег"),
                store.tagCatalog.value.ownTags(listOf("Старая метка"), TagAliases()))
            store.setCatalogTag("Старая метка", true)
            assertEquals(listOf("Мой новый тег", "Старая метка"),
                store.tagCatalog.value.ownTags(listOf("Старая метка"), TagAliases()))
        }
        LibraryStore(context, projectId = UUID.randomUUID().toString()).use { other ->
            assertEquals(TagCatalogPreferences(), other.tagCatalog.value)
        }
    }
}
