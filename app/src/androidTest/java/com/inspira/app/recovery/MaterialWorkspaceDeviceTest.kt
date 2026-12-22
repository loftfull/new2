package com.inspira.app.recovery

import android.graphics.BitmapFactory
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class MaterialWorkspaceDeviceTest {
    @Test fun framesWithTimeAndTranscript() = runBlocking {
        val runner = InstrumentationRegistry.getInstrumentation()
        val clip = runner.targetContext.cacheDir.resolve("review32.mp4")
        try {
            runner.context.assets.open("microscope.mp4").use { stream ->
                clip.outputStream().use { stream.copyTo(it) }
            }
            val before = hash(clip)
            val sample = videoStoryboard(clip, before, "[0:01] Проверяем микроскоп")
            assertEquals(4, sample.frameTimes.distinct().size)
            assertTrue(sample.frameTimes.zipWithNext().all { it.first < it.second })
            assertTrue(sample.evidence!!.text.contains("Проверяем микроскоп"))
            assertNull(sample.evidence!!.safeUrl)
            val image = BitmapFactory.decodeByteArray(sample.jpeg, 0, sample.jpeg.size)
            assertEquals(1280, image.width)
            assertEquals(1280, image.height)
            image.recycle()
            assertEquals(before, hash(clip))
            assertTrue(runCatching { videoStoryboard(clip, "other", null) }.isFailure)
        } finally { clip.delete() }
        Unit
    }

    @Test fun neuralSimilarityWithPinnedModel() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val root = app.cacheDir.resolve("neural32")
        assumeTrue(semanticInstalled(root))
        val scores = LocalSemanticSearch.scores(root, "Как сохранить деньги?", listOf(
            "Способы накопления сбережений и защиты личных финансов",
            "Прогноз погоды на побережье и температура воды",
            "Уход за волосами после окрашивания")) {}
        android.util.Log.i("KnowledgeNeural", "finance/weather/hair = $scores")
        assertTrue(scores[0] > scores[1] && scores[0] > scores[2])
    }

    @Test fun russianWordSequenceAndTimings() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val fixture = InstrumentationRegistry.getArguments().getString("russian_fixture")
        assumeTrue(fixture != null)
        val language = LocalSpeechLanguage.Russian
        val dest = context.noBackupFilesDir.resolve("speech-models").apply { mkdirs() }.resolve(language.model)
        if (!localSpeechModelInstalled(context, language)) {
            installSpeechModelArchive(context.cacheDir.resolve("${language.model}.zip"), dest, language)
        }
        val result = transcribeLocalVideo(context, context.cacheDir.resolve(requireNotNull(fixture)), language)
        assertTrue(result.cues.all { it.endMs!! > it.startMs!! && it.endMs!! <= 9100 })
        assertTrue(result.cues.size >= 2)
        assertTrue(result.cues.joinToString(" ") { it.text }.contains("один два три четыре пять"))
        assertEquals(result.cues, parsedTranscript(transcriptJson(result))!!.cues)
    }
}
