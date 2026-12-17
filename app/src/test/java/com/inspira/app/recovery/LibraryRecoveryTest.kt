package com.inspira.app.recovery

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class LibraryRecoveryTest {
    @Test fun zipRestoresAliasPolicyAndSmartCollectionsTogether() {
        val id = store.saveSharedContent("Сценарий", JSONArray(), tags = listOf("prompt"))
        val collection = store.createCollection("Подсказки", rule = CollectionRule(tag = "Подсказка"))
        store.mergeTagsAsAliases(listOf("prompt"), "Подсказка")
        val zip = ByteArrayOutputStream().also(store::exportArchive).toByteArray()
        LibraryStore(app, projectId = java.util.UUID.randomUUID().toString()).use { target ->
            assertEquals(1, target.importPortableArchive(zip.inputStream()).tagAliasesImported)
            assertEquals(setOf(id), target.search("Подсказка"))
            assertEquals(setOf(id), target.collections.value.single { it.id == collection }.visibleMembers)
            assertEquals(listOf("prompt"), target.find(id)!!.tags)
            assertEquals(0, target.importPortableArchive(zip.inputStream()).tagAliasesImported)
            target.removeTagAliases("Подсказка")
            val error = runCatching { target.importPortableArchive(zip.inputStream()) }.exceptionOrNull()
            assertTrue(error is ArchiveMergeConflictException)
            assertEquals("tagPolicy", (error as ArchiveMergeConflictException).report.conflicts.single().kind)
            assertEquals(0, target.importPortableArchive(zip.inputStream(), keepLocalTagRules = true).tagAliasesImported)
            assertTrue(target.search("Подсказка").isEmpty())
        }
    }

    @Test fun zipTagPolicyRejectsInvalidRulesAndRollsBackOnInvalidCollectionMembership() {
        fun importDocument(policy: JSONObject, brokenLinks: Boolean) {
            val id = "archive-material"
            val document = JSONObject().put("format", "inspira-library").put("schemaVersion", 6)
                .put("entries", JSONArray().put(JSONObject().put("id", id).put("title", "Архив")
                    .put("attachments", JSONArray())))
                .put("recoveryTagAliases", policy)
            if (brokenLinks) document.put("recoveryMembers",
                JSONArray().put(JSONObject().put("collectionId", "missing").put("materialId", id)))
            store.importPortableArchive(archive("library.json", document.toString().toByteArray()).inputStream())
        }
        assertTrue(runCatching { importDocument(JSONObject().put("a","b").put("b","a"), false) }.isFailure)
        assertTrue(runCatching { importDocument(JSONObject().put("prompt","Подсказки"), true) }.isFailure)
        assertTrue(store.entries.value.isEmpty())
        assertTrue(store.tagAliases.value.rules.isEmpty())
        importDocument(JSONObject().put("prompt", "Промпты"), false)
        assertEquals("Промпты", store.tagAliases.value.canonical("prompt"))
    }

    @Test fun databaseMigrationKeepsAliasesAndReadsLegacyZipWithoutOverwritingThem() {
        val id = store.saveSharedContent("Сценарий", JSONArray(), tags = listOf("prompt"))
        val oldZip = ByteArrayOutputStream().also(store::exportArchive).toByteArray()
        store.writableDatabase.execSQL("DROP TABLE tag_policy")
        store.writableDatabase.version = 6
        store.close()
        app.getSharedPreferences("recovery-tag-aliases-", Context.MODE_PRIVATE).edit()
            .putString("rules", """{"prompt":"Промпты"}""").commit()
        store = LibraryStore(app)
        assertEquals(setOf(id), store.search("Промпты"))
        assertEquals(7, store.readableDatabase.version)
        store.importPortableArchive(oldZip.inputStream())
        assertEquals("Промпты", store.tagAliases.value.canonical("prompt"))
        store.removeTagAliases("Промпты")
        store.close()
        store = LibraryStore(app)
        assertTrue(store.search("Промпты").isEmpty())
    }

    @Test fun mergingIntoAnAliasKeepsItsExistingFamilyTogether() {
        val initial = TagAliases().merge(listOf("prompt", "промт"), "Промпты")
        val merged = initial.merge(listOf("Инструкции"), "prompt")
        assertEquals(listOf("prompt"), merged.display(listOf("промт", "Промпты", "Инструкции")))
        assertTrue(merged.unmerge("prompt").rules.isEmpty())
    }

    @Test fun tagAliasesAreReversibleAndSearchRequiresTheOtherQueryWords() {
        val first = store.saveSharedContent("Разбор сценариев", JSONArray(), tags = listOf("prompt"))
        val second = store.saveSharedContent("Еженедельный отчёт", JSONArray(), tags = listOf("Подсказки"))
        val smart = store.createCollection("Подборка", rule = CollectionRule(tag = "Подсказки"))
        val raw = store.find(first)!!.json.toString()
        store.mergeTagsAsAliases(listOf("prompt"), "Подсказки")
        assertEquals(listOf("Подсказки"), store.tagAliases.value.display(listOf("prompt")))
        assertEquals(setOf(first, second), store.collections.value.single { it.id == smart }.visibleMembers)
        assertEquals(setOf(first), store.search("Подсказки сценариев"))
        assertEquals(listOf(first), store.rankedSearch("Подсказки сценариев").map { it.entry.id })
        assertEquals(setOf(first, second), store.search("prompt"))
        assertEquals(raw, store.find(first)!!.json.toString())
        store.close()
        store = LibraryStore(app)
        store.refresh()
        assertEquals(listOf("Подсказки"), store.tagAliases.value.display(listOf("prompt")))
        store.removeTagAliases("Подсказки")
        assertEquals(setOf(first), store.search("prompt"))
        assertEquals(setOf(second), store.collections.value.single { it.id == smart }.visibleMembers)
        assertEquals(raw, store.find(first)!!.json.toString())
    }

    @Test fun librarianShowsLocalSuggestionsAndKeepsConcurrentManualClassification() {
        val id = store.saveSharedContent("Примеры промптов для ChatGPT", JSONArray(), topic = "Без темы", tags = listOf("Примеры"))
        assertEquals("Нейросети", store.find(id)?.librarianProposal()?.topic)
        assertEquals("Без темы", store.find(id)?.topic)
        store.setMaterialTopic(id, "Мои проекты")
        assertFalse(store.applyLibrarianTopic(id, "Нейросети"))
        assertEquals("Мои проекты", store.find(id)?.topic)
        val other = store.saveSharedContent("Гид по нейросетям", JSONArray(), topic = "Без темы", tags = listOf("Гид"))
        assertTrue(store.applyLibrarianTopic(other, "Нейросети"))
        assertEquals("Нейросети", store.find(other)?.topic)
        assertEquals(listOf("Гид"), store.find(other)?.tags)
    }
    @Test fun plainReadingFormatsTheCaptionWithoutRewritingTheSource() {
        val source = "aivor_pro on December 10, 2026:\n\"Бесплатная локальная диктовка\n\nШаг 1.\n- Скачайте приложение.\n- Выберите язык.\"."
        val formatted = readingParagraphs(source, cleanInstagramCaption = true)
        assertEquals("Бесплатная локальная диктовка", formatted.first().text)
        assertTrue(formatted.any { it.text == "- Выберите язык." })
        assertTrue(readingParagraphs(source, false).first().text.startsWith("aivor_pro"))
        val prose = (1..18).joinToString(" ") { "Следующее предложение содержит описание шага $it." }
        val chunks = readingParagraphs(prose, false)
        assertTrue(chunks.size > 1)
        assertEquals(prose, chunks.joinToString(" ") { it.text })
    }

    @Test fun editedMediaAndOcrPreserveOriginalAndRestoreWithProvenance() {
        val id = store.saveUrl("https://example.org/media-tools")
        val sourceFile = java.io.File(store.mediaRoot, "source").apply { writeBytes(byteArrayOf(42)) }
        val digest = hash(sourceFile)
        assertTrue(sourceFile.renameTo(store.mediaRoot.resolve(digest)))
        val original = JSONObject().put("id", "original").put("sha256", digest)
            .put("fileName", "original.png").put("mimeType", "image/png").put("byteSize", 1).put("role", "CONTENT")
        store.attachFiles(id, listOf(original))
        val image = android.graphics.Bitmap.createBitmap(32, 20, android.graphics.Bitmap.Config.ARGB_8888)
        val edit = ImageEdit(left = .25f, turns = 1, brightness = .1f, saturation = 0f)
        val edited = edit.apply(image)
        assertEquals(20, edited.width)
        assertEquals(24, edited.height)
        val derivative = storeDerivedImage(store, id, original, edited, edit)
        assertEquals(derivative.text("id"), storeDerivedImage(store, id, original, edited, edit).text("id"))
        store.saveMediaOcr(id, derivative, "Уникальныйскан")
        assertTrue(id in store.search("Уникальныйскан"))
        store.editMediaOcr(id, derivative, "Исправленныйскан")
        store.saveMediaOcr(id, derivative, "Уникальныйскан")
        assertTrue(id in store.search("Исправленныйскан"))
        assertFalse(id in store.search("Уникальныйскан"))
        val output = ByteArrayOutputStream().also { store.exportArchive(it) }.toByteArray()
        store.close()
        app.deleteDatabase("recovery-library.db")
        store = LibraryStore(app)
        assertEquals(1, store.importArchive(output.inputStream()))
        val restored = store.find(id)!!
        assertEquals(listOf("original"), galleryAssets(restored, null).map { it.text("id") })
        assertEquals("original", restored.attachments.last().text("sourceAttachmentId"))
        assertEquals(digest, hash(store.localFile(restored.content.single())!!))
        val restoredCopy = galleryAssets(restored, derivative.text("id")).single()
        assertEquals(derivative.text("sha256"), hash(store.localFile(restoredCopy)!!))
        assertTrue(id in store.search("Исправленныйскан"))
        store.editMediaOcr(id, restoredCopy, null)
        assertTrue(id in store.search("Уникальныйскан"))
        edited.recycle()
        image.recycle()
    }

    @Test fun publicReelTriesEmbedWhenItsFirstVideoUrlFails() = kotlinx.coroutines.runBlocking {
        val url = "https://www.instagram.com/reel/MediaRecovery/"
        val primary = "https://a.cdninstagram.com/first.mp4"
        val backup = "https://b.cdninstagram.com/second.mp4"
        val id = store.saveUrl(url)
        val html = """<meta property="og:url" content="$url"><meta property="og:video" content="$primary">"""
        val attempts = mutableListOf<String>()
        var queriedEmbed = false
        applyImportedPage(store, store.find(id)!!, html.toByteArray(), "text/html", url,
            downloadVideo = {
                attempts += it
                if (it == primary) throw java.io.IOException("first source failed")
                val temp = java.io.File(store.mediaRoot, ".reel-test").apply { writeBytes(byteArrayOf(1, 2, 3)) }
                val digest = hash(temp)
                require(temp.renameTo(store.mediaRoot.resolve(digest)))
                JSONObject().put("id", "recovered").put("role", "CONTENT").put("mimeType", "video/mp4")
                    .put("fileName", "recovered.mp4").put("sha256", digest)
            },
            getInstagramEmbed = {
                queriedEmbed = true
                InstagramPublicMedia("", "", "VIDEO", 1, listOf(InstagramAsset("VIDEO", primary)))
            },
            getCaptionedEmbed = {
                InstagramPublicMedia("", "", "VIDEO", 1, listOf(InstagramAsset("VIDEO", backup)))
            }) { _, _ -> error("No images expected") }
        assertTrue(queriedEmbed)
        assertEquals(listOf(primary, backup), attempts)
        assertEquals("READY", store.find(id)!!.state)
    }

    @Test fun capturedPinterestPinSavesNineOrderedSlidesAndReusesFallbackImage() = kotlinx.coroutines.runBlocking {
        val local = System.getenv("INSTA_PINTEREST_SAMPLE")
        val pin = "https://www.pinterest.com/pin/163114817763843330/"
        val html = if (local != null) java.io.File(local).readText() else {
            val id = "163114817763843330"
            val metadata = java.net.URLEncoder.encode("""{"variables":{"pinId":"$id"}}""", "UTF-8")
            val slots = JSONArray((1..9).map { i ->
                JSONObject().put("images_1200x", JSONObject().put("url", "https://i.pinimg.com/1200x/$i.jpg"))
                    .put("images_736x", JSONObject().put("url", "https://i.pinimg.com/736x/$i.jpg"))
            })
            val item = JSONObject().put("entityId", id).put("title", "Карусель")
                .put("carouselData", JSONObject().put("carouselSlots", slots))
            val response = JSONObject().put("data", JSONObject().put("v3GetPinQueryv2", JSONObject().put("data", item)))
            """<script data-relay-completed-request="true">window.__PWS_RELAY_REGISTER_COMPLETED_REQUEST__("$metadata", $response);</script>"""
        }
        val page = extractPage(html, pin)
        assertEquals(9, page.pinterestExpectedAssets)
        val addresses = page.blocks.objects().map { it.text("imageOriginUrl") }
        val saved = store.saveUrl("https://pin.it/7wb5E9aUQ")
        val used = mutableListOf<String>()
        applyImportedPage(store, store.find(saved)!!, html.toByteArray(), "text/html", pin) { address, role ->
            assertEquals("CONTENT", role)
            if (address == addresses[1]) throw java.io.IOException("Variant unavailable")
            used += address
            val temp = java.io.File(store.mediaRoot, ".pin-test").apply { writeText(address) }
            val digest = hash(temp)
            require(temp.renameTo(store.mediaRoot.resolve(digest)))
            JSONObject().put("id", "slide-${used.size}").put("mimeType", "image/jpeg")
                .put("role", "CONTENT").put("sha256", digest).put("fileName", "slide-${used.size}.jpg")
        }
        assertEquals(9, used.size)
        assertNotEquals(addresses[1], used[1])
        val entry = store.find(saved)!!
        assertEquals("READY", entry.state)
        assertEquals((1..9).map { "slide-$it" }, galleryAssets(entry, null).map { it.text("id") })
        assertEquals("Карусель", entry.format)
    }

    @Test fun collectionStoresOnlySelectedMediaAndTextAndRestoresThem() {
        val source = store.saveUrl("https://example.org/selection")
        val input = java.io.File(store.mediaRoot, ".selected").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val digest = hash(input)
        assertTrue(input.renameTo(store.mediaRoot.resolve(digest)))
        val attachment = JSONObject().put("id", "selected").put("role", "CONTENT")
            .put("sha256", digest).put("mimeType", "image/png").put("fileName", "selected.png").put("byteSize", 3)
        val video = JSONObject(attachment.toString()).put("id", "other").put("mimeType", "video/mp4").put("fileName", "same-blob.mp4")
        store.attachFiles(source, listOf(attachment))
        store.edit(source) { it.getJSONArray("attachments").put(video); it.put("originalText", "Авторская подпись") }
        val collection = store.createCollection("Фрагменты")
        val photoId = store.savePartToCollection(source, PostPart.Media(attachment), collection)
        val videoId = store.savePartToCollection(source, PostPart.Media(video), collection)
        val textId = store.savePartToCollection(source, PostPart.Text("Только выбранный уникальный текст"), collection)
        val scanId = store.savePartToCollection(source, PostPart.Text("Отдельный распознанный скан", attachment), collection)
        assertEquals(setOf(photoId, videoId, textId, scanId), store.memberIds(collection))
        assertTrue(store.find(photoId)!!.collectionOnly)
        assertFalse(store.find(source)!!.collectionOnly)
        assertEquals("Фото", store.find(photoId)!!.format)
        assertEquals("Видео", store.find(videoId)!!.format)
        assertEquals("Скан", store.find(scanId)!!.format)
        assertEquals(1, store.find(photoId)!!.attachments.size)
        assertEquals("", store.find(photoId)!!.description)
        assertEquals("", store.find(videoId)!!.url)
        assertEquals(emptyList<JSONObject>(), store.find(scanId)!!.attachments)
        assertEquals(setOf(textId), store.search("уникальный"))
        assertEquals(setOf(scanId), store.search("распознанный"))
        assertEquals(setOf(source), store.search("Авторская подпись"))
        try {
            store.savePartToCollection(source, PostPart.Text("Несуществующее"), "missing")
            fail("Expected missing collection error")
        } catch (_: IllegalStateException) { }
        assertTrue(store.search("Несуществующее").isEmpty())
        try {
            store.savePartToCollection(source, PostPart.Text(""), null, "Недопустимо")
            fail("Expected empty selection error")
        } catch (_: IllegalArgumentException) { }
        assertFalse(store.collections.value.any { it.name == "Недопустимо" })
        store.setDeleted(source, true)
        val output = ByteArrayOutputStream().also { store.exportArchive(it) }.toByteArray()
        val blobCount = java.util.zip.ZipInputStream(output.inputStream()).use { zip ->
            generateSequence { zip.nextEntry }.count { it.name.startsWith("library-media/") }
        }
        assertEquals(1, blobCount)
        store.close()
        app.deleteDatabase("recovery-library.db")
        store = LibraryStore(app)
        assertEquals(4, store.importArchive(output.inputStream()))
        assertEquals(setOf(photoId, videoId, textId, scanId), store.memberIds(collection))
        assertEquals(digest, hash(store.localFile(store.find(photoId)!!.attachments.single())!!))
        assertEquals(setOf(scanId), store.search("распознанный"))
    }

    @Test fun removingAllTagsKeepsAutomaticTagsHiddenAfterReopen() {
        val id = store.saveUrl("https://example.org/tag-edit")
        store.edit(id) {
            it.remove(ConfirmedImportTagsKey)
            it.put("recoveryAutoTags", JSONArray(listOf("Старый тег")))
        }
        assertEquals(listOf("Старый тег"), store.find(id)!!.tags)
        store.setMaterialTags(id, listOf("Новыйтег", "#новыйтег"))
        assertEquals(listOf("Новыйтег"), store.find(id)!!.tags)
        assertTrue(id in store.search("Новыйтег"))
        store.setMaterialTags(id, emptyList())
        store.close()
        store = LibraryStore(app)
        assertTrue(store.find(id)!!.tags.isEmpty())
        assertFalse(id in store.search("Новыйтег"))
    }
    @Test fun capturedPracticumIsCompleteOfflineAndOtherSitesRetainTheirOwnContent() = kotlinx.coroutines.runBlocking {
        val directory = System.getenv("INSTA_WEB_SAMPLES")
        org.junit.Assume.assumeTrue("Optional HTTP captures", directory != null)
        val capture = java.io.File(requireNotNull(directory))
        val url = "https://practicum.yandex.ru/blog/prompty-dlya-deepseek/"
        val bytes = capture.resolve("practicum.html").readBytes()
        val page = extractPageBytes(bytes, "text/html; charset=utf-8", url)
        val blocks = page.blocks.objects()
        assertEquals(8, blocks.count { it.optInt("level") == 2 && it.text("anchor").isNotBlank() &&
            it.readerBlockText() != "Статью подготовили:" })
        assertTrue(blocks.count { it.text("kind") == "QUOTE" } >= 12)
        assertTrue(page.readable.length > 7000)
        assertTrue("Валентина Бокова" in page.readable)
        assertTrue("Освойте вайбкодинг" !in page.readable && "Забрать бесплатно" !in page.readable)
        assertEquals("2026-12-09", page.publishedAt)
        assertTrue(page.cover.orEmpty().contains("83b1cbe2-6626-4d9d-9421-47c5b0991501"))
        val id = store.saveUrl(url)
        val oldCover = java.io.File(store.mediaRoot, "d".repeat(64)).apply { writeBytes(byteArrayOf(1)) }
        store.edit(id) {
            it.put("note", "Моя заметка").put("webPublication", JSONObject().put("description", "Старое превью"))
                .put("attachments", JSONArray().put(JSONObject().put("id", "old-cover").put("sha256", oldCover.name)
                    .put("mimeType", "image/jpeg").put("role", "POSTER")))
        }
        applyImportedPage(store, requireNotNull(store.find(id)), bytes, "text/html; charset=utf-8", url) { address, role ->
            assertEquals(page.cover, address)
            val original = capture.resolve("practicum-cover.img")
            val digest = hash(original)
            original.copyTo(store.mediaRoot.resolve(digest), overwrite = true)
            JSONObject().put("id", "cover").put("fileName", "cover.png").put("sha256", digest)
                .put("mimeType", "image/png").put("role", role).put("originUrl", address)
        }
        val item = requireNotNull(store.find(id))
        assertEquals("READY", item.state)
        assertEquals("Статья", item.format)
        assertEquals("Нейросети", item.topic)
        assertTrue(item.tags.isEmpty())
        assertTrue(id in store.search("DeepSeek"))
        assertEquals("Моя заметка", item.note)
        assertEquals(hash(capture.resolve("practicum-cover.img")), hash(requireNotNull(store.localFile(item.cover!!))))
        assertTrue(id in store.search("первоисточники"))
        val vc = extractPageBytes(capture.resolve("vc.html").readBytes(), "text/html; charset=utf-8",
            "https://vc.ru/ai/3272304-yakub-pahockiy-openai-perpleksiya")
        assertTrue(vc.readable.length > 1500)
        assertEquals(2, vc.blocks.objects().count { it.text("kind") == "LINK" })
        assertTrue(vc.blocks.objects().any { it.text("kind") == "IMAGE" })
        assertTrue(vc.cover.orEmpty().contains("589d4646-d3bd-5f27-9e4f-2410d7a149cb"))
        val ixbt = extractPage(capture.resolve("ixbt.html").readText(),
            "https://www.ixbt.com/live/topcompile/10-monitorov-dlya-igr-raboty-i-ucheby-ot-ekonom-do-premium-klassa.html")
        assertTrue(ixbt.readable.length > 4000)
        assertTrue(ixbt.blocks.objects().count { it.text("kind") == "IMAGE" } >= 10)
    }

    @Test fun vcImportUsesEditorialImagesAndRepairsAnExistingBrandedCover() = kotlinx.coroutines.runBlocking {
        val url = "https://vc.ru/ai/42-models"
        val social = "https://api.vc.ru/v2.9/cover/fb/c/42/20261213/cover.jpg"
        val twitter = social.replace("/fb/", "/tw/")
        val first = "https://leonardo.osnova.io/first.jpg"
        val second = "https://leonardo.osnova.io/second.jpg"
        fun html(images: String) = """
            <meta property="og:image" content="$social"><meta name="twitter:image" content="$twitter">
            <div class="content"><div class="content__body"><article class="content__blocks">
            <p>Новый текст материала про модели и их применение.</p>$images</article></div></div>
        """.trimIndent()
        assertNull(extractPage(html(""), url).cover)
        assertEquals(first, extractPage(html("<img src='$first'><img src='$second'>"), url).cover)
        val id = store.saveUrl(url)
        fun asset(source: String, role: String, fill: Char, present: Boolean = true): JSONObject {
            val digest = fill.toString().repeat(64)
            if (present) store.mediaRoot.resolve(digest).writeBytes(byteArrayOf(1))
            return JSONObject().put("id", fill.toString()).put("sha256", digest).put("role", role)
                .put("originUrl", source).put("mimeType", "image/jpeg")
        }
        store.edit(id) { record ->
            record.put("note", "Сохранённая заметка")
                .put("attachments", JSONArray(listOf(asset(social, "POSTER", 'a'), asset(first, "CONTENT", 'b', false),
                    asset(second, "CONTENT", 'c'))))
                .put("webPublication", JSONObject().put("articleCoverId", "a").put("readableText", "Исходный текст")
                    .put("readerBlocks", JSONArray(listOf(JSONObject().put("kind", "IMAGE").put("imageOriginUrl", first)
                        .put("attachmentId", "b"), JSONObject().put("kind", "IMAGE").put("imageOriginUrl", second)
                        .put("attachmentId", "c")))))
        }
        assertEquals("c", store.find(id)?.localCover(store)?.text("id"))
        val requested = mutableListOf<String>()
        applyImportedPage(store, requireNotNull(store.find(id)), html("<img src='$first'><img src='$second'>").toByteArray(),
            "text/html; charset=utf-8", url) { address, role ->
            requested += address
            assertTrue(address == first || address == second)
            asset(address, role, if (address == first) 'd' else 'c')
        }
        val saved = requireNotNull(store.find(id))
        assertEquals(listOf(first, second), requested)
        assertEquals("d", saved.localCover(store)?.text("id"))
        assertEquals("CONTENT", saved.localCover(store)?.text("role"))
        assertEquals("Сохранённая заметка", saved.note)
        assertEquals("Исходный текст", saved.web?.text("readableText"))
    }

    @Test fun splitWebArticleRetainsAllSectionsAndOmitsPageChrome() {
        val url = "https://example.org/blog/deepseek"
        val page = extractPage("""
            <header><p>Меню сайта</p></header>
            <div class="article-content"><h2>Первый раздел</h2><p>Оригинальный <strong>текст</strong>.</p>
            <figure><picture><source type="image/avif" srcset="/large.avif 2048w">
            <source type="image/webp" srcset="/small.webp 320w, /full.webp 1024w"><img src="/thumb.jpg"></picture>
            <figcaption>Подпись к фото</figcaption></figure></div>
            <div class="advertisement"><p>Купить курс</p></div>
            <div class="article-content"><h2>Последний раздел</h2><p>Заключение</p></div>
            <div class="related-posts"><p>Другие публикации</p></div>
        """.trimIndent(), url)
        assertEquals(listOf("HEADING", "PARAGRAPH", "IMAGE", "HEADING", "PARAGRAPH"),
            page.blocks.objects().map { it.text("kind") })
        assertTrue(page.readable.endsWith("Заключение"))
        assertFalse(page.readable.contains("Купить курс"))
        assertEquals("https://example.org/full.webp", page.blocks.objects()[2].text("imageOriginUrl"))
        assertEquals("Подпись к фото", page.blocks.objects()[2].text("caption"))
    }

    @Test fun articleStructuredDataSelectsTheLinkedStoryAndSuppliesOfflineBody() {
        val url = "https://example.org/report"
        val page = extractPage("""
            <script type="application/ld+json">
            {"@graph":[{"@type":"NewsArticle","url":"https://example.org/other","articleBody":"Other story"},
            {"@type":"NewsArticle","url":"$url","headline":"Заголовок","articleBody":"Первый абзац.\n\nПоследний абзац.",
             "author":{"name":"Автор"},"datePublished":"2026-12-09",
             "image":{"url":"https://example.org/cover.jpg"}}]}
            </script>
        """.trimIndent(), url)
        assertEquals("Заголовок", page.title)
        assertEquals("Первый абзац.\n\nПоследний абзац.", page.readable)
        assertEquals("https://example.org/cover.jpg", page.cover)
        assertEquals("Автор", page.author)
        assertEquals("2026-12-09", page.publishedAt)
    }

    @Test fun clipboardDestinationsUseNormalLinkValidationAndGoogleRedirectsKeepTheirTarget() {
        val destination = "https://practicum.yandex.ru/blog/prompty-dlya-deepseek/"
        val wrapped = "https://www.google.com/url?q=https%3A%2F%2Fpracticum.yandex.ru%2Fblog%2Fprompty-dlya-deepseek%2F"
        assertEquals(listOf(destination), importLinksFromText("Статья\n$wrapped\n$destination"))
        assertEquals(listOf(destination), importLinksFromText(destination))
        assertTrue(importLinksFromText("Посторонний текст content://provider/item").isEmpty())
        val instagram = "https://www.instagram.com/reel/ViewExample/"
        assertEquals(listOf(instagram), importLinksFromText(instagram))
    }
    @Test fun publicEmbedCanSupplyMissingVideoForTheSamePost() = kotlinx.coroutines.runBlocking {
        val url = "https://www.instagram.com/reel/MatchHere/"
        val clip = "https://scontent.cdninstagram.com/example.mp4"
        val context = JSONObject().put("context", JSONObject().put("shortcode", "MatchHere"))
            .put("gql_data", JSONObject().put("shortcode_media", JSONObject().put("shortcode", "MatchHere")
                .put("__typename", "GraphVideo").put("is_video", true).put("video_url", clip)))
        val embed = """
            <div class="Embed" data-permalink="$url" data-media-type="GraphVideo"></div>
            <script>["PolarisEmbedSimple",{"contextJSON":${JSONObject.quote(context.toString())}}]</script>
        """.trimIndent()
        val media = instagramEmbedMedia(embed, url + "embed/", url)!!
        assertNull(instagramEmbedMedia(embed, url + "embed/", url.replace("MatchHere", "WrongPost")))
        val id = store.saveUrl(url)
        applyImportedPage(store, store.find(id)!!, byteArrayOf(), "text/html", url,
            downloadVideo = { address ->
                assertEquals(clip, address)
                val clipFile = java.io.File.createTempFile("validated-reel", ".mp4", store.mediaRoot)
                    .apply { writeBytes(byteArrayOf(1, 2, 3)) }
                try {
                    val stored = installVerifiedMediaDownload(clipFile, store.mediaRoot)
                    JSONObject().put("id", "video").put("role", "CONTENT").put("mimeType", "video/mp4")
                        .put("sha256", stored.name).put("byteSize", stored.length())
                } finally { clipFile.delete() }
            }, getInstagramEmbed = { media }) { _, _ -> error("No poster in this example") }
        assertEquals("READY", store.find(id)!!.state)
        assertEquals("video", galleryAssets(store.find(id)!!, null).single().text("id"))
    }

    @Test fun replaySevenPublicInstagramPostsWithDownloadedMedia() = kotlinx.coroutines.runBlocking {
        val captured = System.getenv("INSTA_LIVE_CAPTURE")
        org.junit.Assume.assumeTrue("Optional public Instagram download captures", captured != null)
        val folder = java.io.File(requireNotNull(captured))
        val samples = JSONArray(folder.resolve("summary.json").readText()).objects()
        assertEquals(7, samples.size)
        var downloaded = 0
        for (sample in samples) {
            val url = sample.text("requested")
            val code = requireNotNull(instagramPostIdentity(url)).second
            val assets = JSONObject(folder.resolve("$code.json").readText()).getJSONArray("assets").objects()
            val embedData = instagramEmbedMedia(folder.resolve("$code-embed.html").readText(), url + "embed/", url)
            val byUrl = assets.associateBy { it.text("url") }
            fun localAsset(address: String, role: String): JSONObject {
                val item = checkNotNull(byUrl[address]) { "Capture does not contain this media" }
                val file = folder.resolve(item.text("file"))
                val digest = hash(file)
                assertEquals(item.text("sha256"), digest)
                file.copyTo(store.mediaRoot.resolve(digest), overwrite = true)
                downloaded++
                return JSONObject().put("id", item.text("file")).put("sha256", digest)
                    .put("fileName", item.text("file")).put("mimeType", item.text("contentType").substringBefore(';'))
                    .put("role", role).put("originUrl", address).put("byteSize", file.length())
            }
            val id = store.saveUrl(url)
            applyImportedPage(store, store.find(id)!!, folder.resolve("$code-page.html").readBytes(),
                "text/html; charset=UTF-8", url, downloadVideo = { localAsset(it, "CONTENT") },
                getInstagramEmbed = { embedData }) { address, role -> localAsset(address, role) }
            val entry = store.find(id)!!
            assertEquals(url, "READY", entry.state)
            assertEquals(sample.optInt("expected"), galleryAssets(entry, null).size)
            assertTrue(entry.content.all { store.localFile(it) != null })
        }
        assertTrue(downloaded >= 29)
    }

    @Test fun hiddenSlidesStayOutOfGalleryAfterImportAndCollectionCopyRemains() {
        val url = "https://www.instagram.com/p/DeleteTest/"
        val id = store.saveUrl(url)
        val originals = (0..2).map { index ->
            val file = java.io.File(store.mediaRoot, ".asset-$index").apply { writeText("original $index") }
            val sha = hash(file)
            require(file.renameTo(store.mediaRoot.resolve(sha)))
            JSONObject().put("id", "slide-$index").put("sha256", sha).put("fileName", "$sha.bin")
                .put("mimeType", if (index == 1) "video/mp4" else "image/jpeg")
                .put("role", "CONTENT").put("originUrl", "https://a.cdninstagram.com/test-$index")
        }
        store.attachFiles(id, originals)
        val collectionId = store.createCollection("Selected")
        val copyId = store.savePartToCollection(id, PostPart.Media(originals[1]), collectionId)
        store.hideMedia(id, "slide-1")
        assertEquals(listOf("slide-0", "slide-2"), galleryAssets(store.find(id)!!, null).map { it.text("id") })
        assertNotNull(store.localFile(store.find(copyId)!!.content.single()))
        store.edit(id) { record ->
            mergePublication(record, JSONObject().put("instagramKind", "CAROUSEL")
                .put("instagramOriginalIds", JSONArray(listOf("slide-0", "slide-1", "slide-2"))), JSONArray(originals))
        }
        store.hideMedia(id, "slide-0")
        store.hideMedia(id, "slide-2")
        assertTrue(galleryAssets(store.find(id)!!, null).isEmpty())
        val archive = ByteArrayOutputStream().also { store.exportArchive(it) }.toByteArray()
        store.close()
        app.deleteDatabase("recovery-library.db")
        store = LibraryStore(app)
        store.importArchive(archive.inputStream())
        assertTrue(galleryAssets(store.find(id)!!, null).isEmpty())
        assertEquals(setOf(copyId), store.memberIds(collectionId))
        assertNotNull(store.localFile(store.find(copyId)!!.content.single()))
        store.restoreHiddenMedia(id)
        assertEquals(3, galleryAssets(store.find(id)!!, null).size)
    }

    @Test fun capturedInstagramEmbedsReturnPhotoVideoAndOrderedCarousel() = kotlinx.coroutines.runBlocking {
        val sampleDir = System.getenv("INSTA_EMBED_SAMPLES")
        org.junit.Assume.assumeTrue("Optional captures from the public Instagram embed check", sampleDir != null)
        val capture = java.io.File(requireNotNull(sampleDir))
        val sources = listOf(
            Triple("reel/DgrIRoNxfxF", "DgrIRoNxfxF-embed_.html", 1),
            Triple("p/Dgcqk6Km5G2", "Dgcqk6Km5G2-embed_.html", 1),
            Triple("p/Dfm2Wl_ANo3", "Dfm2Wl_ANo3-carousel.html", 9),
            Triple("p/DfSuy4OErRH", "DfSuy4OErRH-carousel.html", 6),
            Triple("p/DfzVaoVoyvY", "DfzVaoVoyvY-carousel.html", 10),
        )
        for ((path, file, count) in sources) {
            val url = "https://www.instagram.com/$path/"
            val media = instagramEmbedMedia(capture.resolve(file).readText(), url + "embed/", url)!!
            assertEquals(count, media.assets.size)
            assertEquals(count, media.assets.map { it.url }.distinct().size)
            if (path.startsWith("reel/")) assertEquals("VIDEO", media.kind)
            else assertEquals(if (count == 1) "PHOTO" else "CAROUSEL", media.kind)
            val id = store.saveUrl(url)
            val expected = media.assets.mapIndexed { index, asset ->
                val local = capture.resolve(when (media.kind) {
                    "VIDEO" -> "reel-embed.mp4"
                    "PHOTO" -> "post-embed.jpg"
                    else -> "${file.removeSuffix(".html")}-${index + 1}.asset"
                })
                val digest = hash(local)
                local.copyTo(store.mediaRoot.resolve(digest), overwrite = true)
                val mime = if (asset.kind == "VIDEO") "video/mp4" else "image/jpeg"
                asset.url to JSONObject().put("id", "slide-$index").put("role", "CONTENT")
                    .put("mimeType", mime).put("sha256", digest)
            }.toMap()
            applyImportedPage(store, store.find(id)!!, byteArrayOf(), "text/html", url,
                downloadVideo = { requireNotNull(expected[it]) }, getInstagramEmbed = { media }) { address, _ ->
                requireNotNull(expected[address])
            }
            val saved = store.find(id)!!
            assertEquals("READY", saved.state)
            assertEquals(expected.values.map { it.text("sha256") },
                galleryAssets(saved, null).map { hash(store.localFile(it)!!) })
        }
    }
    @Test fun instagramPublicCarouselRestoresOriginalsInSourceOrder() = kotlinx.coroutines.runBlocking {
        val url = "https://www.instagram.com/p/CarouselExample/"
        val photo = "https://scontent.cdninstagram.com/photo.webp"
        val video = "https://video.cdninstagram.com/clip.mp4"
        val poster = "https://scontent.cdninstagram.com/poster.jpg"
        val id = store.saveUrl(url)
        val page = """
            <meta property="og:url" content="$url">
            <meta property="og:image" content="$poster">
            <script type="application/json">
            {"data":{"xig_polaris_media":{"if_not_gated_logged_out":{
              "code":"CarouselExample", "media_type":8,"user":{"username":"author","is_private":false},
              "caption":{"text":"Авторская подпись\n\nВторой абзац"},"carousel_media_count":2,
              "carousel_media":[{"media_type":2,"video_versions":[{"url":"$video"}]},
                {"media_type":1,"image_versions2":{"candidates":[{"url":"$photo","width":1200,"height":1200}]}}]
            }}}}
            </script>
        """.trimIndent()
        fun asset(mediaUrl: String, mime: String, role: String) = JSONObject()
            .put("id", mediaUrl.substringAfterLast('/')).put("role", role).put("mimeType", mime)
            .put("sha256", if (role == "POSTER") "a" else if (mime.startsWith("image/")) "b" else "c")
        val retry = applyImportedPage(store, store.find(id)!!, page.toByteArray(), "text/html", url,
            downloadVideo = { asset(it, "video/mp4", "CONTENT") }) { source, role ->
            asset(source, "image/webp", role)
        }
        val entry = store.find(id)!!
        assertFalse(retry)
        assertEquals("READY", entry.state)
        assertEquals("Карусель", entry.format)
        assertEquals("Авторская подпись\n\nВторой абзац", entry.readerBody)
        assertEquals(listOf("clip.mp4", "photo.webp"), galleryAssets(entry, null).map { it.text("id") })
    }

    @Test fun instagramIgnoresOtherPostsPrivateAndForeignMedia() {
        val url = "https://www.instagram.com/reel/MatchHere/"
        fun parse(code: String, privateOwner: Boolean, assetUrl: String) = extractPage("""
            <meta property="og:url" content="$url">
            <script type="application/json">
            {"xig_polaris_media":{"code":"$code","media_type":2,"user":{"is_private":$privateOwner},
              "video_versions":[{"url":"$assetUrl"}]}}
            </script>
        """.trimIndent(), url)
        val cdn = "https://video.cdninstagram.com/one.mp4"
        assertEquals(1, parse("MatchHere", false, cdn).blocks.length())
        assertEquals(0, parse("OtherPost", false, cdn).blocks.length())
        assertEquals(0, parse("MatchHere", true, cdn).blocks.length())
        assertEquals(0, parse("MatchHere", false, "https://cdninstagram.com.example.org/one.mp4").blocks.length())
    }

    @Test fun instagramHeadingsAndStatsAreCleanedWithoutChangingStoredText() {
        val entry = LibraryEntry(JSONObject().put("sourceUrl", "https://www.instagram.com/reel/MatchHere/")
            .put("title", "Pablo Tommasi on Instagram")
            .put("webPublication", JSONObject().put("description", "206K likes, 593 comments - author on December 5, 2026")))
        assertEquals("Pablo Tommasi", entry.readerTitle)
        assertEquals("", entry.readerBody)
        assertEquals("Pablo Tommasi on Instagram", entry.json.text("title"))
    }

    @Test fun instagramRefreshPreservesOldCaptionAndKeepsCurrentCarouselSeparate() {
        fun image(id: String) = JSONObject().put("id", id).put("sha256", id)
            .put("mimeType", "image/jpeg").put("role", "CONTENT")
        val record = JSONObject().put("sourceUrl", "https://www.instagram.com/p/Revision/")
            .put("webPublication", JSONObject().put("description", "Первая подпись").put("pageSha256", "first"))
            .put("attachments", JSONArray().put(image("older")))
        val revised = JSONObject().put("description", "Новая подпись").put("pageSha256", "second")
            .put("instagramKind", "CAROUSEL").put("instagramOriginalIds", JSONArray(listOf("one", "two")))
        mergePublication(record, revised, JSONArray().put(image("one")).put(image("two")))
        val entry = LibraryEntry(record)
        assertEquals("Первая подпись", entry.readerBody)
        assertEquals("Новая подпись", record.getJSONArray("webPublicationVersions").getJSONObject(0).text("readableText"))
        assertEquals(listOf("one", "two"), galleryAssets(entry, null).map { it.text("id") })
        assertEquals(listOf("older"), galleryAssets(entry, "older").map { it.text("id") })
    }

    @Test fun externalDownloadIntentSharesOnlyTheSupportedPostAddress() {
        val reel = "https://www.instagram.com/reels/Clip_1/?tracking=private#fragment"
        val intent = MediaDownloader.INSTADOWNLOAD.intentFor(reel)!!
        assertEquals(Intent.ACTION_SEND, intent.action)
        assertEquals("text/plain", intent.type)
        assertEquals("com.vakarux.instadownload", intent.`package`)
        assertEquals("https://www.instagram.com/reel/Clip_1/", intent.getStringExtra(Intent.EXTRA_TEXT))
        assertEquals(setOf(Intent.EXTRA_TEXT), intent.extras!!.keySet())
        assertEquals("https://www.instagram.com/p/Clip_2/", MediaDownloader.INSTADOWNLOAD
            .intentFor("https://www.instagram.com/p/Clip_2/")!!.getStringExtra(Intent.EXTRA_TEXT))
        val youtube = "https://www.youtube.com/shorts/abcdefghijk?si=private"
        assertNull(MediaDownloader.INSTADOWNLOAD.intentFor(youtube))
        for (source in listOf(youtube, "https://youtu.be/abcdefghijk?si=private",
            "https://www.youtube.com/watch?v=abcdefghijk&t=15")) {
            for (provider in listOf(MediaDownloader.SEAL, MediaDownloader.YTDLNIS)) {
                assertEquals("https://www.youtube.com/watch?v=abcdefghijk",
                    provider.intentFor(source)!!.getStringExtra(Intent.EXTRA_TEXT))
            }
        }
        for (unsupported in listOf("https://www.instagram.com/profile/",
            "https://www.youtube.com/playlist?list=abcdefghijk", "https://notyoutube.com/watch?v=abcdefghijk",
            "https://user:secret@www.instagram.com/p/Post/", "ftp://www.instagram.com/p/Post/")) {
            assertFalse(supportsExternalMedia(unsupported))
        }
    }

    @Test fun fileAttachmentKeepsTheRecordAndSurvivesArchiveRestore() {
        val url = "https://www.instagram.com/reel/AttachExample/?igsh=test"
        val id = store.saveLinks(listOf(url), topic = "Моя тема", tags = listOf("Мой тег")).single()
        val file = java.io.File(store.mediaRoot, "test-video").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val digest = hash(file)
        check(file.renameTo(java.io.File(store.mediaRoot, digest)))
        val asset = JSONObject().put("id", "local-clip").put("mimeType", "video/mp4")
            .put("role", "CONTENT").put("sha256", digest).put("fileName", "$digest.mp4").put("byteSize", 3)
        store.createCollection("Моя коллекция", id)
        store.edit(id) { it.put("note", "Моя заметка").put("state", "PARTIAL") }
        store.attachFiles(id, listOf(asset, asset))
        store.attachFiles(id, listOf(asset))
        val payload = ByteArrayOutputStream().also { store.exportArchive(it) }.toByteArray()
        store.close()
        app.deleteDatabase("recovery-library.db")
        store = LibraryStore(app)
        assertEquals(1, store.importArchive(payload.inputStream()))
        val record = store.entries.value.single()
        assertEquals(id, record.id)
        assertEquals(url, record.url)
        assertEquals("Моя тема", record.topic)
        assertTrue("Мой тег" in record.tags)
        assertEquals(setOf(id), store.memberIds(store.collections.value.single().id))
        assertEquals("Моя заметка", record.note)
        assertEquals("PARTIAL", record.state)
        assertEquals("Видео", record.format)
        assertEquals(digest, hash(store.localFile(record.attachments.single())!!))
        store.setDeleted(id, true)
        assertThrows(IllegalStateException::class.java) { store.attachFiles(id, listOf(asset)) }
        assertNull(store.find(id))
    }

    @Test fun matchingPhotoKeepsThePosterIdAndJoinsTheOriginalGallery() {
        val id = store.saveUrl("https://www.instagram.com/p/PhotoExample/")
        val asset = JSONObject().put("id", "poster").put("mimeType", "image/jpeg")
            .put("role", "POSTER").put("sha256", "a".repeat(64))
        store.edit(id) { it.put("attachments", JSONArray().put(asset)) }
        val downloadedPhoto = JSONObject(asset.toString()).put("id", "download").put("role", "CONTENT")
        store.attachFiles(id, listOf(downloadedPhoto))
        val material = store.find(id)!!
        assertEquals("Фото", material.format)
        assertEquals("poster", material.content.single().text("id"))
        assertEquals("poster", galleryAssets(material, null).single().text("id"))
    }

    @Test fun calendarUsesLocalDayIncludingDaylightSavingTransitions() {
        val utcDate = java.time.Instant.parse("2026-03-08T00:00:00Z").toEpochMilli()
        val bounds = savedDayBounds(utcDate, utcDate, java.time.ZoneId.of("America/Los_Angeles"))
        assertEquals(java.time.Instant.parse("2026-03-08T08:00:00Z").toEpochMilli(), bounds.first)
        assertEquals(java.time.Instant.parse("2026-03-09T07:00:00Z").toEpochMilli(), bounds.second)
        val moscow = savedDayBounds(utcDate, utcDate, java.time.ZoneId.of("Europe/Moscow"))
        assertEquals(java.time.Instant.parse("2026-03-07T21:00:00Z").toEpochMilli(), moscow.first)
        assertEquals(java.time.Instant.parse("2026-03-08T21:00:00Z").toEpochMilli(), moscow.second)
    }

    @Test fun offlineShareCaptionSurvivesDuplicateAndIsSearchable() {
        val url = "https://example.com/shared"
        val text = "Авторская подпись\n\nВторой абзац\n$url"
        val id = store.saveLinks(listOf(url), sharedText = text).single()
        store.edit(id) { it.put("note", "Моя заметка") }
        assertEquals(id, store.saveUrl(url))
        assertEquals("Авторская подпись\n\nВторой абзац", store.find(id)!!.readerBody)
        assertEquals("Моя заметка", store.find(id)!!.note)
        assertTrue(id in store.search("подпись"))
    }

    @Test fun restoreMapsCollectionMembershipOntoExistingUrlAndPreservesNote() {
        val url = "https://example.com/shared-archive"
        val originalId = store.saveUrl(url)
        store.createCollection("Из архива")
        store.setMembership(store.collections.value.single().id, originalId, true)
        val out = ByteArrayOutputStream().also { store.exportArchive(it) }.toByteArray()
        store.close()
        app.deleteDatabase("recovery-library.db")
        store = LibraryStore(app)
        val localId = store.saveUrl(url)
        store.edit(localId) { it.put("note", "Локальная заметка") }
        assertEquals(0, store.importArchive(out.inputStream()))
        assertEquals(setOf(localId), store.memberIds(store.collections.value.single().id))
        assertEquals("Локальная заметка", store.find(localId)!!.note)
    }

    @Test fun creatingCollectionFromMaterialAddsItImmediately() {
        val id = store.saveUrl("https://example.com/material")
        store.createCollection("Читать позже", id)
        val collection = store.collections.value.single()
        assertEquals(1, collection.count)
        assertEquals(setOf(id), store.memberIds(collection.id))
    }

    @Test fun archivesWithSameAttachmentNameCanBeExportedAndRestoredTogether() {
        val name = "image.jpg"
        for (index in 1..2) {
            val bytes = byteArrayOf(index.toByte())
            val digest = java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it) }
            val attachment = JSONObject().put("id", "image-$index").put("fileName", name)
                .put("sha256", digest).put("byteSize", bytes.size)
            val record = JSONObject().put("id", "material-$index").put("title", "Material $index")
                .put("attachments", JSONArray().put(attachment))
            val document = JSONObject().put("format", "inspira-library").put("schemaVersion", 6)
                .put("entries", JSONArray().put(record))
            val payload = ByteArrayOutputStream().also { stream ->
                ZipOutputStream(stream).use { zip ->
                    zip.putNextEntry(ZipEntry("library.json"))
                    zip.write(document.toString().toByteArray())
                    zip.closeEntry()
                    zip.putNextEntry(ZipEntry("library-media/$name"))
                    zip.write(bytes)
                    zip.closeEntry()
                }
            }.toByteArray()
            assertEquals(1, store.importArchive(payload.inputStream()))
        }
        val payload = ByteArrayOutputStream().also { store.exportArchive(it) }.toByteArray()
        assertTrue(store.entries.value.all { it.attachments.single().text("fileName") == name })
        store.close()
        app.deleteDatabase("recovery-library.db")
        store = LibraryStore(app)
        assertEquals(2, store.importArchive(payload.inputStream()))
        assertEquals(setOf(1, 2), store.entries.value.map {
            store.localFile(it.attachments.single())!!.readBytes().single().toInt()
        }.toSet())
    }

    @Test fun resizedCopiesFromSameSourceUseInlineImageOnly() {
        val original = "https://media.ixbt.site/fit-in/1600x1200/ixbt-images/1/photo.png"
        val resized = "https://media.ixbt.site/1600x900/smart/jpeg/ixbt-images/1/photo.png"
        val inline = JSONObject().put("originUrl", original)
        assertTrue(sameReaderImage(inline, JSONObject().put("originUrl", resized)))
        assertFalse(sameReaderImage(inline, JSONObject().put("originUrl", resized.replace("/1/", "/2/"))))
    }

    @Test fun readerPrefersDirectVideoFallbackFromSourceList() {
        val page = extractPage(
            """<article><video><source src="/live.m3u8"><source src="/clip.mp4"></video></article>""",
            "https://example.com/post",
        )
        val block = page.blocks.objects().single()
        assertEquals("VIDEO", block.text("kind"))
        assertEquals("https://example.com/clip.mp4", block.text("embedOriginUrl"))
    }

    @Test fun transientMediaFailureRequestsRetryAndKeepsReadableText() = kotlinx.coroutines.runBlocking {
        val id = store.saveUrl("https://example.com/article")
        val page = """<article><p>Сохранённый абзац</p><img src="/photo.jpg"></article>""".toByteArray()
        val retry = applyImportedPage(store, store.find(id)!!, page, "text/html", "https://example.com/article") { _, _ ->
            throw java.net.SocketTimeoutException("Временная ошибка")
        }
        assertTrue(retry)
        assertEquals("Сохранённый абзац", store.find(id)!!.readerBody)
        assertEquals("PARTIAL", store.find(id)!!.state)
        store.requestImportRetry(id)
        assertEquals("QUEUED", store.find(id)!!.state)
    }
    @Test fun instagramCaptionIsNotRepeatedInHeading() {
        val url = "https://www.instagram.com/reel/CaptureExample/"
        val caption = "Первая строка\n\nВторая строка #тест"
        val page = extractPage("""
            <meta property="og:url" content="$url">
            <meta property="og:title" content="Автор on Instagram: &quot;$caption&quot;">
            <meta property="og:description" content="1 likes - author on June 17: &quot;$caption&quot;.">
        """.trimIndent(), url)
        assertEquals("Автор", page.title)
        assertEquals(caption, page.description)
    }

    @Test fun aPageRetainsAnIframeAndItsCaptionInReadingOrder() {
        val page = extractPage("""
            <article><p>До <strong>видео</strong><iframe src="https://www.youtube.com/embed/abcdefghijk"></iframe>после</p>
            <figure><img src="https://example.com/p.jpg"><figcaption>Подпись</figcaption></figure></article>
        """.trimIndent(), "https://example.com/a")
        val blocks = page.blocks.objects()
        assertEquals(listOf("PARAGRAPH", "EMBED", "PARAGRAPH", "IMAGE"), blocks.map { it.text("kind") })
        assertEquals("Подпись", blocks.last().text("caption"))
        assertEquals("До видео\n\nпосле", page.readable)
    }

    @Test fun existingSnapshotsStayPrivateAndRealPosterWinsAfterUpdate() {
        fun image(id: String) = JSONObject().put("id", id).put("sha256", id)
            .put("mimeType", "image/jpeg").put("role", "POSTER")
        val record = JSONObject().put("sourceUrl", "https://www.instagram.com/reel/CaptureExample/")
            .put("title", "Автор on Instagram: \"Текст поста\"")
            .put("attachments", JSONArray().put(image("snapshot")))
            .put("webPublication", JSONObject().put("previewKind", "METADATA_SNAPSHOT").put("previewAttachmentId", "snapshot"))
        var entry = LibraryEntry(record)
        assertNull(entry.cover)
        assertEquals("Автор", entry.readerTitle)
        assertEquals("Текст поста", entry.readerBody)
        assertTrue(galleryAssets(entry, null).isEmpty())
        mergePublication(record, JSONObject().put("description", "Текст поста"), JSONArray().put(image("real")))
        entry = LibraryEntry(record)
        assertEquals("real", entry.cover?.text("id"))
        assertEquals(2, entry.attachments.size)
    }

    @Test fun livePagesReplayFromSavedUrlToReaderAndOfflineVideo() = kotlinx.coroutines.runBlocking {
        val path = System.getenv("INSTA_READER_SAMPLE_DIR")
        org.junit.Assume.assumeTrue("Optional HTTP captures from the live check", path != null)
        val folder = java.io.File(requireNotNull(path))
        val sources = listOf(
            Triple("https://www.instagram.com/reel/DgEsIuyPyfM/", "ig-DgEsIuyPyfM.html", "UTF-8"),
            Triple("https://www.instagram.com/reel/Df7ftL_DvsE/", "ig-Df7ftL_DvsE.html", "UTF-8"),
            Triple("https://www.instagram.com/reel/DgrIRoNxfxF/", "ig-DgrIRoNxfxF.html", "UTF-8"),
            Triple("https://wroom.ru/news/19662", "wroom-native.html", "windows-1251"),
            Triple("https://t.me/ASupersharij/62786", "tg-62786.html", "UTF-8"),
            Triple("https://t.me/botcharov/20885", "tg-20885.html", "UTF-8"),
            Triple("https://lifehacker.ru/glavnye-gollivudskie-blokbastery-vysmeyali-v-novoj-komedii-kosmicheskie-yajca-2-trejler/",
                "lifehacker.html", "UTF-8"),
        )
        val ids = store.saveLinks(sources.map { it.first })
        for ((index, source) in sources.withIndex()) {
            val (url, filename, charset) = source
            val entry = store.find(ids[index])!!
            val telegramVideo = folder.resolve("telegram-clip.mp4")
            applyImportedPage(store, entry, folder.resolve(filename).readBytes(), "text/html; charset=$charset", url,
                downloadVideo = if (index == 4 && telegramVideo.isFile) { _ ->
                    val digest = hash(telegramVideo)
                    telegramVideo.copyTo(store.mediaRoot.resolve(digest))
                    JSONObject().put("id", "telegram-clip").put("role", "CONTENT").put("mimeType", "video/mp4")
                        .put("sha256", digest).put("fileName", "$digest.mp4").put("byteSize", telegramVideo.length())
                } else null) { _, _ ->
                throw java.io.IOException("No image requests during replay")
            }
            val saved = store.find(ids[index])!!
            assertEquals(url, saved.url)
            when (index) {
                in 0..2 -> {
                    assertTrue(saved.readerBody.isNotBlank())
                    assertFalse(saved.readerTitle.contains(" on Instagram:"))
                    assertFalse(sameReaderText(saved.readerTitle, saved.readerBody))
                    assertEquals("PARTIAL", saved.state)
                }
                3 -> {
                    assertTrue(saved.readerTitle.startsWith("Самую люксовую Ладу"))
                    assertTrue(saved.readerBlocks.size >= 3)
                }
                4 -> {
                    val block = saved.readerBlocks.single { it.text("kind") == "VIDEO" }
                    assertTrue(isDirectVideoUrl(block.text("embedOriginUrl")))
                    if (telegramVideo.isFile) {
                        assertEquals("telegram-clip", block.text("attachmentId"))
                        val file = store.localFile(galleryAssets(saved, "telegram-clip").single())!!
                        assertEquals(hash(telegramVideo), hash(file))
                    }
                }
                5 -> assertTrue(saved.readerBody.isNotBlank())
                6 -> assertTrue(saved.readerBlocks.any { it.text("kind") == "EMBED" && it.text("embedOriginUrl").contains("vk.ru/") })
            }
        }
        val clip = folder.resolve("flower.mp4")
        val digest = hash(clip)
        val videoId = store.saveUrl("https://example.com/public-demo")
        applyImportedPage(store, store.find(videoId)!!, "<article><video src='https://example.com/flower.mp4'></video></article>".toByteArray(),
            "text/html", "https://example.com/public-demo", downloadVideo = {
                clip.copyTo(store.mediaRoot.resolve(digest))
                JSONObject().put("id", "clip").put("role", "CONTENT").put("mimeType", "video/mp4")
                    .put("sha256", digest).put("fileName", "$digest.mp4").put("byteSize", clip.length())
            }) { _, _ -> error("No images in this sample") }
        store.close()
        store = LibraryStore(app)
        store.refresh()
        assertTrue(ids.all { store.find(it) != null })
        val video = store.find(videoId)!!
        assertEquals("READY", video.state)
        assertEquals("Видео", video.format)
        val attachment = galleryAssets(video, "clip").single()
        assertEquals("clip", video.readerBlocks.single().text("attachmentId"))
        assertEquals(digest, hash(store.localFile(attachment)!!))
    }
    private lateinit var app: Context
    private lateinit var store: LibraryStore
    @Before fun setup() { app=ApplicationProvider.getApplicationContext();app.deleteDatabase("recovery-library.db");java.io.File(app.filesDir,"library-media").deleteRecursively();store=LibraryStore(app) }
    @After fun finish() { store.close() }
    @Test fun syntheticArchiveImportsAllRecordsAndVerifiesAttachments() {
        SyntheticRecoveryLibrary.seed(store)
        assertEquals(SyntheticRecoveryLibrary.materialCount, store.entries.value.size)
        assertEquals(SyntheticRecoveryLibrary.attachmentCount, store.entries.value.sumOf { it.attachments.size })
        for(e in store.entries.value)for(a in e.attachments){val file=store.localFile(a)!!;assertEquals(a.text("sha256"),hash(file));assertEquals(a.optLong("byteSize"),file.length())}
        assertTrue(store.entries.value.any { it.web?.optJSONArray("readerBlocks")?.length()?.let { n -> n>10 }==true })
    }
    @Test fun replayPreservesPersonalNotesAndIntentionalDeletion() {
        SyntheticRecoveryLibrary.seed(store)
        val first = store.entries.value.first()
        store.edit(first.id) { it.put("note", "Личный вывод") }
        val deleted = store.entries.value.last()
        store.setDeleted(deleted.id, true)
        repeat(2) { SyntheticRecoveryLibrary.archive().inputStream().use { store.importArchive(it) } }
        assertEquals(SyntheticRecoveryLibrary.materialCount - 1, store.entries.value.size)
        assertEquals("Личный вывод", store.find(first.id)!!.note)
        assertNull(store.find(deleted.id))
    }
    @Test fun storeSurvivesCloseAndReopen() {
        val id=store.saveUrl("https://vc.ru/ai/123?utm_source=share");store.edit(id){it.put("note","Моя заметка");it.put("futureField",JSONObject().put("value",42))};store.close();store=LibraryStore(app);store.refresh()
        assertEquals("Моя заметка",store.find(id)!!.note);assertEquals(42,store.find(id)!!.json.getJSONObject("futureField").getInt("value"))
    }
    @Test fun sameUrlDoesNotCreateDuplicateOrOverwriteNote() {
        val id=store.saveUrl("https://vc.ru/ai/123?utm_source=share");store.edit(id){it.put("note","Моя заметка")}
        assertEquals(id,store.saveUrl("https://vc.ru/ai/123?utm_campaign=x"));assertEquals(1,store.entries.value.size);assertEquals("Моя заметка",store.find(id)!!.note)
    }
    @Test fun queryIsIdempotentAndYouTubeAliasesAgree() {
        val u="https://example.com/a%20b?q=x%2By&utm_source=test"
        assertEquals(canonicalUrl(u),canonicalUrl(canonicalUrl(u)))
        assertEquals(canonicalUrl("https://youtu.be/0IPtHBCqyVk?si=x"),canonicalUrl("https://www.youtube.com/watch?v=0IPtHBCqyVk&si=y"))
    }
    @Test fun sourceClassificationRequiresActualDomain() {
        assertEquals("Internet",sourceName("https://evilinstagram.com/x"));assertEquals("Instagram",sourceName("https://www.instagram.com/reel/x/"));assertEquals("VC",sourceName("https://vc.ru/ai/123"))
    }
    @Test fun sharePayloadRecoversUrlsFromTextHtmlDataAndClipData() {
        val intent = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, "Поделиться: https://www.instagram.com/reel/abc/?utm_source=share.")
            .putExtra(Intent.EXTRA_HTML_TEXT, "<a href=\"https://vc.ru/ai/42\">VC</a>")
            .setData(Uri.parse("https://t.me/channel/7"))
        assertEquals("https://www.instagram.com/reel/abc/?utm_source=share", extractSharedUrl(sharedPayloadText(intent)))
        assertTrue(sharedPayloadText(intent).contains("https://t.me/channel/7"))
    }

    @Test fun instagramAliasesAndManualOrganizationSurviveResave() {
        val raw = "https://www.instagram.com/reel/ExamplePost/?share=example"
        val id = store.saveLinks(listOf(raw), "Моя тема", listOf("#Метка", "метка")).single()
        val alias = "https://instagram.com/author/reels/ExamplePost"
        assertEquals(id, store.saveLinks(listOf(alias), tags = listOf("Избранное")).single())
        val entry = store.find(id)!!
        assertEquals(raw, entry.url)
        assertEquals("Моя тема", entry.topic)
        assertEquals(listOf("Метка", "Избранное"), entry.tags)
        assertEquals(setOf(id), store.search("Метка"))
        assertEquals(listOf("https://example.org/wiki/Java_(language)"),
            linksFromText("См. (https://example.org/wiki/Java_(language))."))
    }

    @Test fun replaysNineSuppliedPublicPagesThroughImportAndDatabase() = kotlinx.coroutines.runBlocking {
        val path = System.getenv("INSTA_TEST_HTML_DIR")
        org.junit.Assume.assumeTrue("Optional snapshots from the live source check", path != null)
        val links = requireNotNull(System.getenv("INSTA_TEST_LINKS")).lineSequence().toList()
        assertEquals(9, links.size)
        val ids = store.saveLinks(linksFromText(links.joinToString(", г, ")))
        assertEquals(9, ids.size)
        for ((index, id) in ids.withIndex()) {
            val saved = store.find(id)!!
            val bytes = java.io.File(path, "$index.html").readBytes()
            val page = extractPageBytes(bytes, "text/html; charset=UTF-8", saved.url)
            applyImportedPage(store, saved, bytes, "text/html; charset=UTF-8", saved.url) { _, _ ->
                throw java.io.IOException("No media requests during replay")
            }
            val result = store.find(id)!!
            println("source=${saved.sourceLabel()} index=$index text=${page.readable.length} caption=${page.description.length} cover=${page.cover != null} topic=${result.topic} tags=${result.tags.size} state=${result.state}")
            assertEquals(links[index], result.url)
            assertTrue("Unexpected auto tags for ${saved.url}", result.tags.isEmpty())
            if (index >= 5) assertTrue(page.readable.isNotBlank())
            if (index < 5) assertEquals("PARTIAL", result.state)
        }
        store.close()
        store = LibraryStore(app)
        store.refresh()
        assertEquals(ids.toSet(), store.entries.value.map { it.id }.toSet())
        assertEquals(listOf("Технологии", "Автомобили", "Кино", "Автомобили"), ids.drop(5).map { store.find(it)!!.topic })
        assertEquals(setOf(ids[6], ids[8]), store.search("Тест-драйв"))
    }
    @Test fun catalogPrioritizesSourceTitleAndKeepsDescriptionForLinkOnlyRecords() {
        val titled = LibraryEntry(JSONObject()
            .put("id", "titled")
            .put("sourceUrl", "https://example.com/titled")
            .put("title", "Полный заголовок публикации")
            .put("webPublication", JSONObject().put("description", "Краткий SEO-текст")))
        assertTrue(titled.hasCatalogTitle())
        assertFalse(showCatalogDescription(titled))
        assertEquals("Полный заголовок публикации", catalogTitle(titled))

        val linkOnly = LibraryEntry(JSONObject()
            .put("id", "link-only")
            .put("sourceUrl", "https://example.com/link-only")
            .put("title", "https://example.com/link-only")
            .put("webPublication", JSONObject().put("description", "Полное доступное описание без заголовка")))
        assertFalse(linkOnly.hasCatalogTitle())
        assertTrue(showCatalogDescription(linkOnly))
        assertEquals("Internet", catalogTitle(linkOnly))

        val longTitle = "Очень длинный\nзаголовок публикации для компактного каталога, который должен читаться без огромной карточки"
        assertEquals("Очень длинный заголовок публикации для компактного каталога, который должен читаться без огромной карточки", compactCatalogTitle(longTitle))
        assertTrue(catalogTitleFontSize(longTitle, 2) < catalogTitleFontSize("Короткий заголовок", 2))
        assertEquals(3, catalogTitleMaxLines(2))
        assertEquals(2, catalogTitleMaxLines(1))
    }
    @Test fun russianFullTextFindsPrivateNoteWithoutSqlInjection() {
        val id=store.saveUrl("https://example.com/post");store.edit(id){it.put("note","Заметка про архитектуру приложения")}
        assertTrue(id in store.search("архитектур"));store.search("\"'); DROP TABLE materials; --");assertNotNull(store.find(id))
    }
    @Test fun exportRestoreRetainsOriginalFieldsAndMedia() {
        SyntheticRecoveryLibrary.seed(store)
        val id = store.entries.value.first { it.attachments.isNotEmpty() }.id
        store.edit(id) {
            it.put("note", "Сохранить меня")
            it.put("unknownFuture", JSONObject().put("nested", true))
            it.getJSONArray("attachments").getJSONObject(0).remove("byteSize")
        }
        val bytes=ByteArrayOutputStream().also { store.exportArchive(it) }.toByteArray();store.close();app.deleteDatabase("recovery-library.db");java.io.File(app.filesDir,"library-media").deleteRecursively();store=LibraryStore(app)
        assertEquals(SyntheticRecoveryLibrary.materialCount, store.importArchive(bytes.inputStream()))
        assertEquals("Сохранить меня", store.find(id)!!.note)
        assertTrue(store.find(id)!!.json.getJSONObject("unknownFuture").getBoolean("nested"))
        assertEquals(SyntheticRecoveryLibrary.attachmentCount, store.entries.value.sumOf { it.attachments.size })
    }
    @Test fun collectionsAreSeparateFromTopicsAndSurviveBackup() {
        val id=store.saveUrl("https://example.com/collection");store.createCollection("Проект");val c=store.collections.value.single();store.setMembership(c.id,id,true)
        assertEquals("Без темы",store.find(id)!!.topic);assertEquals(setOf(id),store.memberIds(c.id));assertEquals(1,store.collections.value.single().count)
        val bytes=ByteArrayOutputStream().also{store.exportArchive(it)}.toByteArray();store.close();app.deleteDatabase("recovery-library.db");store=LibraryStore(app);store.importArchive(bytes.inputStream())
        assertEquals("Проект",store.collections.value.single().name);assertEquals(setOf(id),store.memberIds(c.id))
    }
    @Test fun backupRestoresDeletionAndCannotDeleteMoreRecentEdits() {
        val id=store.saveUrl("https://example.com/deleted");store.setDeleted(id,true)
        val bytes=ByteArrayOutputStream().also{store.exportArchive(it)}.toByteArray();store.close();app.deleteDatabase("recovery-library.db");store=LibraryStore(app);store.importArchive(bytes.inputStream());assertNull(store.find(id))
        store.saveUrl("https://example.com/deleted");store.edit(id){it.put("note","Новая правка")};Thread.sleep(2);store.importArchive(bytes.inputStream());assertEquals("Новая правка",store.find(id)!!.note)
    }
    @Test fun failedHashValidationCannotMutateExistingRecords() {
        val id=store.saveUrl("https://example.com/stable")
        val entry=JSONObject().put("id","corrupt").put("title","Broken").put("attachments",org.json.JSONArray().put(JSONObject().put("fileName","bad.jpg").put("sha256","a".repeat(64)).put("byteSize",1)))
        val doc=JSONObject().put("format","inspira-library").put("schemaVersion",6).put("entries",org.json.JSONArray().put(entry))
        val bytes=ByteArrayOutputStream().also{b->ZipOutputStream(b).use{z->z.putNextEntry(ZipEntry("library.json"));z.write(doc.toString().toByteArray());z.closeEntry();z.putNextEntry(ZipEntry("library-media/bad.jpg"));z.write(byteArrayOf(1));z.closeEntry()}}.toByteArray()
        assertTrue(runCatching{store.importArchive(bytes.inputStream())}.isFailure);assertNotNull(store.find(id));assertNull(store.find("corrupt"))
    }
    @Test fun articleExtractionRetainsOrderEmphasisAndLinksWithoutExecutingHtml() {
        val html="""<html><head><title>Тест</title></head><body><article><h1>Заголовок</h1><p>Текст <strong>важно</strong> <a href="/source">источник</a></p><ul><li>Пункт</li></ul><script>PRIVATE_SCRIPT</script><img src="/image.jpg"><blockquote>Цитата</blockquote></article></body></html>"""
        val p=extractPage(html,"https://example.com/post");assertFalse(p.readable.contains("PRIVATE_SCRIPT"));assertEquals(listOf("HEADING","PARAGRAPH","LIST_ITEM","IMAGE","QUOTE"),p.blocks.objects().map{it.text("kind")})
        val runs=p.blocks.getJSONObject(1).getJSONArray("runs").objects();assertTrue(runs.any{it.optBoolean("bold")});assertTrue(runs.any{it.text("href")=="https://example.com/source"})
    }
    @Test fun networkPolicyRejectsLocalAndSharedAddresses() {
        for(ip in listOf("127.0.0.1","10.1.2.3","192.168.1.1","169.254.169.254","100.64.0.1","::1","fc00::1"))assertFalse(ip,publicAddress(java.net.InetAddress.getByName(ip)))
        assertTrue(publicAddress(java.net.InetAddress.getByName("8.8.8.8")))
    }
    @Test fun undoAloneProtectsRecordFromOldDeletionArchive() {
        val id=store.saveUrl("https://example.com/undo");store.setDeleted(id,true);val bytes=ByteArrayOutputStream().also{store.exportArchive(it)}.toByteArray()
        store.setDeleted(id,false);store.importArchive(bytes.inputStream());assertNotNull(store.find(id))
    }
    @Test fun malformedEntryAndAttachmentArraysFailAtomically() {
        val id=store.saveUrl("https://example.com/existing")
        for(entries in listOf(org.json.JSONArray().put(42),org.json.JSONArray().put(JSONObject().put("id","bad").put("attachments","bad")))) {
            val doc=JSONObject().put("format","inspira-library").put("schemaVersion",6).put("entries",entries)
            assertTrue(runCatching{store.importArchive(archive("library.json",doc.toString().toByteArray()).inputStream())}.isFailure)
            assertNotNull(store.find(id));assertNull(store.find("bad"))
        }
    }
    @Test fun repeatedFetchKeepsAttachmentReferencesAndOriginalReader() {
        val old=JSONObject().put("id","old-image").put("sha256","a".repeat(64))
        val fresh=JSONObject().put("id","new-image").put("sha256","a".repeat(64))
        val original=JSONObject().put("readableText","Полная старая статья")
        val target=JSONObject().put("attachments",org.json.JSONArray().put(old)).put("webPublication",original)
        val web=JSONObject().put("readableText","Новая статья").put("readerBlocks",org.json.JSONArray().put(JSONObject().put("kind","IMAGE").put("attachmentId","new-image")))
        assertTrue(mergePublication(target,web,org.json.JSONArray().put(fresh)))
        assertEquals(1,target.getJSONArray("attachments").length());assertEquals("old-image",web.getJSONArray("readerBlocks").getJSONObject(0).text("attachmentId"))
        assertEquals("Полная старая статья",target.getJSONObject("webPublication").text("readableText"));assertEquals("Новая статья",target.getJSONArray("webPublicationVersions").getJSONObject(0).text("readableText"))
    }
    @Test fun extractorIncludesMediaInsideListsAndQuotesAndDirectText() {
        val page=extractPage("<article>Прямой текст <strong>важно</strong><ul><li>Пункт<img src='/list.jpg'></li></ul><blockquote>Цитата<img src='/quote.jpg'></blockquote></article>","https://example.com/a")
        assertTrue(page.readable.contains("Прямой текст"));assertEquals(2,page.blocks.objects().count{it.text("kind")=="IMAGE"})
        assertTrue(page.blocks.getJSONObject(0).getJSONArray("runs").objects().any{it.optBoolean("bold")})
    }
    @Test fun legacyCyrillicEncodingIsDecodedBeforeExtraction() {
        val html="<article><p>Русский текст в кодировке Windows</p></article>"
        val page=extractPageBytes(html.toByteArray(java.nio.charset.Charset.forName("windows-1251")),"text/html; charset=windows-1251","https://example.com/a")
        assertEquals("Русский текст в кодировке Windows",page.readable)
    }
    @Test fun codeIndentationAndInlineRunsRemainIntact() {
        val page=extractPage("<article><p>До <b>важного</b> после</p><pre><code>  x\n    y</code></pre><blockquote><p>A</p><p>B</p></blockquote></article>","https://example.com/a")
        assertTrue(page.readable.contains("До важного после"));assertTrue(page.readable.contains("  x\n    y"))
        assertEquals("A\nB\n",page.blocks.objects().last().getJSONArray("runs").objects().joinToString(""){it.text("text")})
    }
    @Test fun fullTextSearchExcludesDeletedMaterialsAndIndexesSource() {
        SyntheticRecoveryLibrary.seed(store)
        val item = store.entries.value.first { it.url.contains(SYNTHETIC_READER_HOST) }
        assertTrue(item.id in store.search("fixture reader"))
        store.setDeleted(item.id, true)
        assertFalse(item.id in store.search("fixture reader"))
        store.setDeleted(item.id, false)
        assertTrue(item.id in store.search("fixture reader"))
    }

    @Test fun galleryUsesOriginalMediaAndCanShowRequestedReaderImage() {
        val original = JSONObject().put("id", "1").put("mimeType", "image/jpeg").put("role", "CONTENT")
        val poster = JSONObject().put("id", "2").put("mimeType", "image/jpeg").put("role", "POSTER")
        val frame = JSONObject().put("id", "3").put("mimeType", "image/jpeg").put("role", "FRAME")
        val entry = LibraryEntry(JSONObject().put("attachments", JSONArray(listOf(original, poster, frame))))
        assertEquals(listOf("1"), galleryAssets(entry, "1").map { it.text("id") })
        assertEquals(listOf("2"), galleryAssets(entry, "2").map { it.text("id") })
    }

    private fun archive(name:String,content:ByteArray):ByteArray=ByteArrayOutputStream().also { b -> ZipOutputStream(b).use { it.putNextEntry(ZipEntry(name));it.write(content);it.closeEntry() } }.toByteArray()
    @Test fun traversalCannotWriteOutsideStaging() {
        val zip=archive("../escape.txt",byteArrayOf(1));assertTrue(runCatching { store.importArchive(zip.inputStream()) }.isFailure);assertFalse(java.io.File(app.cacheDir,"escape.txt").exists());assertTrue(store.entries.value.isEmpty())
    }
    @Test fun malformedRestoreKeepsExistingLibrary() {
        val id=store.saveUrl("https://example.com/a");val zip=archive("library.json","not json".toByteArray());assertTrue(runCatching { store.importArchive(zip.inputStream()) }.isFailure);assertNotNull(store.find(id))
    }
    @Test fun unsupportedFullProductArchiveDoesNotPretendSuccess() {
        val zip=archive("library.json",JSONObject().put("format","inspira-library").put("schemaVersion",8).put("entries",org.json.JSONArray()).toString().toByteArray())
        assertTrue(runCatching { store.importArchive(zip.inputStream()) }.isFailure)
    }
}
