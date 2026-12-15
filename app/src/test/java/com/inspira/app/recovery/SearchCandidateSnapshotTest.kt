package com.inspira.app.recovery

import android.content.ContentValues
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.util.Locale
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SearchCandidateSnapshotTest {
    private lateinit var context: Context
    private lateinit var store: LibraryStore

    @Before fun open() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase(libraryDatabaseName(""))
        store = LibraryStore(context)
    }

    @After fun close() = store.close()

    @Test fun indexedCandidatesReuseLoadedEntriesAndMatchDetachedAndTransactionalReads() {
        val exact = add("exact", "Курс фотографии", 10)
        val article = add("text", "Уроки выходного дня", 20, "Хороший курс фотографии")
        val hidden = add("hidden", "Лучший курс фотографии", 30)
        store.setDeleted(hidden, true)
        val first = store.rankedSearch("курс фотографии")
        assertEquals(listOf(exact, article), first.map { it.entry.id })
        assertSame(store.entries.value.first { it.id == exact }, first.first().entry)

        LibraryStore(context).use { detached ->
            assertTrue(detached.entries.value.isEmpty())
            assertEquals(signatures(first), signatures(detached.rankedSearch("курс фотографии")))
            assertEquals(listOf(exact), detached.rankedTitlePreview("курс фотографии").map { it.entry.id })
        }

        val db = store.writableDatabase
        db.beginTransaction()
        try {
            store.edit(exact) { it.put("title", "Настройки камеры") }
            assertEquals(listOf(article), store.rankedSearch("курс фотографии").map { it.entry.id })
            assertEquals(listOf(exact), store.rankedTitlePreview("настройки камеры").map { it.entry.id })
            assertEquals("Курс фотографии", store.entries.value.first { it.id == exact }.title)
        } finally {
            db.endTransaction()
        }
        assertEquals(signatures(first), signatures(store.rankedSearch("курс фотографии")))
        store.edit(exact) { it.put("title", "Настройки камеры") }
        assertEquals(listOf(article), store.rankedSearch("курс фотографии").map { it.entry.id })
        assertEquals(listOf(exact), store.rankedSearch("настройки камеры").map { it.entry.id })
    }

    @Test fun previewUsesTitleMatchesHonorsScopeAndNeverSurfacesAStaleCaption() {
        val exact = add("exact", "Курс фотографии", 10)
        val phrase = add("phrase", "Новый курс фотографии", 20)
        add("text", "Идеи для выходных", 30, "Курс фотографии")
        val stale = store.saveUrl("https://www.instagram.com/p/OldSearchCaption/")
        store.edit(stale) {
            it.put("title", "Автор on Instagram: \"Курс фотографии\"")
                .put("recoveryReadingText", "")
        }
        store.writableDatabase.execSQL("UPDATE material_fts SET title=? WHERE id=?",
            arrayOf("Автор on Instagram: Курс фотографии", stale))

        assertEquals(listOf(exact), store.rankedTitlePreview("курс фотографии", limit = 1).map { it.entry.id })
        assertEquals(listOf(phrase), store.rankedTitlePreview("курс фото", setOf(phrase, stale)).map { it.entry.id })
        assertEquals(listOf(exact, phrase), store.rankedTitlePreview("курс фотографии").map { it.entry.id })
        assertFalse(store.rankedSearch("курс фотографии").any { it.entry.id == stale })
        assertTrue(store.rankedTitlePreview("...", limit = 1).isEmpty())
    }

    @Test fun optionalBroadSearchBenchmarkComparesIndexedSnapshotWithColdStore() {
        assumeTrue(System.getenv("INSTA_SEARCH_BENCHMARK") == "1")
        val commonBody = "Публикация. Маршрут через лес. " + "Описание и детали места сохранены в библиотеке. ".repeat(80)
        val db = store.writableDatabase
        db.beginTransaction()
        try {
            repeat(10_000) { index ->
                val id = "candidate-$index"
                val title = if (index % 50 == 0) "Маршрут через лес $index" else "Публикация $index"
                val body = "$commonBody Материал $index"
                val payload = JSONObject().put("id", id).put("title", title)
                    .put("originalText", body).put("savedAt", index).toString()
                db.insertOrThrow("materials", null, ContentValues().apply {
                    put("id", id)
                    put("payload", payload)
                })
                db.execSQL("INSERT INTO material_fts(id,title,body) VALUES(?,?,?)", arrayOf(id, title, body))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        store.refresh()
        LibraryStore(context).use { detached ->
            fun median(expectedSize: Int, action: () -> List<LibrarySearchHit>): Double {
                assertEquals(expectedSize, action().size)
                return List(5) {
                    val begin = System.nanoTime()
                    val hits = action()
                    val elapsed = System.nanoTime() - begin
                    assertEquals(expectedSize, hits.size)
                    elapsed / 1e6
                }.sorted()[2]
            }
            val previewMs = median(24) { store.rankedTitlePreview("маршрут через лес") }
            val snapshotMs = median(10_000) { store.rankedSearch("маршрут через лес") }
            val detachedMs = median(10_000) { detached.rankedSearch("маршрут через лес") }
            println("search: 10000 matches; median title preview %.2f ms, snapshot rank %.2f ms, cold payload rank %.2f ms"
                .format(Locale.ROOT, previewMs, snapshotMs, detachedMs))
        }
    }

    private fun add(id: String, title: String, savedAt: Long, body: String = ""): String {
        store.upsert(LibraryEntry(JSONObject().put("id", id).put("title", title)
            .put("sourceUrl", "https://example.org/$id").put("originalText", body).put("savedAt", savedAt)))
        return id
    }

    private fun signatures(hits: List<LibrarySearchHit>) =
        hits.map { Triple(it.entry.id, it.field, it.snippet) }
}
