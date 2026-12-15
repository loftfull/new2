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
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class XPublicationTest {
    @Test fun shareLinksIdentifyTheSamePostAndWidgetTokenMatchesBrowser() {
        val id = "1577855540407197696"
        val link = "https://x.com/oshtru/status/$id?s=46&t=tracking"
        val oldLink = "https://mobile.twitter.com/oshtru/status/$id/video/1?ref_src=share"
        assertEquals(listOf(link), importLinksFromText("Посмотрите в X\n$link"))
        assertEquals(xCanonicalPost(id), canonicalUrl(link))
        assertEquals(canonicalUrl(link), canonicalUrl(oldLink))
        assertEquals(id, xPostId("https://x.com/i/web/status/$id"))
        assertEquals("X", catalogSourceKey(oldLink))
        assertNull(xPostId("https://x.com.example.org/oshtru/status/$id"))
        assertNull(xPostId("https://x.com/oshtru"))
        assertEquals("3toz99oivuy", xWidgetToken(id))
        assertEquals("6dq1a2xwd93", xWidgetToken("20"))
        assertEquals("3uddbjdnzb2", xWidgetToken("1585619322239561728"))
    }

    @Test fun widgetAndOembedValidateIdentityAndOnlyUsePostMedia() {
        val result = checkNotNull(parseXWidget(JSONObject(mixed), "123"))
        assertNull(parseXWidget(JSONObject(mixed), "124"))
        assertEquals("Пример & X https://example.org", result.readable)
        assertEquals("Имя", result.author)
        assertEquals(listOf("PARAGRAPH", "VIDEO", "IMAGE", "LINK"), result.blocks.objects().map { it.text("kind") })
        val video = result.blocks.getJSONObject(1)
        assertEquals("https://video.twimg.com/post/hd.mp4", video.text("embedOriginUrl"))
        assertEquals(listOf("https://video.twimg.com/post/sd.mp4"), video.getJSONArray("alternateVideoUrls").strings())
        assertEquals("Описание фото", result.blocks.getJSONObject(2).text("caption"))
        assertEquals("https://example.org", result.blocks.getJSONObject(0).getJSONArray("runs").getJSONObject(1).text("href"))
        val embed = JSONObject().put("author_name", "Имя").put("html",
            """<blockquote class="twitter-tweet"><p>Первая строка<br>Вторая <a href="http://t.co/pic">pic.twitter.com/pic</a></p>
                — Имя (@user) <a href="https://twitter.com/user/status/123?ref_src=twsrc">April 3, 2024</a></blockquote>
                <script src="https://platform.twitter.com/widgets.js"></script>""")
        val fallback = checkNotNull(parseXEmbed(embed, "123"))
        assertNull(parseXEmbed(embed, "124"))
        assertEquals("Первая строка\nВторая", fallback.readable)
        assertEquals("2024-04-03", fallback.publishedAt)
        assertEquals(1, fallback.xExpectedAssets)
        assertEquals(listOf("PARAGRAPH"), fallback.blocks.objects().map { it.text("kind") })
    }

    @Test fun retryReusesLegacyRecordAndSavesTextAndOrderedFilesOffline() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        LibraryStore(context).use { store ->
            val originalUrl = "https://twitter.com/user/status/123/photo/1"
            val id = store.saveUrl(originalUrl)
            store.writableDatabase.execSQL("UPDATE materials SET url=? WHERE id=?", arrayOf(originalUrl, id))
            store.edit(id) { it.put("note", "Заметка владельца").put("state", "PARTIAL") }
            val alias = "https://x.com/user/status/123?s=46"
            assertEquals(listOf(id), store.saveLinks(listOf(alias), retryIncomplete = true))
            val entry = checkNotNull(store.find(id))
            val page = checkNotNull(parseXWidget(JSONObject(mixed), "123"))
            fun local(url: String, mime: String, role: String): JSONObject {
                val temp = File.createTempFile("x-post", ".fixture", store.mediaRoot)
                temp.writeText(url)
                val digest = hash(temp)
                val file = store.mediaRoot.resolve(digest)
                check(temp.renameTo(file))
                return JSONObject().put("id", if (mime.startsWith("video/")) "video" else if (role == "CONTENT") "photo" else "cover")
                    .put("sha256", digest).put("byteSize", file.length()).put("mimeType", mime).put("role", role).put("originUrl", url)
            }
            applyImportedPage(store, entry, mixed.toByteArray(), "application/json", page.resolved,
                extracted = page, downloadVideo = { address ->
                    if (address.endsWith("/hd.mp4")) throw java.io.IOException("Highest quality unavailable")
                    local(address, "video/mp4", "CONTENT")
                }) { url, role -> local(url, "image/jpeg", role) }
            val saved = checkNotNull(store.find(id))
            assertEquals("READY", saved.state)
            assertEquals("Заметка владельца", saved.note)
            assertEquals("Карусель", saved.format)
            assertEquals("Пример & X https://example.org", saved.readerBody)
            assertEquals(listOf("video", "photo"), galleryAssets(saved, null).map { it.text("id") })
            assertTrue(saved.content.all { store.localFile(it)?.length()?.let { size -> size > 0 } == true })
            assertTrue(saved.content.first { it.text("id") == "video" }.text("originUrl").endsWith("/sd.mp4"))
        }
    }

    @Test fun offlineRetryChecksStoredBytesEvenWhenPreviousXImportWasComplete() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        LibraryStore(context).use { store ->
            val url = "https://x.com/user/status/123"
            val id = store.saveUrl(url)
            suspend fun retryImport(offline: Boolean) = applyImportedPage(store, checkNotNull(store.find(id)),
                mixed.toByteArray(), "application/json", url, extracted = checkNotNull(parseXWidget(JSONObject(mixed), "123")),
                downloadVideo = { address ->
                    if (offline) throw java.io.IOException()
                    asset(store, address, "video/mp4", "CONTENT")
                }) { address, role ->
                    if (offline) throw java.io.IOException()
                    asset(store, address, "image/jpeg", role)
                }
            assertFalse(retryImport(false))
            assertFalse(retryImport(true))
            assertEquals("READY", store.find(id)?.state)
            val video = checkNotNull(store.find(id)).content.first { it.text("mimeType") == "video/mp4" }
            val file = checkNotNull(store.localFile(video))
            file.writeBytes(ByteArray(file.length().toInt()))

            assertTrue(retryImport(true))
            val partial = checkNotNull(store.find(id))
            assertEquals("PARTIAL", partial.state)
            assertFalse(checkNotNull(partial.web).getBoolean("xImportComplete"))
            assertEquals("X: сохранено вложений 1 из 2.", partial.error)
            assertEquals("Пример & X https://example.org", partial.readerBody)
            assertFalse(retryImport(false))
            assertEquals("READY", store.find(id)?.state)
        }
    }

    private fun asset(store: LibraryStore, address: String, mime: String, role: String): JSONObject {
        val temp = File.createTempFile("x-retry", ".fixture", store.mediaRoot).apply { writeText(address) }
        val local = installVerifiedMediaDownload(temp, store.mediaRoot)
        temp.delete()
        return JSONObject().put("id", local.name).put("sha256", local.name).put("byteSize", local.length())
            .put("mimeType", mime).put("role", role).put("originUrl", address)
    }

    @Test fun oembedKeepsKnownMediaPostsPartialAndTextOnlyPostsReady() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        LibraryStore(context).use { store ->
            for ((id, marker) in listOf("123" to " <a href='https://t.co/a'>pic.x.com/a</a>", "124" to "")) {
                val url = "https://x.com/user/status/$id"
                val material = store.saveUrl(url)
                val raw = JSONObject().put("author_name", "Имя").put("html",
                    "<blockquote class='twitter-tweet'><p>Полезная заметка$marker</p><a href='$url'>April 3, 2024</a></blockquote>")
                val page = checkNotNull(parseXEmbed(raw, id))
                applyImportedPage(store, checkNotNull(store.find(material)), raw.toString().toByteArray(), "application/json", url,
                    extracted = page) { _, _ -> error("oEmbed cannot provide local images") }
                val entry = checkNotNull(store.find(material))
                assertEquals("Полезная заметка", entry.readerBody)
                assertEquals("Текст", entry.format)
                assertEquals(if (marker.isNotEmpty()) "PARTIAL" else "READY", entry.state)
            }
        }
    }

    @Test fun replaysRealXWidgetResponsesAndDownloadedMedia() = runBlocking {
        val capture = System.getenv("KNOWLEDGE_HUB_X_CAPTURES")
        org.junit.Assume.assumeNotNull(capture)
        val folder = File(checkNotNull(capture))
        val downloaded = folder.resolve("assets.tsv").readLines().associate {
            val (file, url) = it.split('\t')
            url to folder.resolve(file)
        }
        val context = ApplicationProvider.getApplicationContext<Context>()
        LibraryStore(context).use { store ->
            for ((id, expected) in listOf("20" to emptyList(), "1585619322239561728" to List(3) { "image/jpeg" },
                "1577855540407197696" to listOf("image/jpeg", "video/mp4"))) {
                val bytes = folder.resolve("$id.synd").readBytes()
                val page = checkNotNull(parseXWidget(JSONObject(bytes.toString(Charsets.UTF_8)), id))
                val material = store.saveUrl("${page.resolved}?s=46")
                var next = 0
                fun save(local: File, mime: String, url: String, role: String): JSONObject {
                    val digest = hash(local)
                    local.copyTo(store.mediaRoot.resolve(digest), overwrite = true)
                    return JSONObject().put("id", "fixture-${next++}").put("sha256", digest).put("byteSize", local.length())
                        .put("mimeType", mime).put("role", role).put("originUrl", url)
                }
                applyImportedPage(store, checkNotNull(store.find(material)), bytes, "application/json", page.resolved,
                    extracted = page, downloadVideo = { url -> save(downloaded.getValue(url), "video/mp4", url, "CONTENT") }
                ) { url, role -> save(downloaded.getValue(url), "image/jpeg", url, role) }
                val saved = checkNotNull(store.find(material))
                assertEquals("READY", saved.state)
                assertTrue(saved.readerBody.isNotBlank())
                assertEquals(expected, galleryAssets(saved, null).map { it.text("mimeType") })
                assertTrue(saved.content.all { hash(checkNotNull(store.localFile(it))) == it.text("sha256") })
            }
        }
    }

    private val mixed = """
        {
          "id_str":"123", "text":"Пример &amp; X https://t.co/link https://t.co/media",
          "user":{"name":"Имя","screen_name":"user"},
          "created_at":"2024-04-03T10:30:00Z",
          "entities":{"media":[{"url":"https://t.co/media"}],"urls":[{"url":"https://t.co/link","expanded_url":"https://example.org"}]},
          "mediaDetails":[
             {"type":"video","media_url_https":"https://pbs.twimg.com/thumb.jpg","video_info":{"variants":[
                {"content_type":"video/mp4","bitrate":200,"url":"https://video.twimg.com/post/sd.mp4"},
                {"content_type":"video/mp4","bitrate":500,"url":"https://video.twimg.com/post/hd.mp4"},
                {"content_type":"video/mp4","bitrate":900,"url":"https://video.twimg.com.evil.example/post/bad.mp4"},
                {"content_type":"application/x-mpegURL","url":"https://video.twimg.com/post/live.m3u8"}]}},
             {"type":"photo","media_url_https":"https://pbs.twimg.com/media/post.jpg","ext_alt_text":"Описание фото"}
          ],
          "quoted_tweet":{"id_str":"456","mediaDetails":[{"type":"photo","media_url_https":"https://pbs.twimg.com/media/quoted.jpg"}]}
        }
    """.trimIndent()
}
