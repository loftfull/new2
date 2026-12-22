package com.inspira.app.recovery

import android.net.Uri
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class LocalVideoSpeechDeviceTest {
    @Test fun installsOfficialModelsAndRecognizesBothLanguagesOnAndroid() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        val english = args.getString("english_fixture")
        val russian = args.getString("russian_fixture")
        assumeTrue("Requires English and Russian recordings and official ZIP files", english != null && russian != null)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = context.noBackupFilesDir.resolve("speech-models").apply { mkdirs() }
        for ((language, fixture) in listOf(LocalSpeechLanguage.English to english, LocalSpeechLanguage.Russian to russian)) {
            val destination = root.resolve(language.model)
            val archive = context.cacheDir.resolve("${language.model}.zip")
            assertTrue(archive.isFile)
            installSpeechModelArchive(archive, destination, language)
            assertTrue(localSpeechModelInstalled(context, language))
            val result = transcribeLocalVideo(context, context.cacheDir.resolve(checkNotNull(fixture)), language)
            assertTrue(result.cues.any { it.startMs != null && it.endMs != null })
            when (language) {
                LocalSpeechLanguage.English -> assertTrue(result.text.contains("zero", ignoreCase = true))
                LocalSpeechLanguage.Russian -> assertTrue(result.text.any { it in 'а'..'я' || it == 'ё' })
            }
        }
    }

    @Test fun decodesOnlyTheRequestedAbsoluteSectionOfASavedVideo() = runBlocking {
        val fixture = InstrumentationRegistry.getArguments().getString("combined_video_fixture")
        assumeTrue("Requires the local combined video fixture", fixture != null)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.cacheDir, requireNotNull(fixture))
        val startMs = 3_120L
        val durationMs = 1_300L
        assertTrue(checkNotNull(readAiVideoDuration(file)) > startMs + durationMs)
        var firstUs = Long.MAX_VALUE
        var lastUs = 0L
        var sampleCount = 0L
        var nonSilent = false
        readVideoAudio(file, durationMs, startMs) { pcm, rate, timeUs ->
            firstUs = minOf(firstUs, timeUs)
            lastUs = maxOf(lastUs, timeUs + pcm.size.toLong() * 1_000_000L / rate)
            sampleCount += pcm.size
            nonSilent = nonSilent || pcm.any { kotlin.math.abs(it.toInt()) > 100 }
            true
        }
        assertTrue("Unexpected first PCM timestamp: $firstUs", firstUs in startMs * 1_000..(startMs + 2) * 1_000)
        assertTrue("Unexpected end PCM timestamp: $lastUs", lastUs in (startMs + durationMs - 20) * 1_000..(startMs + durationMs + 1) * 1_000)
        assertTrue(sampleCount > 10_000 && nonSilent)
    }

    @Test fun importsPublicImageWithoutChangingBytesAndRecognizesText() = runBlocking {
        val fixture = InstrumentationRegistry.getArguments().getString("ocr_image_fixture")
        assumeTrue("Requires the local image fixture", fixture != null)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(context.cacheDir, "ai-camera").apply { mkdirs() }
        val image = File(directory, requireNotNull(fixture))
        assertTrue("The image fixture must exist", image.isFile)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", image)
        val store = LibraryStore(context)
        try {
            val id = importAiImages(context, store, listOf(uri), camera = false)
            val entry = checkNotNull(store.find(id))
            val original = checkNotNull(store.localFile(entry.content.single()))
            assertArrayEquals(image.readBytes(), original.readBytes())
            assertTrue("Expected recognizable text in the source image", scanLocalText(context, original).text.isNotBlank())
        } finally { store.close() }
    }

    @Test fun combinesRecognizedTextAndSpeechFromOneLocalVideo() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        val fixture = args.getString("combined_video_fixture")
        assumeTrue("Requires the local combined video fixture", fixture != null)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.cacheDir, requireNotNull(fixture))
        assertTrue("The video fixture must exist", file.isFile)
        val language = LocalSpeechLanguage.English
        assertTrue("Install the English speech model first", localSpeechModelInstalled(context, language))
        val duration = checkNotNull(readAiVideoDuration(file))
        val evidence = if (args.getString("combined_ocr") == "tesseract") {
            // Exercise the same orchestration with the low-cost frame reader on software emulators.
            val audio = AiAudioCoverageTracker()
            inspectAiVideo(duration, recognizeSpeech = {
                transcribeLocalVideo(context, file, language, maxDurationMs = duration,
                    onAudioRead = audio::add, splitForReview = true)
            }, recognizeFrames = { scanAiVideoFrames(context, file, duration, level = AiVideoLevel.Quick) })
                .copy(level = AiVideoLevel.Standard, audioCoverage = audio.result())
        } else inspectLocalAiVideo(context, file, duration, language)
        android.util.Log.i("CombinedVideo", "duration=$duration coverage=${evidence.audioCoverage} frames=${evidence.frameCoverageLabel()} issues=${evidence.speechIssue} ${evidence.frameIssue}")
        assertNull(evidence.speechIssue, evidence.speechIssue)
        assertNull(evidence.frameIssue, evidence.frameIssue)
        assertTrue("Expected timestamped speech", evidence.transcript?.cues.orEmpty().any { it.startMs != null })
        assertTrue("Expected text in video frames", evidence.frames?.frames.orEmpty().isNotEmpty())
        val store = LibraryStore(context)
        try {
            val attachments = readSharedAttachments(context, store, listOf(Uri.fromFile(file)), mimeHint = "video/mp4")
            val video = attachments.getJSONObject(0)
            val attachmentId = video.text("id")
            val id = store.saveSharedContent("Контрольное видео", attachments)
            val material = checkNotNull(store.find(id))
            val result = aiVideoEvidenceResult(material, video, evidence)
            android.util.Log.i("CombinedVideo", result.text.take(800))
            assertEquals("Локальный анализ · речь и выборочные кадры", result.engine)
            assertEquals(attachmentId, result.sources.single().attachmentId)
            assertTrue(result.text.contains("### Речь ·"))
            val marks = result.sources.single().videoMarks
            assertTrue(marks.any { it.frame } && marks.any { !it.frame })
            // Paired frames are presented alongside the speech. Standalone frames keep their own heading.
            assertTrue(result.text.contains("### На экране ·") || result.text.contains("### Кадр ·"))
            val noteId = store.saveAiCenterResult(result, result.text)
            val saved = checkNotNull(store.find(noteId))
            val reference = saved.aiCenterReferences().single()
            assertEquals(id, reference.text("materialId"))
            assertEquals(attachmentId, reference.text("attachmentId"))
            assertEquals(id, resolveAiCenterReference(reference, listOf(material)))
        } finally { store.close() }
    }

    @Test fun decodesSavedVideoAndRecognizesSpeechWithInstalledEnglishModel() = runBlocking {
        val registry = InstrumentationRegistry.getInstrumentation()
        val fixture = InstrumentationRegistry.getArguments().getString("speech_fixture")
        assumeTrue("Requires the local speech MP4 fixture", fixture != null)
        val context = registry.targetContext
        val file = File(context.cacheDir, requireNotNull(fixture))
        assertTrue(file.isFile)
        val language = LocalSpeechLanguage.English
        if (!localSpeechModelInstalled(context, language)) installLocalSpeechModel(context, language)
        val result = transcribeLocalVideo(context, file, language)
        assertTrue(result.text.contains("oven", ignoreCase = true))
        assertTrue(result.cues.all { it.startMs != null && it.endMs != null })
        assertEquals("Кулинария и рецепты", InstagramTopicEvidence.match(
            emptyList(), emptyList(), setOf("Кулинария и рецепты"), listOf(result.evidenceExcerpt()),
        )?.topic)
    }
}
