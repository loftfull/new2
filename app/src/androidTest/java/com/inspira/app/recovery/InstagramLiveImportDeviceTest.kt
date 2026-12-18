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
        val argument = InstrumentationRegistry.getArguments().getString("instagram_urls")
        assumeTrue("Set instagram_urls to a file in the target app cache", argument != null)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val urls = File(context.cacheDir, requireNotNull(argument)).readLines().map(String::trim).filter(String::isNotEmpty)
        val identities = urls.map { requireNotNull(instagramPostIdentity(it)).second }
        assertEquals(30, identities.size)
        assertEquals(30, identities.toSet().size)
        val folder = context.cacheDir.resolve("instagram-live-audit").apply { mkdirs() }
        folder.resolve("result.json").delete()
        val projectId = UUID.randomUUID().toString()
        val store = LibraryStore.get(context, projectId)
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

        val pending = urls.withIndex().zip(store.saveLinks(urls)).toMutableList()
        var playedDuringImport = false
        val concurrentPlayback = folder.resolve("playback-during-import.json")
        concurrentPlayback.delete()
        val deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(20)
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
            val finishedOrExpired = pending.filter { (_, id) ->
                val entry = store.find(id) ?: return@filter false
                // READY is saved before optional OCR finishes. PARTIAL may still be retried.
                entry.state == "READY" || System.nanoTime() >= deadline ||
                    entry.state == "PARTIAL" && jobs(id, entry.importRevision)
                        .let { values -> values.isNotEmpty() && values.all { it.state.isFinished } }
            }
            if (finishedOrExpired.isEmpty()) {
                Thread.sleep(1500)
                continue
            }
            pending.removeAll(finishedOrExpired.toSet())
            for ((indexed, id) in finishedOrExpired) {
                val row = JSONObject().put("index", indexed.index + 1).put("url", indexed.value.substringBefore('?'))
                reports += row
                try {
                    val entry = requireNotNull(store.find(id))
                    val queue = if (entry.state == "READY") emptyList() else jobs(id, entry.importRevision)
                    row.put("queue", queue.joinToString { it.state.name }).put("state", entry.state)
                        .put("format", entry.format).put("captionChars", entry.readerBody.length)
                        .put("authorProfile", entry.authorProfileUrl() != null).put("poster", entry.localCover(store) != null)
                        .put("expected", entry.web?.optInt("instagramExpectedAssets") ?: 0).put("message", entry.error)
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
                    val previousBody = entry.readerBody
                    store.updateMaterialMetadata(id, "Audit material ${indexed.index + 1}", null)
                    store.setReaderBody(id, "Audit caption")
                    assertEquals("Audit caption", store.find(id)?.readerBody)
                    store.setReaderBody(id, null)
                    assertEquals(previousBody, store.find(id)?.readerBody)
                    assertEquals(id, store.findImportLink(canonicalUrl(entry.url))?.id)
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
        assertEquals(30, reports.size)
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
