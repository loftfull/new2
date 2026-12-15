package com.inspira.app.recovery

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.json.JSONArray
import org.json.JSONObject
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AutomaticOrganizationTest {
    private lateinit var store: LibraryStore
    private val reel = "https://www.instagram.com/reel/FollowupExample/"

    @Before fun setUp() { store = LibraryStore(ApplicationProvider.getApplicationContext()) }
    @After fun tearDown() = store.close()

    @Test fun lateCaptionOrganizesExistingReelAndIsSearchable() {
        val id = store.saveUrl(reel)
        assertEquals(id, store.saveLinks(listOf(reel), sharedText = "Промпты для ChatGPT и DeepSeek #Промпты\n$reel").single())
        assertEquals("Нейросети", store.find(id)?.topic)
        assertTrue(store.find(id)!!.tags.containsAll(listOf("Instagram", "Reels", "ChatGPT", "DeepSeek", "Промпты")))
        assertEquals(setOf(id), store.search("DeepSeek"))
    }

    @Test fun classifiesFromArticleLeadEvenWithoutMetadata() = runBlocking {
        val url = "https://example.org/article/47"
        val id = store.saveUrl(url)
        val html = "<article><p>Подборка промптов для ChatGPT и DeepSeek.</p><p>Нейросети помогают оформить резюме.</p></article>"
        applyImportedPage(store, store.find(id)!!, html.toByteArray(), "text/html", url) { _, _ -> error("Unexpected file") }
        assertEquals("Нейросети", store.find(id)?.topic)
    }

    @Test fun manualOrganizationSurvivesRichCaptionAndIntentionalOldTagRemoval() {
        val id = store.saveLinks(listOf(reel), topic = "Без темы").single()
        store.setMaterialTags(id, emptyList())
        store.saveLinks(listOf(reel), sharedText = "ChatGPT и DeepSeek #Промпты\n$reel")
        assertEquals("Без темы", store.find(id)?.topic)
        assertEquals(emptyList<String>(), store.find(id)?.tags)
    }

    @Test fun prominentRealEstateEvidenceWinsOverIncidentalChatGpt() {
        assertEquals("Недвижимость", organizeLink("https://example.org/47",
            title = "Новостройки и рынок недвижимости", description = "Для подсчёта применили ChatGPT.").topic)
        assertNull(organizeLink("https://example.org/48", description = "Это просто бизнесмен.").topic)
    }

    @Test fun sharedTextAndAlbumUseTheSameOfflineOrganizer() {
        val text = "Подборка промптов для ChatGPT\n\nСравни ответы моделей. #Промпты"
        val collection = store.createCollection("Практика")
        val note = store.saveSharedContent(text, JSONArray(), collectionId = collection)
        val album = store.saveSharedContent(text, JSONArray((1..2).map {
            JSONObject().put("id", "slide-$it").put("role", "CONTENT").put("mimeType", "image/png")
        }), newCollectionName = "Практика")

        assertEquals("Текст", store.find(note)?.format)
        assertEquals("Карусель", store.find(album)?.format)
        for (id in listOf(note, album)) {
            assertEquals(text, store.find(id)?.readerBody)
            assertEquals("Нейросети", store.find(id)?.topic)
            assertEquals("READY", store.find(id)?.state)
        }
        assertEquals(setOf(note, album), store.memberIds(collection))
        assertEquals(setOf(note, album), store.search("Промпты"))
        val short = "Короткая заметка из Telegram"
        val shortNote = store.saveSharedContent(short, JSONArray())
        assertEquals(short, store.find(shortNote)?.readerBody)
    }

    @Test fun weakRetryDoesNotChangeExistingTopicOrDropTheCaptionTags() = runBlocking {
        val id = store.saveLinks(listOf(reel), sharedText = "ChatGPT и DeepSeek #Практика\n$reel").single()
        applyImportedPage(store, store.find(id)!!,
            "<meta property=\"og:title\" content=\"Новости кино\">".toByteArray(), "text/html", reel) { _, _ -> error("Unexpected file") }
        assertEquals("Нейросети", store.find(id)?.topic)
        assertTrue("Практика" in store.find(id)!!.tags)
    }

    @Test fun telegramEmbedUsesOnlyRecognizedPublicMessageLinks() {
        assertEquals("https://t.me/public_channel/97?embed=1",
            publicTelegramEmbedUrl("https://telegram.me/s/public_channel/97?single"))
        assertNull(publicTelegramEmbedUrl("https://t.me/c/123456/97"))
        assertNull(publicTelegramEmbedUrl("https://t.me/SaveAsBot"))
        assertNull(publicTelegramEmbedUrl("https://t.me/addstickers/97/12"))
        assertNull(publicTelegramEmbedUrl("https://other.example/t.me/public_channel/97"))
    }

    @Test fun publicTelegramAlbumKeepsCaptionAndMixedMediaOrder() = runBlocking {
        val url = "https://t.me/public_channel/97"
        val resolved = checkNotNull(publicTelegramEmbedUrl(url))
        val id = store.saveUrl(url)
        val html = """<meta property="og:image" content="https://cdn.example/first.jpg">
            <div class="tgme_widget_message" data-post="public_channel/97">
            <div class="tgme_widget_message_text">Промпты для ChatGPT и DeepSeek #Промпты</div>
            <div class="tgme_widget_message_grouped_media">
            <a class="tgme_widget_message_photo_wrap" style="background-image:url('https://cdn.example/first.jpg')"></a>
            <div class="tgme_widget_message_video_thumb" style="background-image:url('https://cdn.example/thumb.jpg')"></div>
            <video src="https://cdn.example/clip.mp4"></video>
            <a class="tgme_widget_message_photo_wrap" style="background-image:url('https://cdn.example/last.jpg')"></a>
            </div></div>""".trimIndent()
        fun file(origin: String, mime: String, role: String): JSONObject {
            val temp = store.mediaRoot.resolve("test-telegram-file").apply { writeText(origin) }
            val sha = hash(temp)
            val target = store.mediaRoot.resolve(sha)
            if (target.exists()) temp.delete() else check(temp.renameTo(target))
            return JSONObject().put("id", sha).put("sha256", sha).put("originUrl", origin)
                .put("mimeType", mime).put("role", role)
        }
        applyImportedPage(store, store.find(id)!!, html.toByteArray(), "text/html", resolved,
            downloadVideo = { file(it, "video/mp4", "CONTENT") }) { src, role -> file(src, "image/jpeg", role) }
        val saved = store.find(id)!!
        assertEquals("READY", saved.state)
        assertEquals("Нейросети", saved.topic)
        assertEquals("Карусель", saved.format)
        assertEquals("Промпты для ChatGPT и DeepSeek #Промпты", saved.readerBody)
        val blocks = saved.readerBlocks.filter { it.text("attachmentId").isNotBlank() }
        assertEquals(listOf("IMAGE", "VIDEO", "IMAGE"), blocks.map { it.text("kind") })
        assertEquals(blocks.map { it.text("attachmentId") }, galleryAssets(saved, null).map { it.text("id") })
        assertTrue(blocks.all { block -> saved.attachments.any { it.text("id") == block.text("attachmentId") && store.localFile(it) != null } })
        val shared = file("shared.png", "image/png", "CONTENT")
        store.attachFiles(id, listOf(shared))
        val gallery = galleryAssets(store.find(id)!!, shared.text("id"))
        assertEquals(blocks.map { it.text("attachmentId") } + shared.text("id"), gallery.map { it.text("id") })
    }
}
