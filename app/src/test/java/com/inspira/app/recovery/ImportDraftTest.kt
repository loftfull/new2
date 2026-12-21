package com.inspira.app.recovery

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ImportDraftTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun confirmedDuplicateAliasesKeepOriginalIdAndDoNotChangeOrganization() {
        LibraryStore(context).use { store ->
            val raw = "https://www.youtube.com/shorts/AbCdEfGhI01?si=original"
            val second = "https://youtu.be/AbCdEfGhI01"
            val id = store.saveLinks(listOf(raw), topic = "Бизнес", tags = listOf("Первый")).single()
            assertEquals(id, store.findImportLink(second)?.id)
            val a = store.createCollection("Личные")
            val b = store.createCollection("Работа")
            val duplicate = assertThrows(DuplicateImportException::class.java) {
                store.saveLinks(listOf(second), "Кино", listOf("Второй"), collectionIds = setOf(a),
                    importEdits = ImportEdits(title = "Подмена"), preserveExisting = true, requireNew = true)
            }
            assertEquals(id, duplicate.materialId)
            assertTrue(store.collectionsFor(id).isEmpty())
            store.addImportCollections(id, setOf(a, b))
            assertEquals(setOf(a, b), store.collectionsFor(id))
            assertEquals("Бизнес", store.find(id)?.topic)
            assertEquals(raw, store.find(id)?.url)
            assertEquals(listOf("Первый"), store.find(id)?.manualTags)
        }
    }

    @Test fun userExplicitlyChoosesInboxAndEmptyTagsBeforeWorkerRuns() {
        LibraryStore(context).use { store ->
            val a = store.createCollection("Первый проект")
            val b = store.createCollection("Второй проект")
            val id = store.saveLinks(listOf("https://example.invalid/article?utm_source=app"), "Без темы",
                collectionIds = setOf(a, b), importEdits = ImportEdits("Заголовок", "Приватная заметка", true,
                    ImportAiState.MANUALLY_CORRECTED)).single()
            assertTrue(store.editImport(id, 0) { payload ->
                payload.applyAutomaticOrganization(organizeLink("", "ChatGPT AI нейросети"))
            })
            val entry = requireNotNull(store.find(id))
            assertEquals("Без темы", entry.topic)
            assertEquals("Заголовок", entry.readerTitle)
            assertEquals("Приватная заметка", entry.note)
            assertTrue(entry.automaticTags.isEmpty())
            assertEquals("MANUALLY_CORRECTED", entry.json.text("recoveryImportAi"))
            assertEquals(setOf(a, b), store.collectionsFor(id))
            LibraryStore(context, projectId = "10000000-0000-4000-8000-000000000100").use { assertNull(it.find(id)) }
        }
    }

    @Test fun repeatedLocalBatchIsReportedWithoutChangingOriginal() {
        LibraryStore(context).use { store ->
            val assets = JSONArray().put(JSONObject().put("sha256", "0".repeat(64)).put("mimeType", "image/png").put("role", "CONTENT"))
                .put(JSONObject().put("sha256", "1".repeat(64)).put("mimeType", "application/pdf").put("role", "CONTENT"))
            val original = store.saveSharedContent("", assets, "Наука", preventDuplicateFiles = true)
            val exception = assertThrows(DuplicateImportException::class.java) {
                store.saveSharedContent("", JSONArray(assets.objects().reversed()), "Бизнес", preventDuplicateFiles = true)
            }
            assertEquals(original, exception.materialId)
            assertEquals("Наука", store.find(original)?.topic)
        }
    }

    @Test fun modelResultAllowsAbstentionAndRejectsNoncatalogKeys() {
        val catalog = listOf("Наука", "Спорт")
        val abstention = parseImportSuggestion("""{"title":null,"topic":null,"collections":[],"tags":[]}""", catalog, emptyList())
        assertNull(abstention.topic)
        val result = parseImportSuggestion("""{"title":"Физика","topic":0,"collections":[],"tags":["оптика","youtube","example.com","видео"]}""",
            catalog, emptyList())
        assertEquals("Наука", result.topic)
        assertEquals(listOf("оптика"), result.tags)
        assertThrows(IllegalStateException::class.java) {
            parseImportSuggestion("""{"title":null,"topic":999,"collections":[],"tags":[]}""", catalog, emptyList())
        }
    }

    @Test fun linkAndFileImportStoreOnlyConfirmedTagsAndKeepOriginalHashtags() {
        LibraryStore(context).use { store ->
            val url = "https://www.instagram.com/reel/ConfirmedImportTags/"
            val caption = "Работа с ChatGPT и DeepSeek.\n\n#Разработка #fyp"
            val entryId = store.saveLinks(listOf(url), tags = listOf("Моя метка", "Instagram"),
                sharedText = "$caption\n$url", importEdits = ImportEdits(semanticTagsOnly = true)).single()
            val proposal = organizeLink(url, description = caption)
            assertTrue(store.editImport(entryId, 0) { record -> record.applyAutomaticOrganization(proposal) })
            val entry = requireNotNull(store.find(entryId))
            assertEquals(listOf("Моя метка", "Instagram"), entry.tags)
            assertTrue(entry.json.optBoolean(ConfirmedImportTagsKey))
            assertFalse(entry.json.has("recoveryAutoTags"))
            assertTrue(entry.sharedCaption.contains(caption))
            assertEquals(listOf("#Разработка", "#fyp"), importSourceHashtags(caption))

            val fileId = store.saveSharedContent(caption, JSONArray().put(JSONObject().put("id", "photo")
                .put("mimeType", "image/png").put("role", "CONTENT")))
            val fileEntry = requireNotNull(store.find(fileId))
            assertEquals(emptyList<String>(), fileEntry.tags)
            assertEquals(caption, fileEntry.json.text("originalText"))
            assertTrue(fileEntry.json.optBoolean(ConfirmedImportTagsKey))
            assertFalse(fileEntry.json.has("recoveryAutoTags"))
        }
    }

    @Test fun previewKeepsCaptionAndUsesOnlyKnownPublicationMetadata() {
        val caption = "#Первый\nИнструкция по работе с камерой.\n\n#второй #ВТОРОЙ"
        assertEquals("", importPreviewTitle("Автор", "Автор", caption, "Instagram"))
        assertEquals("", importPreviewTitle("Reel из Instagram", "Автор", "#теги", "Instagram"))
        assertEquals("", importPreviewTitle("Инструкция по работе с камерой.", "Автор",
            "Инструкция по работе с камерой.\nВторая строка.", "Instagram"))
        assertEquals("Настройка объектива", importPreviewTitle("Настройка объектива", "Автор", caption, "Instagram"))
        assertEquals(listOf("#Первый", "#второй"), importSourceHashtags(caption))
        assertEquals("2026-04-03", importPublicationDate("2026-04-03T23:59:14-06:00"))
        assertEquals("", importPublicationDate("вчера"))
        assertEquals(2 to 1, importExpectedMedia("Карусель", 3, listOf("IMAGE", "VIDEO", "IMAGE")))
        assertEquals(null to null, importExpectedMedia("Карусель", 3, listOf("IMAGE", "VIDEO")))
        assertEquals(listOf("Камера", "Субтитры"), importLocalTagSuggestions("", "", caption, "",
            catalog = listOf("оборудование", "Камера", "Субтитры", "fyp"),
            additionalEvidence = listOf("Камера и субтитры: практическая инструкция")))
    }

    @Test fun duplicateCaptionStaysReadableAndManualTitleMayBeEmpty() {
        val caption = "Текст сохранённой публикации"
        val record = JSONObject().put("sourceUrl", "https://www.instagram.com/reel/ExampleVideo/")
            .put("title", caption).put("recoveryTitleOrigin", "fallback")
            .put("webPublication", JSONObject().put("description", caption).put("readableText", caption)
                .put("author", "Studio").put("authorUrl", "https://www.instagram.com/studio.id/?from=embed"))
        val imported = LibraryEntry(record)
        assertEquals("", catalogTitle(imported))
        assertEquals(caption, imported.readerBody)
        assertEquals("https://www.instagram.com/studio.id/", imported.authorProfileUrl())
        record.put("title", "").put("recoveryTitleOrigin", "user")
        assertEquals("", catalogTitle(LibraryEntry(record)))
        assertEquals(caption, LibraryEntry(record).readerBody)
    }

    @Test fun authorProfileUsesTheVerifiedPlatformAndPostHandle() {
        assertEquals("https://x.com/studio", authorProfileFromPost("https://twitter.com/studio/status/123", "X"))
        assertEquals("https://t.me/studio", authorProfileFromPost("https://t.me/s/studio/123", "Telegram"))
        assertEquals("https://www.youtube.com/@studio", normalizeAuthorProfile("https://youtube.com/@studio?feature=share", "YouTube"))
        assertEquals(null, normalizeAuthorProfile("https://instagram.com.example.net/studio", "Instagram"))
        assertEquals(null, normalizeAuthorProfile("https://instagram.com/reel/ExampleVideo/", "Instagram"))
        assertEquals(null, authorProfileFromPost("https://www.instagram.com/reel/ExampleVideo/", "Instagram"))
    }

    @Test fun instagramLoginPageDoesNotProduceAReelPreview() {
        val url = "https://www.instagram.com/reel/ExampleVideo/"
        val login = """<html><head><title>Instagram</title>
            <link rel="canonical" href="https://www.instagram.com/accounts/login/"></head>
            <body>Log in to Instagram</body></html>"""
        val page = extractImportPreviewPage(login.toByteArray(), "text/html; charset=utf-8", url, url)
        assertNull(buildImportPreview(url, page))
        val genericHeading = login.replace("https://www.instagram.com/accounts/login/", url)
            .replace("<title>Instagram</title>", """<meta property="og:title" content="Instagram">""")
        val genericPage = extractImportPreviewPage(genericHeading.toByteArray(), "text/html; charset=utf-8", url, url)
        assertNull(buildImportPreview(url, genericPage))
        assertNull(buildImportPreview(url, page, InstagramPublicMedia("", "", "", 0, emptyList(), restricted = true)))
    }

    @Test fun instagramPreviewUsesVerifiedCarouselOverReelRouteAndKeepsAuthorCaption() {
        val url = "https://www.instagram.com/reel/ExampleCarousel/"
        val page = ExtractedPage("", "", JSONArray(), "", null, url, instagramKind = "VIDEO")
        val caption = "Описание эксперимента.\n#Физика"
        val embed = InstagramPublicMedia("Автор", caption, "CAROUSEL", 2, listOf(
            InstagramAsset("IMAGE", "https://example.com/photo.jpg"),
            InstagramAsset("VIDEO", "https://example.com/clip.mp4"),
        ))
        val preview = requireNotNull(buildImportPreview(url, page, embed))
        assertEquals("Карусель", preview.kind)
        assertEquals("Автор", preview.author)
        assertEquals(caption, preview.originalCaption)
        assertEquals(listOf("#Физика"), preview.hashtags)
        assertEquals(1, preview.imageCount)
        assertEquals(1, preview.videoCount)
    }

    @Test fun instagramTitleSeparatesAuthorFromCaptionWithoutAnEmbed() {
        val url = "https://www.instagram.com/p/ExampleCaption/"
        val html = """<html><head><meta property="og:url" content="$url">
            <meta property="og:title" content="Лаборатория on Instagram: &quot;Практический эксперимент #Физика&quot;">
            </head></html>"""
        val page = extractImportPreviewPage(html.toByteArray(), "text/html; charset=utf-8", url, url)
        val preview = requireNotNull(buildImportPreview(url, page))
        assertEquals("Лаборатория", preview.author)
        assertEquals("", preview.title)
        assertEquals("Практический эксперимент #Физика", preview.description)
        assertEquals(listOf("#Физика"), preview.hashtags)
    }

    @Test fun aPosterAloneDoesNotChangeTheReelToAPhoto() {
        val url = "https://www.instagram.com/reel/ExamplePoster/"
        val poster = InstagramAsset("IMAGE", "https://example.com/thumbnail.jpg")
        val reel = InstagramPublicMedia("Автор", "Описание ролика", "PHOTO", 1, listOf(poster), "reel")
        val photo = reel.copy(permalinkRoute = "p")
        assertEquals("Reels", buildImportPreview(url, null, reel)?.kind)
        assertEquals("Фото", buildImportPreview(url, null, photo)?.kind)
    }

    @Test fun aRejectedInstagramPageCannotSupplyTheDateOfAnEmbed() {
        val url = "https://www.instagram.com/reel/ExampleCurrent/"
        val html = """<html><head><meta property="og:url" content="https://www.instagram.com/p/A_DifferentPost/">
            <meta property="og:title" content="Автор другого поста">
            <meta property="article:published_time" content="2026-12-01">
            <meta property="og:video:duration" content="123"></head></html>"""
        val foreign = extractImportPreviewPage(html.toByteArray(), "text/html; charset=utf-8", url, url)
        val embed = InstagramPublicMedia("Автор", "Описание настоящего ролика.", "VIDEO", 1, emptyList())
        val preview = requireNotNull(buildImportPreview(url, foreign, embed))
        assertEquals("", preview.publishedAt)
        assertNull(preview.durationMs)
        assertEquals("Автор", preview.author)
    }

    @Test fun currentPublicResponsesProduceArticleContentAndRejectInstagramLoginShell() {
        val folder = System.getenv("KH_CURRENT_PUBLIC_RESPONSES")
        org.junit.Assume.assumeTrue("Optional response fixtures from the live source check", folder != null)
        val fixtures = java.io.File(requireNotNull(folder))
        val instagram = "https://www.instagram.com/p/Df_7Qn1KBJe/"
        val reelsAlias = "https://www.instagram.com/reel/Df_7Qn1KBJe/"
        val instagramResponse = fixtures.resolve("instagram-user-post.response").readBytes()
        for (url in listOf(instagram, reelsAlias)) {
            val page = extractImportPreviewPage(instagramResponse, "text/html; charset=utf-8", instagram, url)
            val embed = instagramEmbedMedia(fixtures.resolve("instagram-user-embed.response").readText(),
                instagram + "embed/captioned/", url)
            assertNull(buildImportPreview(url, page, embed))
        }

        val article = "https://practicum.yandex.ru/blog/prompty-dlya-deepseek/"
        val body = fixtures.resolve("practicum.response").readBytes()
        val preview = requireNotNull(buildImportPreview(article, extractImportPreviewPage(body, "text/html; charset=utf-8", article, article)))
        assertTrue(preview.title.contains("DeepSeek"))
        assertTrue(preview.description.isNotBlank())
        assertEquals("Статья", preview.kind)
    }

    @Test fun articlePreviewUsesReadableTextWhenPublisherDidNotSupplyDescription() {
        val url = "https://example.com/article"
        val text = "Подробный текст статьи о разработке Android."
        val page = ExtractedPage("Инструкция", "", JSONArray(), text, null, url, author = "Автор")
        val preview = requireNotNull(buildImportPreview(url, page))
        assertEquals("Статья", preview.kind)
        assertEquals(text, preview.description)
        assertEquals("", preview.originalCaption)
        LibraryStore(context).use { store ->
            val id = store.saveLinks(listOf(url), importEdits = ImportEdits(sourcePreview = preview)).single()
            val entry = requireNotNull(store.find(id))
            assertEquals(text, entry.readerBody)
            val reopened = entry.asImportPreview(store)
            assertEquals(text, reopened.description)
            assertEquals("", reopened.originalCaption)
            assertTrue(reopened.hashtags.isEmpty())
        }
    }

    @Test fun duplicateOnlyAndTrashedImportsKeepExistingMaterialsAndMembership() {
        LibraryStore(context).use { store ->
            val first = "https://example.invalid/already-here"
            val second = "https://example.invalid/also-here"
            val trash = "https://example.invalid/in-trash"
            val active = store.saveUrl(first)
            store.saveUrl(second)
            val deleted = store.saveUrl(trash)
            store.setDeleted(deleted, true)
            val edits = ImportEdits(title = "Другой заголовок", note = "Новая заметка")
            val target = store.createCollection("Цель")

            val single = assertThrows(DuplicateImportException::class.java) {
                store.saveLinks(listOf(first), importEdits = edits, preserveExisting = true)
            }
            assertEquals(active, single.materialId)
            assertThrows(IllegalStateException::class.java) {
                store.saveLinks(listOf(first, second), collectionIds = setOf(target), importEdits = edits, preserveExisting = true)
            }
            assertThrows(IllegalStateException::class.java) {
                store.saveLinks(listOf(first, trash), collectionIds = setOf(target), importEdits = edits, preserveExisting = true)
            }
            assertTrue(store.memberIds(target).isEmpty())
            assertTrue(store.find(active)?.note.orEmpty().isEmpty())
            assertNull(store.find(deleted))

            assertEquals(listOf(active), store.saveLinks(listOf(first), preserveExisting = true, allowExistingOnly = true))
            assertEquals(deleted, store.saveUrl(trash))
            assertNotNull(store.find(deleted))
        }
    }

    @Test fun anOriginalRedirectAddressIsSavedSeparatelyFromItsResolvedMaterial() {
        LibraryStore(context).use { store ->
            val article = "https://example.invalid/article"
            val original = "https://news.google.com/articles/Example?hl=ru"
            val id = store.saveLinks(listOf(article), importEdits = ImportEdits(originalInputUrl = original)).single()
            val entry = requireNotNull(store.find(id))
            assertEquals(article, entry.url)
            assertEquals(original, entry.json.text("recoveryInputUrl"))
            val same = "https://example.invalid/same"
            val sameId = store.saveLinks(listOf(same), importEdits = ImportEdits(originalInputUrl = same)).single()
            assertFalse(requireNotNull(store.find(sameId)).json.has("recoveryInputUrl"))
        }
    }

}
