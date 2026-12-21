package com.inspira.app.recovery

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SocialPublicationTest {
    private val vk = "https://vk.com/wall-23946501_9796"
    private val max = "https://max.ru/c/-78461781216518/AaJo8FyrBfg"
    private val png = "https://sun1-1.userapi.com/content.png"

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

    @Test fun retriesKeepTheSameLinkAndStoreVkPhotosAsCarouselContent() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        LibraryStore(context).use { store ->
            val id = store.saveUrl(vk)
            assertEquals(id, store.saveUrl("https://m.vk.ru/wall-23946501_9796?ref=mobile"))
            val entry = checkNotNull(store.find(id))
            val next = "https://sun1-1.userapi.com/next.png"
            val page = extractPage("""<div id="post-23946501_9796"><div class="wall_post_text">Два фото</div>
                <div class="wall_album"><img src="$png"><img src="$next"></div></div>""", vk)
            fun returnFixture(address: String, role: String) = JSONObject()
                .put("id", address.substringAfterLast('/')).put("sha256", address)
                .put("originUrl", address).put("role", role).put("mimeType", "image/png")
            applyImportedPage(store, entry, byteArrayOf(), "application/json", vk, extracted = page, download = ::returnFixture)
            val saved = checkNotNull(store.find(id))
            assertEquals("READY", saved.state)
            assertEquals("Карусель", saved.format)
            assertEquals(listOf("content.png", "next.png"), saved.orderedSocialMedia)
            assertEquals(vk, saved.url)
        }
    }
}
