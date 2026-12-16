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
