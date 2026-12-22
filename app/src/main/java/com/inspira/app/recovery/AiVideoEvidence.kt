package com.inspira.app.recovery

import android.content.Context
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject
import kotlin.math.roundToLong

internal const val AiVideoEvidenceKind = "Речь и кадры видео"

private fun AiVideoEvidence.includes(timeMs: Long): Boolean =
    timeMs >= startMs && timeMs - startMs < windowMs

internal data class AiVideoWindow(val startMs: Long, val endMs: Long) {
    val durationMs: Long get() = endMs - startMs
}

internal fun aiVideoWindowCount(durationMs: Long): Long =
    if (durationMs <= 0) 0 else (durationMs - 1) / LocalSpeechPreviewMs + 1

internal fun aiVideoWindow(durationMs: Long, index: Long): AiVideoWindow {
    require(index in 0 until aiVideoWindowCount(durationMs))
    val startMs = index * LocalSpeechPreviewMs
    return AiVideoWindow(startMs, startMs + minOf(durationMs - startMs, LocalSpeechPreviewMs))
}

internal data class AiVideoEvidence(
    val windowMs: Long,
    val transcript: ParsedTranscript?,
    val frames: AiFrameScan?,
    val speechIssue: String?,
    val frameIssue: String?,
    val startMs: Long = 0,
    val level: AiVideoLevel = AiVideoLevel.Standard,
    val audioCoverage: AiAudioCoverage? = null,
    val framesOnly: Boolean = false,
)

internal data class AiAudioCoverage(val durationMs: Long, val startMs: Long, val endMs: Long, val segments: Int)

internal fun AiVideoEvidence.isPartial(): Boolean {
    val scan = frames
    if (frameIssue != null || scan == null || scan.extracted == 0 || scan.failures > 0) return true
    if (framesOnly || level == AiVideoLevel.Quick) return false
    val coverage = audioCoverage
    return speechIssue != null || transcript?.cues.isNullOrEmpty() ||
        coverage != null && (coverage.durationMs + 250 < windowMs || coverage.segments > 1)
}

private fun audioTimeLabel(time: Long): String = if (time < 60_000) {
    val seconds = time / 1000
    val tenths = time % 1000 / 100
    if (tenths == 0L) "$seconds с" else "$seconds,$tenths с"
} else playbackTime(time)

internal class AiAudioCoverageTracker {
    private var firstUs: Long? = null
    private var endUs = 0L
    private var durationUs = 0L
    private var segments = 0

    fun add(start: Long, end: Long) {
        if (end <= start || end <= endUs) return
        if (firstUs == null) firstUs = start
        if (segments == 0 || start - endUs > 40_000) segments++
        durationUs += end - maxOf(start, endUs)
        endUs = end
    }

    fun result(): AiAudioCoverage? = firstUs?.let {
        AiAudioCoverage((durationUs / 1000.0).roundToLong(), it / 1000, endUs / 1000, segments)
    }
}

internal suspend fun inspectAiVideo(
    windowMs: Long,
    onStage: (String) -> Unit = {},
    recognizeSpeech: suspend () -> ParsedTranscript,
    recognizeFrames: suspend () -> AiFrameScan,
    includeSpeech: Boolean = true,
): AiVideoEvidence {
    require(windowMs in 1..LocalSpeechPreviewMs)
    var speechIssue: String? = null
    var frameIssue: String? = null
    if (includeSpeech) onStage("Распознаём речь")
    val transcript = if (!includeSpeech) null else try { recognizeSpeech() }
    catch (_: TimeoutCancellationException) { speechIssue = "Истекло время распознавания речи"; null }
    catch (cancelled: CancellationException) { throw cancelled }
    catch (failure: Exception) { speechIssue = failure.message?.take(160) ?: "Речь не распознана"; null }
    catch (_: LinkageError) { speechIssue = "Движок речи недоступен"; null }
    currentCoroutineContext().ensureActive()
    onStage("Распознаём кадры")
    val frames = try { recognizeFrames() }
    catch (cancelled: CancellationException) { throw cancelled }
    catch (_: Exception) { frameIssue = "Не удалось обработать кадры"; null }
    catch (_: LinkageError) { frameIssue = "Движок OCR недоступен"; null }
    currentCoroutineContext().ensureActive()
    return AiVideoEvidence(windowMs, transcript, frames, speechIssue, frameIssue)
}

internal suspend fun inspectLocalAiVideo(
    context: Context, file: File, durationMs: Long, language: LocalSpeechLanguage,
    windowIndex: Long = 0, onStage: (String) -> Unit = {}, level: AiVideoLevel = AiVideoLevel.Standard,
    prepareSpeech: suspend () -> Unit = {},
): AiVideoEvidence {
    val window = aiVideoWindow(durationMs, windowIndex)
    val audio = AiAudioCoverageTracker()
    return inspectAiVideo(window.durationMs, onStage,
        recognizeSpeech = {
            prepareSpeech()
            onStage("Распознаём речь")
            transcribeLocalVideo(context, file, language, maxDurationMs = window.durationMs, startMs = window.startMs,
                onAudioRead = audio::add, splitForReview = true)
        },
        recognizeFrames = { scanAiVideoFrames(context, file, window.durationMs, startMs = window.startMs, level = level) },
        includeSpeech = level != AiVideoLevel.Quick)
        .copy(startMs = window.startMs, level = level, audioCoverage = audio.result())
}

internal fun AiVideoEvidence.audioCoverageLabel(): String {
    if (framesOnly) return "Аудио не анализировалось в режиме «Кадры»"
    if (level == AiVideoLevel.Quick) return "Речь не анализировалась в быстром режиме"
    val cues = transcript?.cues.orEmpty().count { it.startMs?.let(::includes) ?: true }
    val result = speechIssue ?: if (cues == 0) "Разборчивая речь не найдена" else "Фрагментов: $cues"
    val coverage = audioCoverage ?: return result
    val actual = if (coverage.durationMs in 1..99) "менее 0,1 с" else audioTimeLabel(coverage.durationMs)
    return "$result · декодировано $actual из ${audioTimeLabel(windowMs)}" +
        if (coverage.segments > 1) " · участков аудио: ${coverage.segments}" else ""
}

internal fun AiVideoEvidence.frameCoverageLabel(): String =
    frameIssue ?: frames?.coverage() ?: "Кадры недоступны"

internal data class AiVideoChapter(val timeMs: Long, val text: String, val frame: Boolean = false)

internal fun AiVideoEvidence.chapters(): List<AiVideoChapter> {
    if (level == AiVideoLevel.Quick || framesOnly) return emptyList()
    val speech = transcript?.cues.orEmpty().mapNotNull { cue ->
        cue.startMs?.takeIf(::includes)?.let { AiVideoChapter(it, cue.text) }
    }
    val frameText = frames?.frames.orEmpty().filter { includes(it.timeMs) && it.usefulText.isNotBlank() }
        .map { AiVideoChapter(it.timeMs, it.usefulText, frame = true) }
    val interval = if (level == AiVideoLevel.Deep) 18_000L else 30_000L
    return (speech + frameText).sortedBy { it.timeMs }.groupBy { (it.timeMs - startMs) / interval }
        .map { (_, candidates) -> candidates.firstOrNull { !it.frame } ?: candidates.first() }
}

internal fun AiVideoEvidence.instructions(): List<AiVideoChapter> = if (level != AiVideoLevel.Deep || framesOnly) emptyList() else {
    val markers = Regex("(?iu)^(?:шаг\\s+\\d|\\d+[.)]\\s|(?:сначала|затем|после этого|откройте|нажмите|выберите|first|then|click|select)(?![\\p{L}\\p{N}_]))")
    val speech = transcript?.cues.orEmpty().mapNotNull { cue ->
        cue.startMs?.takeIf(::includes)?.let { time ->
            cue.text.trim().takeIf(markers::containsMatchIn)?.let { AiVideoChapter(time, it) }
        }
    }
    val frameSteps = frames?.frames.orEmpty().filter { includes(it.timeMs) }.flatMap { frame ->
        frame.usefulText.lineSequence().map(String::trim).filter(markers::containsMatchIn)
            .map { AiVideoChapter(frame.timeMs, it, frame = true) }.toList()
    }
    (speech + frameSteps).sortedBy(AiVideoChapter::timeMs).distinctBy { aiVideoOcrKey(it.text) }.take(14)
}

private data class TimedEvidence(val timeMs: Long?, val heading: String, val text: String, val frame: Boolean = false)

internal fun aiVideoEvidenceResult(entry: LibraryEntry, video: JSONObject, evidence: AiVideoEvidence): AiCenterResult {
    val speech = evidence.transcript?.cues.orEmpty().filter { it.startMs?.let(evidence::includes) ?: true }
    val frames = evidence.frames?.frames.orEmpty().filter { evidence.includes(it.timeMs) && it.usefulText.isNotBlank() }
        .distinctBy { aiVideoOcrKey(it.usefulText) }
    val sourceMetadata = evidence.level == AiVideoLevel.Quick || evidence.framesOnly
    val hasContent = speech.isNotEmpty() || frames.isNotEmpty() || sourceMetadata
    val rows = (speech.map { cue ->
        TimedEvidence(cue.startMs, cue.startMs?.let { "Речь · ${playbackTime(it)}" } ?: "Речь", cue.text)
    } + frames.map { frame ->
        TimedEvidence(frame.timeMs, "Кадр · около ${playbackTime(frame.timeMs)}", frame.usefulText, frame = true)
    }).sortedBy { it.timeMs ?: Long.MAX_VALUE }
    val previewRows = (rows.filterNot(TimedEvidence::frame).take(3) + rows.filter(TimedEvidence::frame).take(2))
        .sortedBy { it.timeMs ?: Long.MAX_VALUE }
    val text = buildString {
        appendLine("## Речь и кадры")
        appendLine()
        appendLine("Выбранный участок · ${playbackTime(evidence.startMs)}–${playbackTime(evidence.startMs + evidence.windowMs)}")
        appendLine("Режим · ${if (evidence.framesOnly) "Кадры · ${evidence.level.label}" else evidence.level.label}")
        appendLine("Речь · ${evidence.audioCoverageLabel()}")
        appendLine("Кадры · ${evidence.frameCoverageLabel()}")
        if (sourceMetadata) {
            appendLine("\n### Метаданные видео")
            appendLine(recoveryAiPrefix(entry.readerTitle, 200))
            video.optLong("durationMs").takeIf { it > 0 }?.let { appendLine("Продолжительность · ${playbackTime(it)}") }
            video.text("mimeType").takeIf(String::isNotBlank)?.let { appendLine("Формат · $it") }
        }
        if (evidence.level != AiVideoLevel.Quick && !evidence.framesOnly) {
            val chapters = evidence.chapters()
            if (chapters.isNotEmpty()) {
                appendLine("\n### Навигация по распознанному тексту")
                chapters.forEach { appendLine("- ${if (it.frame) "около " else ""}${playbackTime(it.timeMs)} · ${recoveryAiPrefix(it.text, 160).literalVideoMarkdown()}") }
            }
        }
        val steps = evidence.instructions()
        if (steps.isNotEmpty()) {
            appendLine("\n### Шаги из распознанного текста")
            steps.forEach { appendLine("- ${if (it.frame) "около " else ""}${playbackTime(it.timeMs)} · ${recoveryAiPrefix(it.text, 160).literalVideoMarkdown()}") }
        }
        if (evidence.level == AiVideoLevel.Deep && !evidence.framesOnly) {
            val links = rows.filterNot(TimedEvidence::frame).flatMap { linksFromText(it.text) }.distinct().take(8)
            if (links.isNotEmpty()) {
                appendLine("\n### Ссылки в распознанном тексте")
                links.forEach { appendLine("- ${recoveryAiPrefix(it, 280)}") }
            }
        }
        val perRow = 320
        var shortened = frames.any(AiFrameText::truncated)
        for (row in previewRows) {
            val excerpt = recoveryAiPrefix(row.text, perRow)
            if (excerpt.length < row.text.length) shortened = true
            appendLine()
            appendLine("### ${row.heading}")
            appendLine(excerpt.literalVideoMarkdown())
        }
        if (shortened || previewRows.size < rows.size) appendLine("\nВ отчёте приведены выдержки распознавания.")
    }.trimEnd()
    val engine = when {
        speech.isNotEmpty() && frames.isNotEmpty() && !evidence.isPartial() -> "Локальный анализ · речь и выборочные кадры"
        evidence.isPartial() && hasContent -> "Локальный анализ · частичный результат"
        speech.isNotEmpty() -> "Локальное распознавание речи"
        sourceMetadata && frames.isNotEmpty() -> "Локальный анализ · выборочные кадры"
        sourceMetadata -> "Локальный анализ · метаданные"
        hasContent -> "Локальный анализ · частичный результат"
        else -> "Локальный анализ · текст не найден"
    }
    val sources = if (hasContent) {
        val marks = rows.mapNotNull { row -> row.timeMs?.let { AiVideoMark(it, row.frame) } }
            .distinct().take(AiVideoMarkLimit)
        listOf(aiCenterSource(entry, AiVideoEvidenceKind, text, video).copy(videoMarks = marks))
    } else emptyList()
    return AiCenterResult(AiCenterTask.Video, text, sources, engine, listOf(evidence))
}

private fun String.literalVideoMarkdown(): String = buildString {
    for (character in this@literalVideoMarkdown) {
        if (character in "\\`*_[]<>#+|!-") append('\\')
        append(character)
    }
}
