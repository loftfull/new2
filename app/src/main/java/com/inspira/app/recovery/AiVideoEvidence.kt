package com.inspira.app.recovery

import android.content.Context
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject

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
) {
}

internal suspend fun inspectAiVideo(
    windowMs: Long,
    onStage: (String) -> Unit = {},
    recognizeSpeech: suspend () -> ParsedTranscript,
    recognizeFrames: suspend () -> AiFrameScan,
): AiVideoEvidence {
    require(windowMs in 1..LocalSpeechPreviewMs)
    var speechIssue: String? = null
    var frameIssue: String? = null
    onStage("Распознаём речь")
    val transcript = try { recognizeSpeech() }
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
    windowIndex: Long = 0, onStage: (String) -> Unit = {}, prepareSpeech: suspend () -> Unit = {},
): AiVideoEvidence {
    val window = aiVideoWindow(durationMs, windowIndex)
    return inspectAiVideo(window.durationMs, onStage,
        recognizeSpeech = {
            prepareSpeech()
            onStage("Распознаём речь")
            transcribeLocalVideo(context, file, language, maxDurationMs = window.durationMs, startMs = window.startMs)
        },
        recognizeFrames = { scanAiVideoFrames(context, file, window.durationMs, startMs = window.startMs) })
        .copy(startMs = window.startMs)
}

private data class TimedEvidence(val timeMs: Long?, val heading: String, val text: String, val frame: Boolean = false)

internal fun aiVideoEvidenceResult(entry: LibraryEntry, video: JSONObject, evidence: AiVideoEvidence): AiCenterResult {
    val speech = evidence.transcript?.cues.orEmpty().filter { it.startMs?.let(evidence::includes) ?: true }
    val frames = evidence.frames?.frames.orEmpty().filter { evidence.includes(it.timeMs) }
    val hasContent = speech.isNotEmpty() || frames.isNotEmpty()
    val speechStatus = evidence.speechIssue ?: if (speech.isEmpty()) "Разборчивая речь не найдена" else "Фрагментов: ${speech.size}"
    val frameStatus = evidence.frameIssue ?: evidence.frames?.let { scan ->
        "Выборочная проверка · извлечено ${scan.extracted} из ${scan.attempted} кадров · с текстом: ${frames.size}" +
            (if (scan.failures > 0) " · ошибок: ${scan.failures}" else "")
    }.orEmpty()
    val rows = (speech.map { cue ->
        TimedEvidence(cue.startMs, cue.startMs?.let { "Речь · ${playbackTime(it)}" } ?: "Речь", cue.text)
    } + frames.map { frame ->
        TimedEvidence(frame.timeMs, "Кадр · около ${playbackTime(frame.timeMs)}", frame.text, frame = true)
    }).sortedBy { it.timeMs ?: Long.MAX_VALUE }
    val text = buildString {
        appendLine("## Речь и кадры")
        appendLine()
        appendLine("Выбранный участок · ${playbackTime(evidence.startMs)}–${playbackTime(evidence.startMs + evidence.windowMs)}")
        appendLine("Речь · $speechStatus")
        appendLine("Кадры · $frameStatus")
        val perRow = if (rows.isEmpty()) 0 else
            ((AiCenterAnswerLimit - length - 160) / rows.size - 45).coerceIn(1, 1800)
        var shortened = frames.any(AiFrameText::truncated)
        for (row in rows) {
            val excerpt = recoveryAiPrefix(row.text, perRow)
            if (excerpt.length < row.text.length) shortened = true
            appendLine()
            appendLine("### ${row.heading}")
            appendLine(excerpt)
        }
        if (shortened) appendLine("\nНекоторые фрагменты сокращены по размеру заметки.")
    }.trimEnd()
    val engine = when {
        speech.isNotEmpty() && frames.isNotEmpty() && (evidence.frames?.failures ?: 0) == 0 -> "Локальный анализ · речь и выборочные кадры"
        hasContent -> "Локальный анализ · частичный результат"
        else -> "Локальный анализ · текст не найден"
    }
    val sources = if (hasContent) {
        val marks = rows.mapNotNull { row -> row.timeMs?.let { AiVideoMark(it, row.frame) } }
            .distinct().take(AiVideoMarkLimit)
        listOf(aiCenterSource(entry, AiVideoEvidenceKind, text, video).copy(videoMarks = marks))
    } else emptyList()
    return AiCenterResult(AiCenterTask.Video, text, sources, engine)
}
