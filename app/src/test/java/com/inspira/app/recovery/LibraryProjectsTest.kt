package com.inspira.app.recovery

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LibraryProjectsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test fun pickingOrRejectingAnArchiveDoesNotCreateAnEmptyProfile() {
        val settings = LibraryProjectSettings(context)
        val profiles = settings.list()
        val draft = settings.planNew("Работа")
        assertEquals(profiles, settings.list())
        assertTrue(runCatching { settings.restoreNew(draft, "broken".byteInputStream()) }.isFailure)
        assertEquals(profiles, settings.list())
        assertFalse(context.getDatabasePath(libraryDatabaseName(draft.id)).exists())
        val bytes = SyntheticRecoveryLibrary.archive()
        assertEquals(21, settings.restoreNew(draft, bytes.inputStream()).visibleImported)
        assertEquals(profiles + draft, LibraryProjectSettings(context).list())
        assertEquals(profiles.first(), settings.active())
        assertTrue(runCatching { settings.restoreNew(draft, bytes.inputStream()) }.isFailure)
        LibraryStore(context, projectId = draft.id).use { store ->
            store.refresh()
            assertEquals(21, store.entries.value.size)
        }
    }

    @Test fun importingDoesNotRevertAnEditMadeDuringArchiveRead() {
        val settings = LibraryProjectSettings(context)
        val target = settings.planNew("Архив")
        val input = object : java.io.ByteArrayInputStream(SyntheticRecoveryLibrary.archive()) {
            override fun read(data: ByteArray, offset: Int, length: Int): Int {
                if (pos == 0) LibraryProjectSettings(context).rename("", "Личное")
                return super.read(data, offset, length)
            }
        }
        settings.restoreNew(target, input)
        assertEquals(listOf("Личное", "Архив"), settings.list().map { it.name })
    }

    @Test fun lateProfileNameConflictAlsoCleansUnpublishedTopicSettings() {
        val sourceId = UUID.randomUUID().toString()
        topicCatalogPreferences(context, sourceId).edit().putStringSet("named-topics", setOf("Тема из архива")).commit()
        val bytes = LibraryStore(context, projectId = sourceId).use { store ->
            ByteArrayOutputStream().also(store::exportArchive).toByteArray()
        }
        val settings = LibraryProjectSettings(context)
        val target = settings.planNew("Архив тем")
        val input = object : java.io.ByteArrayInputStream(bytes) {
            private var registered = false
            override fun read(data: ByteArray, offset: Int, length: Int): Int {
                if (!registered) {
                    registered = true
                    settings.create(target.name)
                }
                return super.read(data, offset, length)
            }
        }

        assertThrows(IllegalArgumentException::class.java) { settings.restoreNew(target, input) }
        assertTrue(settings.list().any { it.name == target.name && it.id != target.id })
        assertFalse(context.getDatabasePath(libraryDatabaseName(target.id)).exists())
        assertFalse(topicCatalogPreferences(context, target.id).contains("named-topics"))
    }

    @Test fun homeKeepsExistingDatabaseAndActiveProjectPersists() {
        val settings = LibraryProjectSettings(context)
        assertEquals(LibraryProject("", "Дом"), settings.active())
        assertEquals("recovery-library.db", libraryDatabaseName(settings.active().id))

        val work = settings.create(" Работа ")
        settings.activate(work)
        assertEquals(work, LibraryProjectSettings(context).active())
        assertEquals(listOf("Дом", "Работа"), settings.list().map(LibraryProject::name))
        assertTrue(runCatching { settings.create("работа") }.isFailure)
        assertFalse(validLibraryProjectId("../recovery-library.db"))
    }

    @Test fun profileRenamePreservesActiveProjectAndDatabases() {
        val settings = LibraryProjectSettings(context)
        val work = settings.create("Работа")
        settings.activate(work)
        assertTrue(runCatching { settings.rename(work.id, " дом ") }.isFailure)
        assertTrue(runCatching { settings.rename(work.id, " ") }.isFailure)
        val renamed = settings.rename(work.id, " Работа и архив ")
        val home = settings.rename("", "Личное")
        val restored = LibraryProjectSettings(context)

        assertEquals(work.id, renamed.id)
        assertEquals(libraryDatabaseName(work.id), libraryDatabaseName(renamed.id))
        assertEquals("recovery-library.db", libraryDatabaseName(home.id))
        assertEquals(renamed, restored.active())
        assertEquals(listOf("Личное", "Работа и архив"), restored.list().map(LibraryProject::name))
    }

    @Test fun tagChoicesSortAlphabeticallyAndKeepOneSpellingForLegacyVariants() {
        val tags = alphabeticalTags(listOf("Яблоко", "#Ель", "ёж", "альфа", "ЕЛЬ", "zoo", "Apple"))
        assertEquals(listOf("альфа", "Ель", "ёж", "Яблоко"), tags.filter { it.first() in 'А'..'я' || it.first() == 'ё' })
        assertEquals(listOf("Apple", "zoo"), tags.filter { it == "Apple" || it == "zoo" })
        assertEquals(tagKey("  #ЕЛЬ "), tagKey("Ель"))
    }

    @Test fun differentProjectsKeepCatalogSearchAndQueuesIsolatedAndTransferThroughZip() {
        val home = LibraryStore(context)
        val work = LibraryProjectSettings(context).create("Работа")
        val workJobs = mutableListOf<String>()
        LibraryStore(context, projectId = work.id, enqueueImport = { id, _ -> workJobs.add(id) }).use { target ->
            home.use { source ->
                val material = source.saveUrl("https://example.org/home")
                source.edit(material) { it.put("note", "Домашний черновик") }
                val other = target.saveUrl("https://example.org/work")
                target.edit(other) { it.put("note", "Рабочий черновик") }
                assertNull(target.find(material))
                assertNull(source.find(other))
                assertTrue(target.search("Домашний").isEmpty())
                assertEquals(listOf(other), workJobs)
                assertNotEquals(importWorkName(material, 1), importWorkName(material, 1, work.id))
                assertEquals("publication-$material-1", importWorkName(material, 1))

                val archive = ByteArrayOutputStream().also(source::exportArchive).toByteArray()
                val report = target.importPortableArchive(archive.inputStream())
                assertEquals(1, report.visibleImported)
                assertEquals(setOf(material, other), target.entries.value.map(LibraryEntry::id).toSet())
                assertEquals("Домашний черновик", target.find(material)?.note)
                assertEquals(listOf(material), source.entries.value.map(LibraryEntry::id))
            }
        }
    }
}
