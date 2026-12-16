package com.inspira.app.recovery

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TopicAppearanceArchiveTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun archivedThemesSurvivePhotoReplacementAndRestoreInIsolatedProject() {
        val projects = LibraryProjectSettings(context)
        val source = UUID.randomUUID().toString()
        val target = projects.planNew("Восстановленные темы ${UUID.randomUUID()}")
        val sourcePrefs = topicCatalogPreferences(context, source)
        val sourcePhotos = TopicPhotoPreferences(context, sourcePrefs)
        val input = picture()
        try {
            sourcePrefs.edit().putBoolean("illustrated-topics", false)
                .putStringSet("named-topics", setOf("Пустая тема", "Снимки"))
                .putStringSet("illustrated-topic-overrides", setOf("Пустая тема")).commit()
            sourcePrefs.writeTopicLabels(mapOf("Снимки" to "Галерея", ALL_TOPICS_COVER to "Все записи"))
            sourcePrefs.writeTopicCovers(mapOf("Пустая тема" to TopicCoverPreset.Design))
            TopicIconPreferences(context, source).set("Техника", TopicIcon.Car)
            val original = sourcePhotos.save("Снимки", Uri.fromFile(input)).getValue("Снимки")
            val originalDigest = hash(original)
            val prepared = LibraryStore(context, projectId = source).use { it.prepareArchiveExport() }
            sourcePhotos.clear("Снимки")
            assertFalse(original.exists())
            val bytes = ByteArrayOutputStream().also(prepared::writeTo).toByteArray()
            assertTrue(context.filesDir.resolve("library-media/$originalDigest").delete())
            val report = projects.restoreNew(target, bytes.inputStream())
            assertTrue(report.topicAppearanceImported)
            assertFalse(report.topicAppearancePending)

            val restored = topicCatalogPreferences(context, target.id)
            assertEquals(setOf("Пустая тема", "Снимки"), restored.getStringSet("named-topics", null))
            assertEquals("Все записи", restored.readTopicLabels()[ALL_TOPICS_COVER])
            assertEquals("Галерея", restored.readTopicLabels()["Снимки"])
            assertEquals(TopicCoverPreset.Design, restored.readTopicCovers()["Пустая тема"])
            assertEquals(TopicIcon.Car, TopicIconPreferences(context, target.id).read()["Техника"])
            assertEquals(setOf("Пустая тема"), restored.getStringSet("illustrated-topic-overrides", null))
            assertFalse(restored.getBoolean("illustrated-topics", true))
            val restoredPhotos = TopicPhotoPreferences(context, restored)
            val restoredFile = restoredPhotos.read().getValue("Снимки")
            assertEquals(originalDigest, hash(restoredFile))
            assertTrue(projects.list().any { it.id == target.id })

            LibraryStore(context, projectId = target.id).use { store ->
                val reexported = readZip(ByteArrayOutputStream().also(store::exportArchive).toByteArray())
                assertTrue("library-media/topic-cover-$originalDigest.jpg" in reexported)
                assertTrue(store.importPortableArchive(bytes.inputStream()).topicAppearanceImported)
                assertEquals(restoredFile, restoredPhotos.read()["Снимки"])
            }
            restoredPhotos.clear("Снимки")
            assertTrue("A pooled blob can still be referenced by an archive or another profile", restoredFile.isFile)
            assertNull(restoredPhotos.read()["Снимки"])
        } finally {
            input.delete()
            sourcePhotos.clear("Снимки")
            context.deleteDatabase(libraryDatabaseName(source))
        }
    }

    @Test fun mergeKeepsLocalAppearanceAndAConflictDoesNotApplyAnIncomingTheme() {
        val sourceId = UUID.randomUUID().toString()
        val targetId = UUID.randomUUID().toString()
        val sourcePrefs = topicCatalogPreferences(context, sourceId)
        val targetPrefs = topicCatalogPreferences(context, targetId)
        LibraryStore(context, projectId = sourceId).use { source ->
            LibraryStore(context, projectId = targetId).use { target ->
                val url = "https://example.org/theme-archive-conflict"
                val sourceEntry = source.saveUrl(url)
                val targetEntry = target.saveUrl(url)
                source.edit(sourceEntry) { it.put("note", "Из архива") }
                target.edit(targetEntry) { it.put("note", "Локальная заметка") }
                sourcePrefs.edit().putStringSet("named-topics", setOf("Новая тема")).commit()
                sourcePrefs.writeTopicLabels(mapOf("Общая" to "Из архива"))
                sourcePrefs.writeTopicCovers(mapOf("Общая" to TopicCoverPreset.Film))
                targetPrefs.writeTopicLabels(mapOf("Общая" to "Локальная"))
                TopicIconPreferences(context, targetId).set("Общая", TopicIcon.Archive)
                val bytes = ByteArrayOutputStream().also(source::exportArchive).toByteArray()

                assertThrows(ArchiveMergeConflictException::class.java) { target.importPortableArchive(bytes.inputStream()) }
                assertEquals("Локальная заметка", target.find(targetEntry)!!.note)
                assertFalse(targetPrefs.contains("named-topics"))
                assertEquals(0, target.topicAppearanceRevision.value)

                target.edit(targetEntry) { it.put("note", "Из архива") }
                repeat(2) { assertTrue(target.importPortableArchive(bytes.inputStream()).topicAppearanceImported) }
                assertEquals("Локальная", targetPrefs.readTopicLabels()["Общая"])
                assertEquals(TopicIcon.Archive, TopicIconPreferences(context, targetId).read()["Общая"])
                assertNull(targetPrefs.readTopicCovers()["Общая"])
                assertEquals(setOf("Новая тема"), targetPrefs.getStringSet("named-topics", null))
            }
        }
    }

    @Test fun legacyManifestStillImportsAndBadCoverDoesNotPublishThemes() {
        val project = UUID.randomUUID().toString()
        val prefs = topicCatalogPreferences(context, project)
        val manifest = JSONObject().put("format", "inspira-library").put("schemaVersion", 6)
            .put("entries", JSONArray())
        val photo = byteArrayOf(1, 2, 3)
        val testFile = File.createTempFile("topic-archive-bad-", ".jpg", context.cacheDir).apply { writeBytes(photo) }
        try {
            LibraryStore(context, projectId = project).use { store ->
                assertFalse(store.importPortableArchive(writeZip(mapOf("library.json" to manifest.toString().toByteArray())).inputStream())
                    .topicAppearanceImported)
                val actual = hash(testFile)
                for (digest in listOf("a".repeat(64), actual)) {
                    val asset = ArchivedTopicPhoto(digest, photo.size.toLong())
                    val appearance = ArchivedTopicAppearance(mapOf("Тема" to ArchivedTopic(true, null, null, null, false, asset)), null)
                    manifest.put(TOPIC_APPEARANCE_ARCHIVE_KEY, appearance.encode())
                    val entries = mapOf("library.json" to manifest.toString().toByteArray(), asset.archivePath to photo)
                    assertThrows(IllegalArgumentException::class.java) { store.importPortableArchive(writeZip(entries).inputStream()) }
                    assertFalse(prefs.contains("named-topics"))
                    assertEquals(0, store.topicAppearanceRevision.value)
                }
            }
        } finally {
            testFile.delete()
        }
    }

    @Test fun pendingAppearanceIsReplayedOnRefreshBeforeAnotherArchiveCanReplaceIt() {
        val project = UUID.randomUUID().toString()
        val prefs = topicCatalogPreferences(context, project)
        val missingPhoto = ArchivedTopicPhoto("d".repeat(64), 100L)
        val interrupted = ArchivedTopicAppearance(mapOf("Старая тема" to ArchivedTopic(true, "Подпись", null, null, false, missingPhoto)), null)
        val oldManifest = JSONObject().put("format", "inspira-library").put("schemaVersion", 6).put("entries", JSONArray())
        val oldZip = writeZip(mapOf("library.json" to oldManifest.toString().toByteArray()))
        LibraryStore(context, projectId = project).use { store ->
            store.writableDatabase.execSQL("INSERT INTO pending_topic_restore VALUES (1, ?)", arrayOf(interrupted.encode().toString()))
            assertThrows(IllegalArgumentException::class.java) { store.importPortableArchive(oldZip.inputStream()) }
            assertFalse(prefs.contains("named-topics"))
            // Same journal row after the storage problem was resolved.
            val resolved = interrupted.copy(entries = interrupted.entries.mapValues { it.value.copy(photo = null) })
            store.writableDatabase.execSQL("UPDATE pending_topic_restore SET appearance=?", arrayOf(resolved.encode().toString()))
        }
        LibraryStore(context, projectId = project).use { reopened ->
            reopened.refresh()
            assertEquals(setOf("Старая тема"), prefs.getStringSet("named-topics", null))
            assertEquals("Подпись", prefs.readTopicLabels()["Старая тема"])
            assertEquals(1, reopened.topicAppearanceRevision.value)
            assertFalse(reopened.importPortableArchive(oldZip.inputStream()).topicAppearanceImported)
            assertEquals(1, reopened.topicAppearanceRevision.value)
        }
    }

    @Test fun retryingSameAppearanceRepairsMissingOrCorruptVerifiedCover() {
        val project = UUID.randomUUID().toString()
        val image = picture(Bitmap.CompressFormat.JPEG)
        try {
            val blob = ArchivedTopicPhoto(hash(image), image.length())
            val appearance = ArchivedTopicAppearance(mapOf("Обложка" to ArchivedTopic(true, null, null, null, false, blob)), null)
            val manifest = JSONObject().put("format", "inspira-library").put("schemaVersion", 6)
                .put("entries", JSONArray()).put(TOPIC_APPEARANCE_ARCHIVE_KEY, appearance.encode())
            val zip = writeZip(mapOf("library.json" to manifest.toString().toByteArray(), blob.archivePath to image.readBytes()))
            val prefs = topicCatalogPreferences(context, project)
            LibraryStore(context, projectId = project).use { store ->
                val destination = store.mediaRoot.resolve(blob.sha256)
                for (damaged in listOf(false, true)) {
                    if (damaged) destination.writeBytes(byteArrayOf(1, 2)) else destination.delete()
                    store.writableDatabase.execSQL("INSERT INTO pending_topic_restore VALUES (1, ?)", arrayOf(appearance.encode().toString()))
                    store.refresh()
                    assertEquals(damaged, prefs.contains("named-topics"))
                    val result = store.importPortableArchive(zip.inputStream())
                    assertTrue(result.topicAppearanceImported)
                    assertEquals(blob.sha256, hash(destination))
                }
                assertEquals(2, store.topicAppearanceRevision.value)
            }
        } finally { image.delete() }
    }

    private fun picture(format: Bitmap.CompressFormat = Bitmap.CompressFormat.PNG): File =
        File.createTempFile("topic-archive-", if (format == Bitmap.CompressFormat.JPEG) ".jpg" else ".png", context.cacheDir).apply {
        val bitmap = Bitmap.createBitmap(72, 50, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.BLUE)
            outputStream().use { assertTrue(bitmap.compress(format, 100, it)) }
        } finally { bitmap.recycle() }
    }

    private fun writeZip(entries: Map<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { bytes ->
        ZipOutputStream(bytes).use { zip ->
            for ((name, value) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(value)
                zip.closeEntry()
            }
        }
    }.toByteArray()

    private fun readZip(bytes: ByteArray): Map<String, ByteArray> = buildMap {
        ZipInputStream(bytes.inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                put(entry.name, zip.readBytes())
            }
        }
    }
}
