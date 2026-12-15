package com.inspira.app.recovery

import android.content.ContentValues
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CatalogSnapshotTest {
    private lateinit var context: Context
    private lateinit var store: LibraryStore

    @Before fun open() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase(libraryDatabaseName(""))
        store = LibraryStore(context)
    }

    @After fun close() = store.close()

    @Test fun committedImportRefreshesOneEntryAndOnlyMatchingCollections() {
        val later = store.saveLinks(listOf("https://example.org/later"), topic = "Материалы").single()
        val incoming = store.saveLinks(listOf("https://example.org/incoming"), topic = "Материалы").single()
        val manual = store.createCollection("Ручная", incoming)
        val favorites = store.createCollection("Избранные", rule = CollectionRule(favoritesOnly = true))
        val topic = store.createCollection("По теме", rule = CollectionRule(topic = "Материалы"))
        val old = store.entries.value.associateBy(LibraryEntry::id)
        val oldCollections = store.collections.value.associateBy(LibraryCollection::id)
        val revision = old.getValue(incoming).importRevision
        assertTrue(store.editImport(incoming, revision) { it.put("state", "READY").put("favorite", true) })
        val current = store.entries.value.associateBy(LibraryEntry::id)
        val collections = store.collections.value.associateBy(LibraryCollection::id)
        assertSame(old.getValue(later), current.getValue(later))
        assertEquals("QUEUED", old.getValue(incoming).state)
        assertEquals("READY", current.getValue(incoming).state)
        assertSame(oldCollections.getValue(manual), collections.getValue(manual))
        assertSame(oldCollections.getValue(topic), collections.getValue(topic))
        assertEquals(setOf(incoming), collections.getValue(favorites).visibleMembers)
        assertFalse(store.editImport(incoming, revision) { error("stale update executed") })
        assertEquals(store.find(incoming)?.json.toString(), current.getValue(incoming).json.toString())
    }

    @Test fun failedBatchKeepsPublishedCatalogAndMembershipsAndSuccessfulRetryAppliesBoth() {
        val original = store.saveUrl("https://example.org/original")
        val collection = store.createCollection("Выбрано", original)
        val before = store.entries.value
        val memberships = store.collections.value
        assertThrows(Exception::class.java) {
            store.saveLinks(listOf("https://example.org/second"), collectionIds = setOf(collection, "missing"))
        }
        assertSame(before, store.entries.value)
        assertSame(memberships, store.collections.value)
        assertEquals(1, store.readableDatabase.rawQuery("SELECT COUNT(*) FROM materials", null).use {
            it.moveToFirst()
            it.getInt(0)
        })
        val second = store.saveLinks(listOf("https://example.org/second"), collectionId = collection).single()
        val previousOriginal = before.single()
        assertSame(previousOriginal, store.entries.value.first { it.id == original })
        assertEquals(setOf(original, second), store.collections.value.single().visibleMembers)
        store.setDeleted(original, true)
        assertEquals(setOf(second), store.collections.value.single().visibleMembers)
        assertEquals(setOf(original, second), store.memberIds(collection))
        assertEquals(1, store.restoreDeleted(setOf(original)))
        assertEquals(setOf(original, second), store.collections.value.single().visibleMembers)
    }

    @Test fun concurrentCommitsOnOneStoreMatchTheReloadAndUseTheSameTieOrder() {
        val pool = Executors.newFixedThreadPool(4)
        try {
            val collection = store.createCollection("Отметки", rule = CollectionRule(favoritesOnly = true))
            val futures = (0..19).map { i ->
                pool.submit {
                    val id = "photo-$i"
                    store.upsert(LibraryEntry(JSONObject().put("id", id).put("title", id).put("savedAt", 1)))
                    store.edit(id) { it.put("favorite", i % 2 == 0) }
                }
            }
            futures.forEach { it.get(10, TimeUnit.SECONDS) }
            val incremental = store.entries.value.map { it.json.toString() }
            assertEquals(20, incremental.size)
            assertEquals((0..19 step 2).mapTo(hashSetOf()) { "photo-$it" }, store.memberIds(collection))
            store.refresh()
            assertEquals(incremental, store.entries.value.map { it.json.toString() })
            assertEquals(10, store.collections.value.single().count)
        } finally {
            pool.shutdownNow()
        }
    }

    @Test fun optionalTenThousandRowBenchmarkPrintsComparedSnapshotCosts() {
        org.junit.Assume.assumeTrue(System.getenv("INSTA_CATALOG_BENCHMARK") == "1")
        val db = store.writableDatabase
        db.beginTransaction()
        try {
            repeat(10_000) { i ->
                val record = JSONObject().put("id", "bench-$i").put("title", "Материал $i")
                    .put("note", "Строка для поиска ".repeat(20)).put("savedAt", i).put("topic", "Библиотека")
                db.insertOrThrow("materials", null, ContentValues().apply {
                    put("id", "bench-$i")
                    put("payload", record.toString())
                })
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        repeat(8) { i -> store.createCollection("Умная $i", rule = CollectionRule(topic = "Библиотека")) }
        val librarySize = store.entries.value.size
        assertEquals(10_000, librarySize)
        val untouched = store.entries.value.last()
        repeat(3) { store.edit("bench-12") { it.put("note", "Разогрев $it") } }
        val incremental = List(11) { n ->
            val start = System.nanoTime()
            store.edit("bench-12") { it.put("note", "Правка $n") }
            System.nanoTime() - start
        }.sorted()[5]
        assertSame(untouched, store.entries.value.last())
        val full = List(11) {
            val start = System.nanoTime()
            store.refresh()
            System.nanoTime() - start
        }.sorted()[5]
        assertEquals(List(8) { librarySize }, store.collections.value.map(LibraryCollection::count))
        println("catalog: 10000 rows, 8 smart rules; median write + targeted projection %.2f ms; full projection only %.2f ms"
            .format(java.util.Locale.ROOT, incremental / 1e6, full / 1e6))
    }
}
