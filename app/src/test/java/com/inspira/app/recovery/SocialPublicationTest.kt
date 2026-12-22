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
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SocialPublicationTest {
    private val vk = "https://vk.com/wall-23946501_9796"
    private val max = "https://max.ru/c/-78461781216518/AaJo8FyrBfg"
    private val png = "https://sun1-1.userapi.com/content.png"
    private val vkPath = "vk/5.199"
    private val maxPath = "max/2026-12-22"

    private fun fixture(path: String): JSONObject = JSONObject(checkNotNull(javaClass.getResourceAsStream("/social-api/$path"))
        .bufferedReader().use { it.readText() })

    private fun importEntry(store: LibraryStore, id: String): LibraryEntry {
        if (store.find(id)?.needsImport != true) assertTrue(store.requestImportRetry(id))
        val entry = checkNotNull(store.find(id))
        return checkNotNull(store.claimImport(id, entry.importRevision))
    }

    private fun storedImage(store: LibraryStore, address: String, role: String = "CONTENT"): JSONObject {
        val temp = File.createTempFile("fixture", ".png", store.mediaRoot).apply { writeText(address) }
        val saved = installVerifiedMediaDownload(temp, store.mediaRoot)
        return JSONObject().put("id", address.substringAfterLast('/')).put("sha256", saved.name)
            .put("originUrl", address).put("role", role).put("mimeType", "image/png").put("byteSize", saved.length())
    }

    @Test fun vkNormalizesWallLinksAndRejectsOtherPostsOrLoginShells() {
        assertEquals(vk, canonicalUrl("https://m.vk.ru/example?w=wall-23946501_9796%2Fabc"))
        assertNull(vkWallPost("https://vk.com.example.org/wall-23946501_9796"))
        assertNull(vkWallPost("https://vk.com/photo-23946501_9796"))
        assertEquals("https://vkvideo.ru/video-23946501_20", publicVkVideoUrl("https://vk.ru/video-23946501_20"))
        assertNull(publicVkVideoUrl("https://vkvideo.ru.example.com/video-23946501_20"))
        assertNotNull(MediaDownloader.SEAL.intentFor(vk))
        assertNull(MediaDownloader.INSTADOWNLOAD.intentFor(vk))
        assertNull(MediaDownloader.SEAL.intentFor(max))
        val shell = "<meta property='og:description' content='Вход'><h1>Вход в VK</h1>"
        assertEquals(0, extractPage(shell, vk).blocks.length())
        val other = "<link rel='canonical' href='https://vk.com/wall-23946501_9797'><meta property='og:description' content='Другой пост'>"
        assertEquals(0, extractPage(other, vk).blocks.length())
        val post = """<div id="post-23946501_9796"><div class="wall_post_text">Первый кадр</div>
            <div class="page_post_sized_thumbs"><img src="$png"></div></div>"""
        val public = extractPage(post, vk)
        assertEquals("Первый кадр", public.readable)
        assertEquals(png, public.cover)
        assertTrue(public.title.isBlank())
    }

    @Test fun vkApiKeepsOriginalPhotosAndLinksVideosToTheirPublicPlayer() {
        val response = JSONObject("""{"response":{"items":[{"id":9795,"owner_id":-23946501,"text":"Другая запись"},
            {"id":9796,"owner_id":-23946501,"from_id":-23946501,"text":"Текст поста","attachments":[
            {"type":"photo","photo":{"orig_photo":{"url":"$png"},"sizes":[
              {"type":"z","width":900,"height":680,"url":"https://sun1-1.userapi.com/full.png"},
              {"type":"q","width":320,"height":200,"url":"https://sun1-1.userapi.com/cropped.png"},
              {"type":"w","width":2000,"height":1800,"url":"https://unrelated.example/photo.png"}]}},
            {"type":"video","video":{"owner_id":-23946501,"id":20,"player":"https://unrelated.example/player"}}]}],
            "groups":[{"id":23946501,"name":"Автор поста"}]}}""")
        val page = requireNotNull(vkApiPage(response, vk, "-23946501_9796"))
        assertEquals("Автор поста", page.author)
        assertEquals("https://vk.com/club23946501", page.authorUrl)
        assertEquals("Текст поста", page.readable)
        assertEquals(listOf("PARAGRAPH", "IMAGE", "EMBED"), page.blocks.objects().map { it.text("kind") })
        assertEquals(listOf("https://sun1-1.userapi.com/full.png"),
            page.blocks.getJSONObject(1).getJSONArray("alternateImageUrls").strings())
        assertEquals("https://vkvideo.ru/video-23946501_20", page.blocks.getJSONObject(2).text("embedOriginUrl"))
    }

    @Test fun maxChecksTheMessageAndChatBeforeReadingAttachments() {
        val path = requireNotNull(maxMessagePath(max))
        val result = JSONObject("""{"recipient":{"chat_id":-78461781216518},"body":{"mid":"AaJo8FyrBfg",
            "text":"Сообщение с видео","attachments":[{"type":"image","payload":{"url":"https://media.max.ru/p.png"}},
            {"type":"video","payload":{"token":"Video_47"}},{"type":"audio","payload":{}}]}}""")
        var videoId = ""
        val page = requireNotNull(maxApiPage(result, max, path) { token ->
            videoId = token
            JSONObject("""{"urls":{"mp4_720":"https://media.max.ru/720.mp4","mp4_360":"https://media.max.ru/360.mp4"}}""")
        })
        assertEquals("Video_47", videoId)
        assertEquals(listOf("PARAGRAPH", "IMAGE", "VIDEO"), page.blocks.objects().map { it.text("kind") })
        assertEquals("https://media.max.ru/720.mp4", page.blocks.getJSONObject(2).text("embedOriginUrl"))
        assertTrue(page.sourceNotice.contains("Часть вложений"))
        result.getJSONObject("recipient").put("chat_id", 9)
        assertNull(maxApiPage(result, max, path) { error("Another chat must never be fetched") })
    }

    @Test fun officialVkFixtureChecksCredentialsFallbackAndThrottlingSeparately() = runBlocking {
        LibraryStore(ApplicationProvider.getApplicationContext<Context>()).use { store ->
            val input = "$vk?from=share"
            val id = store.saveUrl(input)
            val emptyPublic = "<html><title>Вход</title></html>".toByteArray()
            val public = """<div id="post-23946501_9796"><div class="wall_post_text">Доступный текст</div>
                <div class="wall_album"><img src="$png"></div></div>""".toByteArray()
            suspend fun import(file: String, fallback: ByteArray): Boolean {
                val entry = importEntry(store, id)
                return importSocialPublicationFromSources(store, entry, entry.importRevision, "fixture-api-value",
                    readApi = { url, auth ->
                        assertEquals("https://api.vk.com/method/wall.getById?posts=-23946501_9796&extended=1&v=5.199", url)
                        assertEquals("Bearer fixture-api-value", auth)
                        fixture("$vkPath/$file")
                    }, readPublic = { address, allow ->
                        assertEquals(input, address)
                        assertFalse(allow("https://vk.com/wall-23946501_9795"))
                        Triple(fallback, "text/html", vk)
                    }, downloadVideo = { error("VK embed does not provide a file") },
                    downloadImage = { address, role -> storedImage(store, address, role) })
            }
            assertTrue(import("wall.getById-rate-limited.json", emptyPublic))
            var saved = checkNotNull(store.find(id))
            assertEquals(setOf(SocialSourceIssue.RateLimit), saved.socialImportDetails()?.issues)
            assertFalse(saved.error.contains("Synthetic"))
            assertFalse(import("wall.getById-auth-error.json", public))
            saved = checkNotNull(store.find(id))
            assertEquals("READY", saved.state)
            assertEquals(input, saved.url)
            assertEquals("", saved.error)
            assertEquals(1, saved.socialImportDetails()?.saved)
            val local = saved.content.single()
            store.updateMaterialMetadata(id, "Мой заголовок", null)
            assertFalse(import("wall.getById-expanded.json", emptyPublic))
            saved = checkNotNull(store.find(id))
            assertEquals("Мой заголовок", saved.readerTitle)
            assertEquals("PARTIAL", saved.state)
            assertEquals("https://vk.com/club23946501", saved.authorProfileUrl())
            assertEquals(setOf(SocialSourceIssue.SourceOnlyVideo), saved.socialImportDetails()?.issues)
            assertEquals(local.text("sha256"), saved.content.single().text("sha256"))
            assertTrue(saved.readerBlocks.any { it.text("embedOriginUrl") == "https://vkvideo.ru/video-23946501_20" })
        }
    }

    @Test fun officialMaxFixturesDistinguishSchemaEmptyTransferAndUnsupportedAttachments() = runBlocking {
        LibraryStore(ApplicationProvider.getApplicationContext<Context>()).use { store ->
            val id = store.saveUrl(max)
            suspend fun import(file: String, failingVideo: Boolean): Boolean {
                val entry = importEntry(store, id)
                return importSocialPublicationFromSources(store, entry, entry.importRevision, "fixture-bot-value",
                    readApi = { url, auth ->
                        assertEquals("fixture-bot-value", auth)
                        when (url) {
                            "https://platform-api2.max.ru/messages/AaJo8FyrBfg" -> fixture("$maxPath/$file")
                            "https://platform-api2.max.ru/videos/Video_47" -> fixture("$maxPath/videos-mp4.json")
                            else -> error("unexpected API URL")
                        }
                    }, readPublic = { _, _ -> Triple(byteArrayOf(), "text/html", max) },
                    downloadVideo = { address ->
                        if (failingVideo) throw ImportStorageException(java.io.IOException("private fixture path"))
                        assertEquals("https://media.max.ru/720.mp4", address)
                        storedImage(store, address).put("mimeType", "video/mp4")
                    }, downloadImage = { address, role -> storedImage(store, address, role) })
            }
            assertFalse(import("messages-unexpected-shape.json", false))
            assertEquals(setOf(SocialSourceIssue.UnexpectedResponse), store.find(id)?.socialImportDetails()?.issues)
            assertFalse(import("messages-empty.json", false))
            assertEquals(setOf(SocialSourceIssue.Empty), store.find(id)?.socialImportDetails()?.issues)
            assertFalse(import("messages-mixed.json", true))
            var saved = checkNotNull(store.find(id))
            assertEquals(SocialImportDetails(setOf(SocialSourceIssue.FileUnavailable, SocialSourceIssue.LocalStorage), 3, 1),
                saved.socialImportDetails())
            assertFalse(saved.error.contains("private fixture path"))
            assertTrue(saved.presentImportIssue()?.summary?.startsWith("Сохранено вложений: 1 из 3.") == true)
            val photo = saved.content.single()
            assertFalse(import("messages-mixed.json", false))
            saved = checkNotNull(store.find(id))
            assertEquals(SocialImportDetails(setOf(SocialSourceIssue.FileUnavailable), 3, 2), saved.socialImportDetails())
            assertEquals(listOf(photo.text("id"), "720.mp4"), saved.orderedSocialMedia)
            assertEquals(max, saved.url)
        }
    }

    @Test fun malformedVkAttachmentSlotsStillCountAsMissing() {
        val response = fixture("$vkPath/wall.getById-expanded.json")
        val items = response.getJSONObject("response").getJSONArray("items")
        items.getJSONObject(1).put("attachments", JSONArray().put(JSONObject().put("type", "photo")).put(19))
        val page = checkNotNull(vkApiPage(response, vk, "-23946501_9796"))
        assertEquals(2, page.socialExpectedAttachments)
        assertEquals(setOf(SocialSourceIssue.FileUnavailable), page.socialIssues)
        assertEquals(listOf("PARAGRAPH"), page.blocks.objects().map { it.text("kind") })
    }

    @Test fun officialVkCountsRepeatedSlotsWithOneLocalFile() = runBlocking {
        LibraryStore(ApplicationProvider.getApplicationContext<Context>()).use { store ->
            val id = store.saveUrl(vk)
            val entry = importEntry(store, id)
            val response = fixture("$vkPath/wall.getById-expanded.json")
            val post = response.getJSONObject("response").getJSONArray("items").getJSONObject(1)
            val photo = post.getJSONArray("attachments").getJSONObject(0)
            post.put("attachments", JSONArray().put(photo).put(photo))
            assertFalse(importSocialPublicationFromSources(store, entry, entry.importRevision, "fixture-api-value",
                readApi = { _, _ -> response },
                readPublic = { _, _ -> error("Complete API result") },
                downloadVideo = { error("No video in response") },
                downloadImage = { address, role -> storedImage(store, address, role) }))
            val saved = checkNotNull(store.find(id))
            assertEquals("READY", saved.state)
            assertEquals(SocialImportDetails(emptySet(), 2, 2), saved.socialImportDetails())
            assertEquals(1, saved.content.size)
            assertEquals(2, saved.readerBlocks.count { it.text("attachmentId") == saved.content.single().text("id") })
        }
    }

    @Test fun retriesKeepTheSameLinkAndStoreVkPhotosAsCarouselContent() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        LibraryStore(context).use { store ->
            val id = store.saveUrl(vk)
            assertEquals(id, store.saveUrl("https://m.vk.ru/wall-23946501_9796?ref=mobile"))
            val entry = checkNotNull(store.find(id))
            val next = "https://sun1-1.userapi.com/next.png"
            val page = extractPage("""<div id="post-23946501_9796"><div class="wall_post_text">Два фото</div>
                <div class="wall_album"><img src="$png"><img src="$next"></div></div>""", vk)
            applyImportedPage(store, entry, byteArrayOf(), "application/json", vk, extracted = page) { address, role ->
                storedImage(store, address, role)
            }
            val saved = checkNotNull(store.find(id))
            assertEquals("READY", saved.state)
            assertEquals("Карусель", saved.format)
            assertEquals(listOf("content.png", "next.png"), saved.orderedSocialMedia)
            assertEquals(vk, saved.url)
        }
    }
}
