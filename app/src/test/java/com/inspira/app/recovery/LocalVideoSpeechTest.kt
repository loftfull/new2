package com.inspira.app.recovery

import android.content.Context
import android.media.AudioFormat
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LocalVideoSpeechTest {
    @Test fun slowContinuousSpeechGetsMoreTimeButRepeatedBuffersDoNotResetTheDeadline() {
        var nanos = 0L
        val progress = SpeechProgress { nanos }
        for (buffer in 1..5) {
            nanos += 90_000_000_000L
            progress.check(buffer * 64_000L)
        }
        nanos += 100_000_000_000L
        progress.check(5 * 64_000L)
        progress.check(4 * 64_000L)
        progress.check()
        nanos += 80_000_000_000L
        assertThrows(java.io.IOException::class.java) { progress.check(6 * 64_000L) }
        val cold = SpeechProgress { nanos }
        nanos += 180_000_000_000L
        assertThrows(java.io.IOException::class.java) { cold.check() }
    }

    @Test fun clipsDecodedAudioAtBothAbsoluteBoundaries() {
        val rate = 16_000
        val samples = 1_600
        assertEquals(0, audioSampleOffset(179_900_000, 179_950_000, rate, samples))
        assertEquals(800, audioSampleOffset(180_000_000, 179_950_000, rate, samples))
        assertEquals(801, audioSampleOffset(180_000_001, 179_950_000, rate, samples))
        assertEquals(samples, audioSampleOffset(180_050_000, 179_950_000, rate, samples))
        assertEquals(800, audioSampleOffset(0, -50_000, rate, samples))
    }

    @Test fun separatesTimelineGapsFromNormalBufferRounding() {
        assertFalse(speechTimestampDiscontinuity(180_000_000, 16_000, 16_000, 181_001_000))
        assertTrue(speechTimestampDiscontinuity(180_000_000, 16_000, 16_000, 181_200_000))
        assertTrue(speechTimestampDiscontinuity(180_000_000, 16_000, 16_000, 180_920_000))
    }

    @Test fun stereoDecoderSamplesBecomeBoundedMonoPcm() {
        val pcm = ByteBuffer.allocate(8).order(ByteOrder.nativeOrder()).apply {
            putShort(30_000).putShort(10_000).putShort(-30_000).putShort(-30_000)
            flip()
        }
        assertArrayEquals(shortArrayOf(20_000, -30_000), monoPcm(pcm, 2, AudioFormat.ENCODING_PCM_16BIT))
        val floats = ByteBuffer.allocate(8).order(ByteOrder.nativeOrder()).apply {
            putFloat(Float.NaN).putFloat(20f)
            flip()
        }
        assertArrayEquals(shortArrayOf(Short.MAX_VALUE), monoPcm(floats, 2, AudioFormat.ENCODING_PCM_FLOAT))
    }

    @Test fun aThirdDistinctCueIsNeededWhenSpeechIsTheOnlyEvidence() {
        val topics = setOf("Кулинария и рецепты")
        assertNull(InstagramTopicEvidence.match(emptyList(), emptyList(), topics, listOf("Рецепт, тесто, тесто")))
        val match = InstagramTopicEvidence.match(emptyList(), emptyList(), topics,
            listOf("Рецепт, ингредиенты и тесто"))
        assertEquals("Кулинария и рецепты", match?.topic)
        assertNull(InstagramTopicEvidence.match(listOf("Рецепт"), listOf("Рецепт"), topics, listOf("Рецепт")))
    }

    @Test fun editableDraftPreservesBothMillisecondTimestamps() {
        val result = ParsedTranscript(TranscriptFormat.PLAIN, listOf(TranscriptCue(1_234L, 3_908L, "Подготовьте тесто")))
        assertEquals(result.cues, parseAiTranscript(result.asWebVtt()).cues)
    }

    @Test fun splitsSpeechAtActualWordBoundariesForReview() {
        val words = (0 until 27).map { index ->
            JSONObject().put("word", "слово$index").put("start", index * .5 + .125).put("end", index * .5 + .40)
        }
        val cues = speechReviewCues(words, 180_000, 180_000, 196_000)
        assertEquals(3, cues.size)
        assertEquals(180_125L, cues.first().startMs)
        assertEquals(193_400L, cues.last().endMs)
        assertEquals("слово26", cues.last().text)
        assertTrue(cues.all { it.endMs!! - it.startMs!! <= 7_000 })
    }

    @Test fun savedSpeechReclassifiesTheBoundVideoAndRespectsManualTopic() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        LibraryStore(context).use { store ->
            val sha = "a".repeat(64)
            val video = JSONObject().put("id", "clip").put("sha256", sha)
                .put("mimeType", "video/mp4").put("role", "CONTENT")
            val entry = LibraryEntry(JSONObject().put("id", "speech-topic")
                .put("sourceUrl", "https://www.instagram.com/reel/SpeechBoundExample/")
                .put("topic", "Без темы").put("state", "READY").put("attachments", JSONArray().put(video)))
            store.upsert(entry)
            val speech = parseAiTranscript("Рецепт: смешиваем ингредиенты, затем тесто запекаем в духовке.")
            assertFalse(store.saveVideoTranscript(entry.id, "clip", "b".repeat(64), speech))
            assertEquals("Без темы", store.find(entry.id)?.topic)
            assertTrue(store.saveVideoTranscript(entry.id, "clip", sha, speech))
            assertEquals("Кулинария и рецепты", store.find(entry.id)?.topic)
            store.setMaterialTopic(entry.id, "Мои материалы")
            assertTrue(store.saveVideoTranscript(entry.id, "clip", sha, parseAiTranscript("Рецепт теста и ингредиенты.")))
            assertEquals("Мои материалы", store.find(entry.id)?.topic)
        }
    }
}
