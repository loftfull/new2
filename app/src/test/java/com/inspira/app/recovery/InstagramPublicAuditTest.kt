package com.inspira.app.recovery

import android.content.Context
import android.graphics.BitmapFactory
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Opt-in audit of saved public responses and their actual media. The input directory stays outside Git. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class InstagramPublicAuditTest {
    @Test fun saveReadEditAndReopenThirtyPublicLinks() = runBlocking {
        val input = System.getenv("KH_INSTAGRAM_AUDIT_DIR")?.let(::File)
        assumeTrue(input?.resolve("requests.json")?.isFile == true)
        val root = checkNotNull(input)
        val requestRows = JSONArray(root.resolve("requests.json").readText()).objects()
        assertEquals(30, requestRows.size)
        val context = ApplicationProvider.getApplicationContext<Context>()
        if (System.getenv("KH_INSTAGRAM_TOPIC_AUDIT") == "1") {
            topicCatalogPreferences(context, "").edit().putStringSet("named-topics",
                TopicCoverPreset.entries.mapTo(mutableSetOf()) { it.label }).commit()
        }
        val reports = JSONArray()
        val failures = mutableListOf<String>()
        LibraryStore(context).use { store ->
            for (row in requestRows) {
                val index = row.getInt("index")
                val url = row.getString("url")
                val canonical = row.getString("canonical")
                val folder = root.resolve("%02d".format(index))
                val created = mutableSetOf<File>()
                val downloads = linkedMapOf<String, JSONObject>()
                val rejected = linkedMapOf<String, String>()
                val result = JSONObject().put("index", index).put("url", url.substringBefore('?'))
                try {
                    val id = store.saveUrl(url)
                    val identity = instagramPostIdentity(url)
                    val savedBefore = checkNotNull(store.find(id))
                    if (identity == null) {
                        assertTrue(saveUnsupportedInstagramLink(store, savedBefore))
                        assertFalse(canAssociateSharedMedia(url))
                        assertEquals(url, savedBefore.url)
                        assertEquals("PARTIAL", store.find(id)?.state)
                        assertEquals(INSTAGRAM_LINK_ONLY, store.find(id)?.error)
                        result.put("outcome", "LINK_ONLY_UNSUPPORTED").put("verified", true)
                        continue
                    }
                    fun publicEmbed(name: String): InstagramPublicMedia? = folder.resolve("$name.html")
                        .takeIf(File::isFile)?.let {
                            val suffix = if (name == "captioned") "embed/captioned/" else "embed/"
                            instagramEmbedMedia(it.readText(), canonical + suffix, url)
                        }
                    val plain = publicEmbed("embed")
                    val captioned = publicEmbed("captioned")
                    val alternate = if (identity.first == "p") folder.resolve("reel-embed.html")
                        .takeIf(File::isFile)?.let {
                            val reel = "https://www.instagram.com/reel/${identity.second}/embed/"
                            instagramEmbedMedia(it.readText(), reel, url)?.takeIf { it.kind == "VIDEO" || it.restricted }
                        } else null
                    val raw = folder.resolve("page.html").takeIf(File::isFile)?.readBytes() ?: byteArrayOf()
                    val response = row.optJSONObject("page")
                    val resolved = response?.text("resolved").orEmpty().ifBlank { canonical }
                    val mime = response?.text("type").orEmpty().ifBlank { "text/html" }
                    val extracted = extractPageBytes(raw, mime, resolved, url)
                    val source = listOfNotNull(plain, captioned, alternate).maxByOrNull { it.assets.size }
                    result.put("sourceKind", extracted.instagramKind.ifBlank { source?.kind.orEmpty() })
                        .put("expected", maxOf(extracted.instagramExpectedAssets, source?.count ?: 0))
                        .put("exposed", maxOf(extracted.blocks.length(), source?.assets?.size ?: 0))
                    fun media(address: String, kind: String, role: String): JSONObject {
                        downloads[address]?.let { return JSONObject(it.toString()).put("role", role) }
                        rejected[address]?.let { throw IOException(it) }
                        val temp = File.createTempFile("instagram-audit-", ".bin")
                        try {
                            val limit = if (kind == "VIDEO") VIDEO_LIMIT else 8L * 1024 * 1024
                            val process = ProcessBuilder("python3", root.resolve("fetch_media.py").path,
                                address, temp.path, limit.toString(), kind).redirectErrorStream(true).start()
                            if (!process.waitFor(45, TimeUnit.SECONDS)) {
                                process.destroyForcibly()
                                throw IOException("Timeout")
                            }
                            val output = process.inputStream.bufferedReader().use { it.readText().trim() }
                            if (process.exitValue() != 0) {
                                rejected[address] = output.take(50)
                                throw IOException(output.take(50))
                            }
                            val meta = JSONObject(output)
                            val width: Int
                            val height: Int
                            if (kind == "IMAGE") {
                                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                                BitmapFactory.decodeFile(temp.path, bounds)
                                width = bounds.outWidth
                                height = bounds.outHeight
                            } else {
                                width = meta.getInt("w")
                                height = meta.getInt("h")
                            }
                            require(width > 0 && height > 0) { "Unreadable dimensions" }
                            val digest = hash(temp)
                            val target = store.mediaRoot.resolve(digest)
                            if (!target.exists()) {
                                temp.copyTo(target)
                                created.add(target)
                            }
                            val asset = JSONObject().put("id", UUID.randomUUID().toString()).put("sha256", digest)
                                .put("fileName", "$digest.bin").put("originUrl", address).put("role", role)
                                .put("byteSize", temp.length()).put("width", width).put("height", height)
                                .put("mimeType", meta.getString("mime"))
                            if (kind == "VIDEO") asset.put("durationMs", meta.getLong("ms"))
                            downloads[address] = asset
                            return asset
                        } finally {
                            temp.delete()
                        }
                    }
                    applyImportedPage(store, savedBefore, raw, mime, resolved,
                        downloadVideo = { media(it, "VIDEO", "CONTENT") },
                        getInstagramEmbed = { plain }, getCaptionedEmbed = { captioned }, getAlternateVideoEmbed = { alternate }) { address, role ->
                        media(address, "IMAGE", role)
                    }
                    val saved = checkNotNull(store.find(id))
                    val original = saved.readerBody
                    val poster = saved.localCover(store)
                    val gallery = galleryAssets(saved, null)
                    result.put("outcome", saved.state).put("format", saved.format)
                        .put("topic", saved.topic)
                        .put("images", saved.content.count { it.text("mimeType").startsWith("image/") })
                        .put("videos", saved.content.count { it.text("mimeType").startsWith("video/") })
                        .put("poster", poster != null).put("posterWidth", poster?.optInt("width"))
                        .put("posterHeight", poster?.optInt("height")).put("captionChars", original.length)
                        .put("gallery", JSONArray(gallery.map { asset -> JSONObject()
                            .put("kind", asset.text("mimeType").substringBefore('/'))
                            .put("width", asset.optInt("width")).put("height", asset.optInt("height"))
                            .put("durationMs", asset.optLong("durationMs")) }))
                        .put("cdnErrors", JSONObject(rejected.values.groupingBy { it }.eachCount()))
                        .put("error", saved.error)
                    assertEquals(url, saved.url)
                    assertTrue(saved.readerTitle.isNotBlank())
                    assertTrue(saved.state in setOf("READY", "PARTIAL"))
                    if (saved.state == "READY") assertTrue(saved.content.isNotEmpty())
                    assertTrue(gallery.all { store.localFile(it)?.length()?.let { bytes -> bytes > 0 } == true })
                    assertTrue(gallery.filter { it.text("mimeType").startsWith("video/") }.all {
                        it.optLong("durationMs") > 0 && store.usableVideoFile(it, verifySha256 = true) != null
                    })
                    if (source?.kind == "CAROUSEL" && saved.state == "READY" && source.count == source.assets.size) {
                        assertEquals(source.assets.map { if (it.kind == "VIDEO") "video" else "image" },
                            gallery.map { it.text("mimeType").substringBefore('/') })
                    }
                    store.updateMaterialMetadata(id, "Проверка заголовка $index", null)
                    store.setReaderBody(id, "Редакция $index\n\nВторой абзац")
                    assertEquals("Проверка заголовка $index", store.find(id)?.readerTitle)
                    assertEquals("Редакция $index\n\nВторой абзац", store.find(id)?.readerBody)
                    store.setReaderBody(id, null)
                    assertEquals(original, store.find(id)?.readerBody)
                    assertEquals(id, store.saveUrl(canonical))
                    result.put("verified", true)
                } catch (failure: Exception) {
                    failures.add("$index: ${failure.javaClass.simpleName}")
                    result.put("failure", failure.javaClass.simpleName)
                } catch (failure: AssertionError) {
                    failures.add("$index: ${failure.message}")
                    result.put("failure", failure.message)
                } finally {
                    created.forEach { it.delete() }
                    reports.put(result)
                    root.resolve("result.json").writeText(reports.toString(2))
                }
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }
}
