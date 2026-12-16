package com.inspira.app.recovery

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
