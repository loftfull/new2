package com.inspira.app.recovery

import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject

internal data class CarouselOcrSlide(val position: Int, val asset: JSONObject, val file: File?)

internal data class CarouselOcrProgress(val inspected: Int, val total: Int)

internal fun carouselOcrSlides(entry: LibraryEntry, fileFor: (JSONObject) -> File?): List<CarouselOcrSlide> =
    galleryAssets(entry, null).mapIndexedNotNull { index, asset ->
        if (asset.text("mimeType").startsWith("image/")) CarouselOcrSlide(index + 1, asset, fileFor(asset)) else null
    }

internal suspend fun scanAiCarousel(
    entry: LibraryEntry,
    slides: List<CarouselOcrSlide>,
    onProgress: (CarouselOcrProgress) -> Unit = {},
    recognize: suspend (CarouselOcrSlide) -> String,
): AiCenterResult {
    require(slides.isNotEmpty())
    require(slides.size <= AiCarouselReferenceLimit) { "Для одного результата доступно до $AiCarouselReferenceLimit изображений" }
    val perSlide = AiCenterAnswerLimit / slides.size - 100
    var read = 0
    var missing = 0
    var empty = 0
    var failed = 0
    var shortened = 0
    val sources = mutableListOf<AiCenterSource>()
    val sections = mutableListOf<String>()
    for ((index, slide) in slides.withIndex()) {
        currentCoroutineContext().ensureActive()
        val file = slide.file
        val body = if (file == null || !file.isFile || file.length() == 0L) {
            missing++
            "Файл недоступен"
        } else {
            val text = try { recognize(slide).trim() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { null }
            currentCoroutineContext().ensureActive()
            when {
                text == null -> {
                    failed++
                    "Ошибка распознавания"
                }
                text.isBlank() -> {
                    empty++
                    "Текст не найден"
                }
                else -> {
                    read++
                    val excerpt = recoveryAiPrefix(text, perSlide)
                    if (excerpt.length < text.length) shortened++
                    sources += aiCenterSource(entry, AiCarouselSourceKind, excerpt, slide.asset)
                        .copy(mediaPosition = slide.position, truncated = excerpt.length < text.length)
                    if (excerpt.length < text.length) "$excerpt\n\n[Текст сокращён]" else excerpt
                }
            }
        }
        sections += "## Слайд ${slide.position}\n$body"
        onProgress(CarouselOcrProgress(index + 1, slides.size))
    }
    val status = buildList {
        add("Локальный OCR · текст: $read из ${slides.size}")
        if (missing > 0) add("файлов недоступно: $missing")
        if (empty > 0) add("без текста: $empty")
        if (failed > 0) add("ошибок: $failed")
        if (shortened > 0) add("сокращено: $shortened")
    }.joinToString(" · ")
    return AiCenterResult(AiCenterTask.Text, sections.joinToString("\n\n"), sources, status)
}
