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
        val placementAudit = System.getenv("KH_INSTAGRAM_PLACEMENT_AUDIT") == "1"
        if (placementAudit) {
            assertEquals(30, requestRows.map { requireNotNull(instagramPostIdentity(it.getString("url"))).second }.toSet().size)
        }
        val plan = if (placementAudit) JSONArray(root.resolve("../placement-plan.json").readText()).objects() else emptyList()
        if (placementAudit) assertEquals(requestRows.map { it.getString("url") }, plan.map { it.getString("url") })
        val context = ApplicationProvider.getApplicationContext<Context>()
        if (System.getenv("KH_INSTAGRAM_TOPIC_AUDIT") == "1") {
            topicCatalogPreferences(context, "").edit().putStringSet("named-topics",
                TopicCoverPreset.entries.mapTo(mutableSetOf()) { it.label }).commit()
        }
        val reports = JSONArray()
        val failures = mutableListOf<String>()
        LibraryStore(context).use { store ->
            val collections = plan.mapNotNull { it.text("collection").takeIf(String::isNotBlank) }.distinct()
                .associateWith { store.createCollection(it) }
            val existingNote = if (placementAudit) {
                store.createNoteFolder("Проверка Instagram")
                store.saveSharedContent("Тест ссылок Instagram", JSONArray(), saveInNotes = true, configureNote = {
                    it.applyNoteOrganization("Проверка Instagram", pinned = true, kind = NoteView.Instructions)
                })
            } else null
            val expectedIds = mutableListOf<String>()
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
                    val assignment = plan.getOrNull(index - 1)
                    val destination = assignment?.let { CaptureDestination.valueOf(it.getString("destination")) }
                    val topic = assignment?.text("topic")?.takeIf(String::isNotBlank)
                    val section = assignment?.text("section")?.takeIf(String::isNotBlank)
                    val noteId = existingNote.takeIf { assignment?.optBoolean("existing") == true }
                    val collectionName = assignment?.text("collection").orEmpty()
                    val collectionId = collections[collectionName]
                    val id = if (destination == null) store.saveUrl(url) else store.saveLinks(
                        listOf(url), topic = topic, topicSection = section, collectionId = collectionId,
                        importEdits = ImportEdits(capturePlacement = CapturePlacement(topic != null,
                            destination == CaptureDestination.Notes, noteId))
                    ).single()
                    expectedIds += id
                    if (destination != null) result.put("destination", destination.label)
                    fun verifyPlacement(entry: LibraryEntry) {
                        if (destination == null) return
                        val members = store.collectionsFor(id)
                        val noteLinks = store.entries.value.filter { id in it.noteMaterialIds }
                        val visible = catalogCaptureEntries(store.entries.value, store.collections.value, emptySet()).any { it.id == id }
                        assertEquals(topic != null, visible)
                        assertEquals(topic == null, entry.captureOutsideLibrary)
                        when (destination) {
                            CaptureDestination.Library -> {
                                assertEquals(topic, entry.topic)
                                assertEquals(section, entry.topicSection)
                                assertTrue(members.isEmpty() && noteLinks.isEmpty())
                                result.put("location", "$topic / $section")
                            }
                            CaptureDestination.Collections -> {
                                assertEquals(setOf(collectionId), members)
                                assertTrue(noteLinks.isEmpty())
                                result.put("location", collectionName)
                            }
                            CaptureDestination.Notes -> {
                                val linkedNote = noteLinks.single()
                                assertTrue(linkedNote.savedInNotes && linkedNote.attachments.isEmpty() && members.isEmpty())
                                if (noteId != null) {
                                    assertEquals(noteId, linkedNote.id)
                                    assertTrue(linkedNote.notePinned && linkedNote.noteFolder == "Проверка Instagram")
                                } else assertEquals(listOf(id), linkedNote.noteMaterialIds)
                                result.put("noteIntent", assignment?.text("note").orEmpty())
                                result.put("location", if (noteId == null) "Новая заметка" else "Проверка Instagram / существующая")
                            }
                        }
                        result.put("placement", "PASS")
                    }
                    val identity = instagramPostIdentity(url)
                    val savedBefore = checkNotNull(store.find(id))
                    verifyPlacement(savedBefore)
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
                    val preview = buildImportPreview(url, extracted, captioned ?: plain)
                    val caption = preview?.originalCaption.orEmpty().ifBlank { preview?.description.orEmpty() }
                    val predictedTopic = InstagramTopicEvidence.match(listOf(caption), emptyList(), store.instagramTopics())?.topic
                    val evidence = listOf(preview?.title.orEmpty(), caption).filter(String::isNotBlank).distinct().joinToString("\n")
                    val predicted = if (placementAudit) suggestCaptureDestination(evidence, emptyList(),
                        topic = predictedTopic, collections = store.collections.value) else null
                    val personalized = if (assignment?.text("note").orEmpty().isNotBlank()) suggestCaptureDestination(
                        evidence, emptyList(), userText = "Заметка для себя: ${assignment?.text("note")}", topic = predictedTopic
                    ) else null
                    result.put("outcome", saved.state).put("format", saved.format)
                        .put("topic", saved.topic)
                        .put("suggestedDestination", if (placementAudit) predicted?.destination?.label ?: "Без предложения" else null)
                        .put("suggestedCollection", store.collections.value.firstOrNull { it.id == predicted?.collectionId }?.name)
                        .put("suggestedTopic", predictedTopic)
                        .put("suggestedWithNoteIntent", personalized?.destination?.label)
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
                    verifyPlacement(saved)
                    if (placementAudit) store.edit(id, requirePresent = true) {
                        it.put("title", "Проверка заголовка $index").put("recoveryTitleOrigin", "user")
                    } else store.updateMaterialMetadata(id, "Проверка заголовка $index", null)
                    store.setReaderBody(id, "Редакция $index\n\nВторой абзац")
                    assertEquals("Проверка заголовка $index", store.find(id)?.readerTitle)
                    assertEquals("Редакция $index\n\nВторой абзац", store.find(id)?.readerBody)
                    store.setReaderBody(id, null)
                    assertEquals(original, store.find(id)?.readerBody)
                    assertEquals(id, store.saveUrl(canonical))
                    verifyPlacement(checkNotNull(store.find(id)))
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
            if (placementAudit) {
                assertEquals(30, expectedIds.toSet().size)
                assertEquals(30, store.entries.value.count { instagramPostIdentity(it.url) != null })
                assertEquals(10, collections.values.sumOf { store.memberIds(it).size })
                assertEquals(5, store.find(checkNotNull(existingNote))?.noteMaterialIds?.size)
                assertEquals(6, store.entries.value.count { it.savedInNotes })
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }
}
