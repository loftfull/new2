package com.inspira.app.recovery

import android.media.MediaMetadataRetriever
import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VideoKnowledgeDeviceTest {
    @Test fun measureFullClipCoverage() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        val name = args.getString("combined_video_fixture")
        org.junit.Assume.assumeTrue(name != null)
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(app.cacheDir, checkNotNull(name))
        val duration = checkNotNull(readAiVideoDuration(file))
        val tracker = AiAudioCoverageTracker()
        var end = 0L
        readVideoAudio(file, duration) { samples, rate, start ->
            if (start - end > 40_000L) android.util.Log.i("CombinedVideo", "gap from $end to $start us")
            end = start + samples.size * 1_000_000L / rate
            tracker.add(start, end)
            true
        }
        val coverage = checkNotNull(tracker.result())
        android.util.Log.i("CombinedVideo", "duration=$duration coverage=$coverage")
        assertTrue(coverage.durationMs + 250 >= duration)
        assertEquals(1, coverage.segments)
    }

    @Test fun decodeRecognizeIndexReopenAndFindRelatedDocument() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext
        val profile = UUID.randomUUID().toString()
        val clip = File(app.cacheDir, "$profile.mp4")
        val photo = File(app.cacheDir, "$profile.png")
        try {
            instrumentation.context.assets.open("microscope.mp4").use { stream ->
                clip.outputStream().use { stream.copyTo(it) }
            }
            val duration = checkNotNull(readAiVideoDuration(clip))
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(clip.path)
                val frame = checkNotNull(retriever.getFrameAtTime(1000000, MediaMetadataRetriever.OPTION_CLOSEST))
                photo.outputStream().use { assertTrue(frame.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                frame.recycle()
            } finally { retriever.release() }
            val ocr = scanLocalText(app, photo, mode = OcrMode.Document, tesseractOnly = true)
            android.util.Log.i("KnowledgeVideo", "duration=$duration OCR=" + ocr.text)
            assertTrue(ocr.text, ocr.text.contains("микроскопа", ignoreCase = true))
            val sha = MessageDigest.getInstance("SHA-256").digest(clip.readBytes()).joinToString("") { "%02x".format(it) }
            val video = JSONObject().put("id", "v").put("sha256", sha).put("mimeType", "video/mp4").put("durationMs", duration)
            val post = LibraryEntry(JSONObject().put("id", "post").put("title", "Видео").put("attachments", JSONArray().put(video)))
            val article = LibraryEntry(JSONObject().put("id", "guide").put("title", "Оптика")
                .put("originalText", "Настройка микроскопа и регулировка окуляра"))
            LibraryStore(app, projectId = profile).use { store ->
                store.upsert(post)
                store.upsert(article)
                val input = AiJobInput(AiCenterTask.Video, AiJobKind.VideoLocal,
                    listOf(aiCenterSource(post, AiVideoEvidenceKind, "", video).reference()))
                val speech = ParsedTranscript(TranscriptFormat.PLAIN, listOf(TranscriptCue(1500, 2500, "Регулировка окуляра")))
                val frames = AiFrameScan(1, 0, listOf(AiFrameText(1000, ocr.text)))
                val job = AiJobStore(store, Dispatchers.Default).start(input) {
                    aiJobVideoOutcome(post, video, AiVideoEvidence(duration, speech, frames, null, null))
                }
                withTimeout(60000) { job.completion.await() }
            }
            LibraryStore(app, projectId = profile).use { store ->
                val restored = checkNotNull(store.find("post"))
                assertTrue("post" in store.search("микроскопа"))
                val ref = store.selectResearchSources("окуляра", setOf("post")).single().reference()
                assertNotNull(currentAiReferenceExcerpt(ref, restored))
                assertTrue(AiVideoMark(1000, true) in aiVideoReferenceMarks(ref, video))
                val graph = AiConnectionGraph(listOf(restored, checkNotNull(store.find("guide"))), TagAliases(), emptySet())
                assertEquals("guide", graph.neighbors(restored, AiGraphFilter.Semantic).single().entry.id)
                assertTrue(graph.referencePath("post","guide").isEmpty())
            }
        } finally {
            clip.delete()
            photo.delete()
            app.deleteDatabase(libraryDatabaseName(profile))
        }
    }
}
