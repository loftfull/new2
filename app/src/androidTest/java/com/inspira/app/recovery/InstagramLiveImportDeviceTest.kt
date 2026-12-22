package com.inspira.app.recovery

import android.graphics.BitmapFactory
import android.media.ImageReader
import android.graphics.ImageFormat
import android.view.Surface
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Opt-in audit on a dedicated device. Supply thirty public publication links, one per line. */
@RunWith(AndroidJUnit4::class)
class InstagramLiveImportDeviceTest {
    @Test fun importThirtyPublicPublicationsAndPlaySavedVideos() {
        val args = InstrumentationRegistry.getArguments()
        val argument = InstrumentationRegistry.getArguments().getString("instagram_urls")
        assumeTrue("Set instagram_urls to a file in the target app cache", argument != null)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val urls = File(context.cacheDir, requireNotNull(argument)).readLines().map(String::trim).filter(String::isNotEmpty)
        val identities = urls.map { requireNotNull(instagramPostIdentity(it)).second }
        val repair = args.getString("instagram_retry_partial") == "true"
        val expected = if (repair) 3 else 30
        assertEquals(expected, identities.size)
        assertEquals(expected, identities.toSet().size)
        val placementAudit = InstrumentationRegistry.getArguments().getString("instagram_capture_routes") == "true"
        val existingProject = InstrumentationRegistry.getArguments().getString("instagram_project")
        require(existingProject == null || ((placementAudit || repair) && validLibraryProjectId(existingProject)))
        require(!repair || existingProject != null && !placementAudit)
        val folderName = when {
            repair -> "instagram-repair-audit"
            existingProject == null -> "instagram-live-audit"
            else -> "instagram-placement-recheck"
        }
        val folder = context.cacheDir.resolve(folderName).apply { mkdirs() }
        folder.resolve("result.json").delete()
        val projectId = existingProject ?: UUID.randomUUID().toString()
        folder.resolve("project.txt").writeText(projectId)
        val store = LibraryStore.get(context, projectId)
        if (existingProject != null) {
            store.refresh()
            store.enqueuePendingImports()
        }
        val reports = mutableListOf<JSONObject>()
        val failures = mutableListOf<String>()
        val work = WorkManager.getInstance(context)
        fun jobs(id: String, revision: Long) = try {
            work.getWorkInfosForUniqueWork(importWorkName(id, revision, projectId)).get(2, TimeUnit.SECONDS)
        } catch (_: TimeoutException) {
            emptyList()
        }
        fun persist() {
            folder.resolve("result.json").writeText(JSONArray(reports.sortedBy { it.optInt("index") }).toString(2))
        }

        val plan = if (placementAudit) JSONArray(context.cacheDir.resolve("placement-plan.json").readText()).objects() else emptyList()
        if (placementAudit) assertEquals(urls, plan.map { it.getString("url") })
        val destinations = plan.map { CaptureDestination.valueOf(it.getString("destination")) }
        fun topicAt(index: Int) = plan[index].getString("topic")
        fun sectionAt(index: Int) = plan[index].getString("section")
        val collections = plan.mapNotNull { it.text("collection").takeIf(String::isNotBlank) }.distinct()
            .associateWith { name ->
                if (existingProject == null) store.createCollection(name)
                else store.collections.value.single { it.name == name }.id
            }
        val reference = if (placementAudit && existingProject != null) store.entries.value.single {
            it.noteFolder == "Проверка Instagram" && it.notePinned
        }.id else if (placementAudit) {
            store.createNoteFolder("Проверка Instagram")
            store.saveSharedContent("Заметка для ссылок Instagram", JSONArray(), saveInNotes = true, configureNote = {
                it.applyNoteOrganization("Проверка Instagram", pinned = true, kind = NoteView.Instructions)
            })
        } else null
        fun collectionAt(index: Int) = collections.getValue(plan[index].getString("collection"))
        val ids = if (existingProject != null) urls.map { checkNotNull(store.findImportLink(it)).id }
        else if (!placementAudit) store.saveLinks(urls) else urls.mapIndexed { index, url ->
            val destination = destinations[index]
            val existingNote = reference.takeIf { plan[index].optBoolean("existing") }
            val sections = destination == CaptureDestination.Library
            store.saveLinks(listOf(url), topic = if (sections) topicAt(index) else null,
                topicSection = if (sections) sectionAt(index) else null,
                collectionIds = if (destination == CaptureDestination.Collections) setOf(collectionAt(index)) else emptySet(),
                importEdits = ImportEdits(capturePlacement = CapturePlacement(sections,
                    destination == CaptureDestination.Notes, existingNote.takeIf { destination == CaptureDestination.Notes }))).single()
        }
        val beforeRepair = if (repair) ids.associateWith { id ->
            checkNotNull(store.find(id)).let { it.topic to (store.collectionsFor(id) to
                store.entries.value.filter { note -> id in note.noteMaterialIds }.map(LibraryEntry::id)) }
        } else emptyMap()
        if (repair) ids.forEach { id -> check(store.requestImportRetry(id)) }
        assertEquals(urls.size, ids.toSet().size)
        val pending = urls.withIndex().zip(ids).toMutableList()
        fun checkPlacement(row: JSONObject, index: Int, entry: LibraryEntry) {
            if (!placementAudit) return
            val destination = destinations[index]
            row.put("destination", destination.label)
            val memberships = store.collectionsFor(entry.id)
            val notes = store.entries.value.filter { entry.id in it.noteMaterialIds }
            val accessible = catalogCaptureEntries(store.entries.value, store.collections.value, emptySet()).any { it.id == entry.id }
            when (destination) {
                CaptureDestination.Library -> {
                    check(entry.topic == topicAt(index) && entry.topicSection == sectionAt(index)) { "Unexpected topic or section" }
                    check(!entry.captureOutsideLibrary && memberships.isEmpty() && notes.isEmpty() && accessible)
                    row.put("location", "${entry.topic} / ${entry.topicSection}")
                }
                CaptureDestination.Collections -> {
                    val collection = collectionAt(index)
                    check(memberships == setOf(collection) && notes.isEmpty() && !accessible)
                    row.put("location", store.collections.value.first { it.id == collection }.name)
                }
                CaptureDestination.Notes -> {
                    val note = notes.single()
                    check(note.savedInNotes && note.attachments.isEmpty() && memberships.isEmpty() && !accessible)
                    if (plan[index].optBoolean("existing")) {
                        check(note.id == reference && note.notePinned && note.noteFolder == "Проверка Instagram")
                    } else check(note.noteMaterialIds == listOf(entry.id) && note.id != reference)
                    row.put("noteIntent", plan[index].text("note"))
                    row.put("location", if (note.id == reference) "${note.noteFolder} / существующая" else "Новая заметка")
                }
            }
            row.put("placement", "PASS")
        }
        if (placementAudit) {
            val initial = JSONArray(urls.mapIndexed { index, url ->
                JSONObject().put("index", index + 1).put("url", url.substringBefore('?')).also {
                    checkPlacement(it, index, checkNotNull(store.find(ids[index])))
                }
            })
            folder.resolve("placement-before-import.json").writeText(initial.toString(2))
        }
        var playedDuringImport = false
        val concurrentPlayback = folder.resolve("playback-during-import.json")
        concurrentPlayback.delete()
        val started = System.nanoTime()
        val deadline = started + TimeUnit.MINUTES.toNanos(20)
        while (pending.isNotEmpty()) {
            if (!playedDuringImport && pending.any { (_, id) -> store.find(id)?.needsImport == true }) {
                val clip = pending.asSequence().mapNotNull { (_, id) -> store.find(id) }
                    .flatMap { entry -> entry.content.asSequence().map { entry to it } }
                    .firstOrNull { (_, asset) -> store.usableVideoFile(asset) != null }
                if (clip != null) {
                    val (entry, asset) = clip
                    val result = playFile(requireNotNull(store.usableVideoFile(asset, verifySha256 = true)))
                    concurrentPlayback.writeText(JSONObject()
                        .put("url", entry.url).put("state", entry.state).put("result", result).toString(2))
                    playedDuringImport = true
                    if (result != "PASS") failures += "Playback during import: $result"
                }
            }
            val completedWork = pending.mapNotNull { case ->
                val (_, id) = case
                val entry = store.find(id) ?: return@mapNotNull null
                // READY is saved before optional OCR finishes. PARTIAL may still be retried.
                if (entry.state == "READY") return@mapNotNull case to emptyList()
                val expired = System.nanoTime() >= deadline
                if (!expired && entry.state !in setOf("PARTIAL", "FAILED", "ERROR", "CANCELLED")) {
                    return@mapNotNull null
                }
                val queue = jobs(id, entry.importRevision)
                if (expired || queue.isNotEmpty() && queue.all { it.state.isFinished }) case to queue else null
            }.toMap()
            if (completedWork.isEmpty()) {
                Thread.sleep(1500)
                continue
            }
            pending.removeAll(completedWork.keys)
            for ((case, queue) in completedWork) {
                val (indexed, id) = case
                val row = JSONObject().put("index", indexed.index + 1).put("url", indexed.value.substringBefore('?'))
                reports += row
                try {
                    val entry = requireNotNull(store.find(id))
                    row.put("queue", queue.joinToString { it.state.name }).put("state", entry.state)
                        .put("format", entry.format).put("captionChars", entry.readerBody.length)
                        .put("authorProfile", entry.authorProfileUrl() != null).put("poster", entry.localCover(store) != null)
                        .put("expected", entry.web?.optInt("instagramExpectedAssets") ?: 0).put("message", entry.error)
                    checkPlacement(row, indexed.index, entry)
                    check(queue.isEmpty() && entry.state == "READY" || queue.isNotEmpty() && queue.all { it.state.isFinished }) {
                        "Import is still running"
                    }
                    check(entry.url == indexed.value && entry.state in setOf("READY", "PARTIAL"))
                    val media = JSONArray()
                    row.put("media", media)
                    for (asset in galleryAssets(entry, null)) {
                        val type = asset.text("mimeType")
                        val result = JSONObject().put("type", type).put("role", asset.text("role"))
                        media.put(result)
                        if (type.startsWith("video/")) {
                            val video = store.usableVideoFile(asset, verifySha256 = true)
                                ?: error("Saved video is missing or corrupt")
                            val played = playFile(video)
                            result.put("playback", played)
                            check(played == "PASS") { "Media3 playback: $played" }
                        } else if (type.startsWith("image/")) {
                            val image = store.localFile(asset) ?: error("Saved image is missing")
                            val options = BitmapFactory.Options().apply { inSampleSize = 4 }
                            val decoded = BitmapFactory.decodeFile(image.path, options)
                                ?: error("Android could not decode image")
                            decoded.recycle()
                            result.put("decode", "PASS")
                        }
                    }
                    check(entry.state != "READY" || entry.content.isNotEmpty()) { "READY without original media" }
                    row.put("originalImages", entry.content.count { it.text("mimeType").startsWith("image/") })
                        .put("originalVideos", entry.content.count { it.text("mimeType").startsWith("video/") })
                        .put("elapsedMs", TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started))
                    val previousBody = entry.readerBody
                    if (repair) {
                        assertEquals(beforeRepair[id], entry.topic to (store.collectionsFor(id) to
                            store.entries.value.filter { note -> id in note.noteMaterialIds }.map(LibraryEntry::id)))
                    }
                    if (placementAudit || repair) store.edit(id, requirePresent = true) {
                        it.put("title", "Audit material ${indexed.index + 1}").put("recoveryTitleOrigin", "user")
                    } else store.updateMaterialMetadata(id, "Audit material ${indexed.index + 1}", null)
                    store.setReaderBody(id, "Audit caption")
                    assertEquals("Audit caption", store.find(id)?.readerBody)
                    store.setReaderBody(id, null)
                    assertEquals(previousBody, store.find(id)?.readerBody)
                    assertEquals(id, store.findImportLink(canonicalUrl(entry.url))?.id)
                    if (placementAudit) {
                        val reopened = LibraryStore(context, projectId = projectId)
                        try {
                            checkPlacement(row, indexed.index, checkNotNull(reopened.find(id)))
                        } finally {
                            reopened.close()
                        }
                    }
                    row.put("checks", "PASS")
                } catch (failure: Exception) {
                    failures += "${indexed.index + 1}: ${failure.message}"
                    row.put("checks", "FAIL").put("failure", failure.message)
                } catch (failure: AssertionError) {
                    failures += "${indexed.index + 1}: ${failure.message}"
                    row.put("checks", "FAIL").put("failure", failure.message)
                } finally {
                    persist()
                }
            }
        }
        assertEquals(expected, reports.size)
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun playPublicAuditVideosOffline() {
        val argument = InstrumentationRegistry.getArguments().getString("instagram_video_dir")
        assumeTrue("Set instagram_video_dir to a directory in the target app cache", argument != null)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = context.cacheDir.resolve(requireNotNull(argument))
        val clips = directory.listFiles().orEmpty()
            .filter { it.isFile && it.extension in setOf("mp4", "webm") }
            .sortedBy(File::getName)
        assertTrue("Expected at least one published video", clips.isNotEmpty())
        val output = directory.resolve("playback-results.json")
        val results = JSONArray()
        for (clip in clips) {
            results.put(JSONObject().put("file", clip.name).put("result", playFile(clip)))
            output.writeText(results.toString(2))
        }
        assertTrue(results.toString(), (0 until results.length()).all {
            results.getJSONObject(it).text("result") == "PASS"
        })
    }

    private fun playFile(file: File): String {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val result = CountDownLatch(1)
        var error: String? = null
        var rendered = false
        lateinit var player: ExoPlayer
        lateinit var reader: ImageReader
        lateinit var surface: Surface
        instrumentation.runOnMainSync {
            reader = ImageReader.newInstance(320, 240, ImageFormat.PRIVATE, 3)
            reader.setOnImageAvailableListener({ imageReader ->
                imageReader.acquireLatestImage()?.close()
            }, android.os.Handler(android.os.Looper.getMainLooper()))
            surface = reader.surface
            player = ExoPlayer.Builder(instrumentation.targetContext).build()
            player.volume = 0f
            player.setVideoSurface(surface)
            player.addListener(object : Player.Listener {
                override fun onRenderedFirstFrame() {
                    rendered = true
                    result.countDown()
                }

                override fun onPlayerError(failure: PlaybackException) {
                    error = failure.errorCodeName
                    result.countDown()
                }
            })
            player.setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(file)))
            player.prepare()
            player.play()
        }
        try {
            if (!result.await(60, TimeUnit.SECONDS)) return "First frame timeout"
            if (!rendered) return error ?: "No frame was rendered"
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8)
            do {
                var position = 0L
                instrumentation.runOnMainSync { position = player.currentPosition }
                if (position > 0) return "PASS"
                Thread.sleep(150)
            } while (System.nanoTime() < deadline)
            return error ?: "Playback position did not advance"
        } finally {
            instrumentation.runOnMainSync {
                player.release()
                reader.close()
                surface.release()
            }
        }
    }
}
