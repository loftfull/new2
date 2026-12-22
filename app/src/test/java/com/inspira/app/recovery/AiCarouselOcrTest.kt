package com.inspira.app.recovery

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AiCarouselOcrTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun scansAcrossOriginalSlidePositionsAndSavesEveryRecognizedSource() = runBlocking {
        val assets = (1..16).map { slide -> asset(slide, if (slide == 3) "video/mp4" else "image/jpeg") }
        val files = assets.filter { it.text("id") != "slide-5" }.associate { asset ->
            asset.text("id") to folder.newFile(asset.text("id")).apply { writeText("fixture") }
        }
        val context = ApplicationProvider.getApplicationContext<Context>()
        LibraryStore(context).use { store ->
            val poster = asset(17).put("role", "POSTER")
            val frame = asset(18).put("role", "FRAME")
            val id = store.saveSharedContent("Карусель", JSONArray(assets + poster + frame))
            val source = checkNotNull(store.find(id))
            val slides = carouselOcrSlides(source) { files[it.text("id")] }
            val visits = mutableListOf<String>()
            val progress = mutableListOf<CarouselOcrProgress>()
            val result = scanAiCarousel(source, slides, progress::add) { slide ->
                val file = checkNotNull(slide.file)
                visits += file.name
                when (file.name) {
                    "slide-6" -> "  "
                    "slide-7" -> error("fixture decoder failed")
                    else -> "Текст ${file.name}"
                }
            }
            assertEquals(14, visits.size)
            assertFalse("slide-3" in visits)
            assertEquals("slide-16", visits.last())
            assertEquals((1..15).toList(), progress.map { it.inspected })
            assertTrue(result.engine.contains("текст: 12 из 15"))
            assertTrue(result.text.contains("## Слайд 5\nФайл недоступен"))
            assertTrue(result.text.contains("## Слайд 6\nТекст не найден"))
            assertTrue(result.text.contains("## Слайд 7\nОшибка распознавания"))
            assertTrue(result.text.contains("## Слайд 16\nТекст slide-16"))
            val noteId = store.saveAiCenterResult(result, result.text)
            val note = checkNotNull(store.find(noteId))
            val refs = note.aiCenterReferences()
            assertEquals(12, refs.size)
            assertEquals(16, refs.last().getInt("mediaPosition"))
            assertEquals("slide-16", refs.last().text("attachmentId"))
            assertEquals(AiCenterReferenceTarget(id, "slide-16"), resolveAiCenterReferenceTarget(refs.last(), listOf(source)))
            assertEquals(listOf(id), note.noteMaterialIds)
        }
    }

    @Test fun followsGalleryOrderWhenStoredAttachmentsAreReversed() {
        val ordered = listOf(asset(1), asset(2, "video/mp4"), asset(3))
        val entry = LibraryEntry(JSONObject().put("id", "ordered").put("sourceUrl", "https://www.instagram.com/p/example/")
            .put("attachments", JSONArray(ordered.reversed()))
            .put("webPublication", JSONObject().put("instagramOriginalIds", JSONArray(listOf("slide-1", "slide-2", "slide-3")))))
        val slides = carouselOcrSlides(entry) { null }
        assertEquals(listOf(1, 3), slides.map { it.position })
        assertEquals(listOf("slide-1", "slide-3"), slides.map { it.asset.text("id") })
    }

    @Test fun countsTruncationWithoutLosingFinalSlideAndPropagatesCancellation() = runBlocking {
        val source = LibraryEntry(JSONObject().put("id", "original").put("title", "Карусель"))
        val file = folder.newFile().apply { writeText("fixture") }
        val slides = (1..MaxCarouselPhotos).map { CarouselOcrSlide(it, asset(it), file) }
        val output = scanAiCarousel(source, slides) { "Длинная строка 📚 ".repeat(600) }
        assertTrue(output.text.length <= AiCenterAnswerLimit)
        assertTrue(output.text.contains("## Слайд $MaxCarouselPhotos"))
        assertTrue(output.engine.contains("сокращено: $MaxCarouselPhotos"))
        assertTrue(output.sources.all(AiCenterSource::truncated))
        var seen = 0
        try {
            scanAiCarousel(source, slides) {
                if (++seen == 2) throw CancellationException("Test")
                "Текст"
            }
            fail("Cancellation must propagate")
        } catch (_: CancellationException) {
            assertEquals(2, seen)
        }
    }

    private fun asset(slide: Int, mime: String = "image/jpeg") = JSONObject()
        .put("id", "slide-$slide").put("mimeType", mime).put("sha256", slide.toString().padStart(64, '0'))
}
