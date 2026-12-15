package com.inspira.app.recovery

import android.content.Context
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LibrarySearchRankingTest {
    private lateinit var context: Context
    private lateinit var store: LibraryStore

    @Test fun duplicateHeadingsRetainHtmlAndWhitespaceSemantics() {
        assertTrue(sameReaderText(" О\n  лесах", "О&nbsp;лесах"))
        assertTrue(sameReaderText("x&amp;y", "x&y"))
        assertTrue(sameReaderText("&#x41;BC", "ABC"))
        assertFalse(sameReaderText("&nbsp;", "&nbsp;"))
        assertFalse(sameReaderText("Публикация о лесе", "Путешествие " + "по лесу ".repeat(500)))
        assertFalse(sameReaderText("Текст", "Текст 2"))
    }

    @Before fun openStore() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase("recovery-library.db")
        store = LibraryStore(context)
    }

    @After fun closeStore() {
        store.close()
        context.deleteDatabase("recovery-library.db")
    }

    private fun add(id: String, title: String, savedAt: Long, body: String = "", note: String = "",
        tags: List<String> = emptyList(), topic: String? = null): String {
        val material = JSONObject().put("id", id).put("title", title).put("savedAt", savedAt)
            .put("sourceUrl", "https://example.org/$id").put("originalText", body).put("note", note)
            .put("tags", JSONArray(tags)).put("state", "READY")
        if (topic != null) material.put("topic", topic).put("recoveryTopicEdited", true)
        store.upsert(LibraryEntry(material))
        return id
    }

    @Test fun exactRussianTitleRanksAheadOfRecentMentionsAndSearchScopeIsRespected() {
        val exact = add("exact", "Пляжи Таиланда", 10)
        val titlePhrase = add("title", "Уединённые пляжи Таиланда на карте", 20)
        val note = add("note", "Планы на отпуск", 30, note = "В марте — пляжи Таиланда и два города.")
        val body = add("body", "Отчёт", 40,
            body = "Длинное вступление из разных слов. ".repeat(25) + "Собрали пляжи Таиланда и соседних стран.")
        val scattered = add("scattered", "Таиланда", 50, body = "У этих пляжей есть кафе.", note = "Пляжи песчаные")

        val hits = store.rankedSearch("ПЛЯЖИ Таиланда")
        assertEquals(listOf(exact, titlePhrase, note, body, scattered), hits.map { it.entry.id })
        assertEquals(listOf(LibrarySearchField.Title, LibrarySearchField.Title, LibrarySearchField.Note,
            LibrarySearchField.Text, LibrarySearchField.Mixed), hits.map { it.field })
        assertNull(hits[0].snippet)
        assertTrue(hits[2].snippet.orEmpty().contains("пляжи Таиланда"))
        assertTrue(hits[3].snippet.orEmpty().startsWith("… "))
        assertTrue(hits[3].snippet.orEmpty().contains("пляжи Таиланда"))
        assertEquals(listOf(note, body), store.rankedSearch("пляжи Таиланд", setOf(body, note)).map { it.entry.id })
        assertTrue(store.rankedSearch("пляжи Таиланда", emptySet()).isEmpty())
        assertEquals(hits.map { it.entry.id }.toSet(), store.search("Пляжи Таиланда"))
    }

    @Test fun structuredFieldsAndActiveOcrExplainHitsWithoutRevealingSupersededText() {
        val tag = add("tag", "Закладки", 10, tags = listOf("Экономия"))
        val topic = add("topic", "Путеводитель", 20, topic = "Скандинавия")
        val image = add("image", "Изображение", 30, body = "Скрываемый фрагмент статьи")
        val bytes = context.cacheDir.resolve("ranked-photo.tmp").apply { writeText("image fixture") }
        val digest = hash(bytes)
        bytes.copyTo(store.mediaRoot.resolve(digest), overwrite = true)
        val asset = JSONObject().put("id", "ranked-photo").put("sha256", digest).put("role", "CONTENT")
            .put("mimeType", "image/png").put("byteSize", bytes.length())
        store.attachFiles(image, listOf(asset))
        store.saveMediaOcr(image, asset, "Подлинный транскрипт", editedText = "Подтверждённый транскрипт документа.")

        assertEquals(LibrarySearchField.Tag, store.rankedSearch("экономия").single().field)
        assertEquals(tag, store.rankedSearch("экономия").single().entry.id)
        assertEquals(LibrarySearchField.Topic, store.rankedSearch("скандинав").single().field)
        assertEquals(topic, store.rankedSearch("скандинав").single().entry.id)
        val scan = store.rankedSearch("подтверждённый транскрипт").single()
        assertEquals(LibrarySearchField.Ocr, scan.field)
        assertTrue(scan.snippet.orEmpty().startsWith("Подтверждённый транскрипт"))
        assertTrue(store.rankedSearch("подлинный транскрипт").isEmpty())
        store.hideMedia(image, "ranked-photo")
        assertTrue(store.rankedSearch("подтверждённый транскрипт").isEmpty())
        store.setReaderBody(image, "")
        assertTrue(store.rankedSearch("Скрываемый фрагмент").isEmpty())
        store.setDeleted(topic, true)
        assertTrue(store.rankedSearch("скандинав").isEmpty())
        store.setDeleted(topic, false)
        assertEquals(topic, store.rankedSearch("скандинав").single().entry.id)
    }

    @Test fun longerTokensLowerInTitleRankAndUserPunctuationRemainsLiteral() {
        val full = add("full", "Café", 1)
        val prefix = add("prefix", "Cafeteria", 2, body = "Cafe в примере")
        assertEquals(listOf(full, prefix), store.rankedSearch("«cafe»").map { it.entry.id })
        assertTrue(store.rankedSearch("'); DROP TABLE materials; --").isEmpty())
        assertTrue(store.rankedSearch("...").isEmpty())
        assertEquals(setOf(full, prefix), store.search("..."))
        assertEquals(listOf(7..10), librarySearchHighlights("Слово: Café", "cafe"))
    }

    @Test fun limitedTitlePreviewMatchesFullRankingAheadOfNewerBodyAndScatteredTitleHits() {
        add("body", "Прогулка", 100, body = "Кафе Москвы")
        add("scattered-title", "Кафе в центре Москвы", 90)
        add("prefix", "Кафедра Москвы", 80)
        add("phrase", "Рейтинг кафе Москвы", 20)
        add("older-exact", "Кафе Москвы", 10)
        add("b", "Кафе Москвы", 11)
        add("a", "Кафе Москвы", 11)
        val terms = librarySearchTerms("«КАФЕ Москвы»")
        val entries = store.entries.value
        fun preview(limit: Int) = rankLibraryTitlePreview(entries.asSequence(), terms, limit) {}
        assertEquals(listOf("a", "b", "older-exact", "phrase", "prefix"), preview(99).map { it.entry.id })
        assertEquals(store.rankedSearch("«КАФЕ Москвы»").take(3).map { it.entry.id }, preview(3).map { it.entry.id })
        assertTrue(preview(3).all { it.field == LibrarySearchField.Title && it.snippet == null })
        assertTrue(preview(0).isEmpty())
    }

    @Test fun titlePreviewUsesNormalizedDisplayedTitleAndChecksCancellation() {
        add("accent", "Café Меню", 1)
        val instagram = store.saveUrl("https://www.instagram.com/p/PreviewLegacy/")
        store.edit(instagram) {
            it.put("title", "Автор on Instagram: \"Секретный абзац\"").put("recoveryReadingText", "")
        }
        val entries = store.entries.value
        fun preview(query: String) = rankLibraryTitlePreview(entries.asSequence(), librarySearchTerms(query), 24) {}
        assertEquals(listOf("accent"), preview("cafe МЕН").map { it.entry.id })
        assertTrue(preview("секретный абзац").isEmpty())
        assertEquals(listOf(instagram), preview("автор").map { it.entry.id })
        assertTrue(preview("...").isEmpty())
        assertThrows(IllegalStateException::class.java) {
            rankLibraryTitlePreview(entries.asSequence(), librarySearchTerms("cafe"), 24) { error("cancelled") }
        }
    }

    @Test fun oldInstagramIndexCannotSurfaceAnOverriddenCaptionAsATitle() {
        val id = store.saveUrl("https://www.instagram.com/p/RankedLegacy/")
        store.edit(id) {
            it.put("title", "Автор on Instagram: \"Секретный абзац\"")
                .put("recoveryReadingText", "")
        }
        // Simulate the raw title indexed by earlier releases while the reader shows just the author.
        store.writableDatabase.execSQL("UPDATE material_fts SET title=? WHERE id=?",
            arrayOf("Автор on Instagram: Секретный абзац", id))
        assertTrue(store.rankedSearch("секретный абзац").isEmpty())
        assertEquals(LibrarySearchField.Title, store.rankedSearch("автор").single().field)
        store.edit(id) { it.put("note", "Я отредактировал материал") }
        assertTrue(store.search("секретный абзац").isEmpty())
    }
}
