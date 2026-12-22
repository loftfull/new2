package com.inspira.app.recovery

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MaterialWorkflowDeviceTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext

    private fun page(vararg lines: String): File {
        val image = Bitmap.createBitmap(1040, 140 + 94 * lines.size, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(image)
            canvas.drawColor(Color.WHITE)
            val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 64f }
            lines.forEachIndexed { i, line -> canvas.drawText(line, 70f, 124f + i * 94f, ink) }
            return File.createTempFile("page-", ".png", app.cacheDir).also { out ->
                out.outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            }
        } finally { image.recycle() }
    }

    @Test fun localRailTicketAfterReopeningTheLibrary() = runBlocking {
        val profile = UUID.randomUUID().toString()
        val photo = page("ПОЕЗД ВАГОН МЕСТО", "125  12  035", "Купе")
        try {
            val (id, attachment) = LibraryStore(app, projectId = profile).use { store ->
                val assets = readSharedAttachments(app, store, listOf(Uri.fromFile(photo)), "image/png")
                val asset = assets.getJSONObject(0)
                val id = store.saveSharedContent("", assets)
                val source = aiCenterSource(checkNotNull(store.find(id)), "Изображение", "", asset)
                val job = runPhotoOcrJob(app, store, AiCenterTask.Text, source) {
                    scanLocalText(app, it, mode = OcrMode.Document, tesseractOnly = true)
                }
                android.util.Log.i("KnowledgeReceipt", job.result.text)
                assertFalse(job.partial)
                assertTrue(job.result.text, job.result.text.contains("**Место** 035"))
                id to asset.text("id")
            }
            LibraryStore(app, projectId = profile).use { store ->
                val item = checkNotNull(store.find(id))
                val context = resolveMaterialAiContext(item, store, attachment)
                assertEquals(MaterialAiSubject.Document, context.subject)
                val chat = RecoveryChatAttachment.Source(checkNotNull(context.source))
                assertTrue(chat.context.text.contains("035"))
                assertTrue(id in store.search("Купе"))
                val proposal = item.librarianAssessment(setOf("Путешествия"), mapOf("Путешествия" to listOf("Билеты")))
                assertEquals("Билеты", proposal.proposal?.section)
            }
        } finally { photo.delete() }
    }

    @Test fun partialCarouselKeepsOriginalPageNumbersAndReferences() = runBlocking {
        val files = listOf(page("Настройка микроскопа"), page("Инструкция"), page("Регулировка окуляра"))
        try {
            LibraryStore(app, projectId = UUID.randomUUID().toString()).use { store ->
                val assets = readSharedAttachments(app, store, files.map { Uri.fromFile(it) }, "image/png")
                val id = store.saveSharedContent("Фото", assets)
                val item = checkNotNull(store.find(id))
                // Simulate one missing download without removing any stored content.
                val slides = carouselOcrSlides(item) {
                    if (it.text("id") == assets.getJSONObject(1).text("id")) null else store.localFile(it)
                }
                val result = scanAiCarousel(item, slides) {
                    scanLocalText(app, checkNotNull(it.file), mode = OcrMode.Document, tesseractOnly = true).text
                }
                android.util.Log.i("KnowledgeReceipt", result.text)
                assertTrue(result.text.contains("микроскопа", true))
                assertTrue(result.text.contains("## Слайд 2\nФайл недоступен"))
                assertTrue(result.text.contains("окуляра", true))
                val note = checkNotNull(store.find(store.saveAiCenterResult(result, result.text)))
                assertEquals(listOf(1, 3), note.aiCenterReferences().map { it.getInt("mediaPosition") })
                assertEquals(listOf(id), note.noteMaterialIds)
            }
        } finally { files.forEach { it.delete() } }
    }
}
