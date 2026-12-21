package com.inspira.app.recovery

import android.content.Context
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject

internal const val AiVideoEvidenceKind = "Речь и кадры видео"

internal data class AiVideoEvidence(
    val windowMs: Long,
    val transcript: ParsedTranscript?,
    val frames: AiFrameScan?,
    val speechIssue: String?,
    val frameIssue: String?,
) {
    val hasContent: Boolean get() = transcript?.cues?.isNotEmpty() == true || frames?.frames?.isNotEmpty() == true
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
    onStage: (String) -> Unit = {}, prepareSpeech: suspend () -> Unit = {},
): AiVideoEvidence {
    val window = minOf(durationMs, LocalSpeechPreviewMs)
    return inspectAiVideo(window, onStage,
        recognizeSpeech = {
            prepareSpeech()
            onStage("Распознаём речь")
            transcribeLocalVideo(context, file, language, maxDurationMs = window)
        },
        recognizeFrames = { scanAiVideoFrames(context, file, window) })
}

private data class TimedEvidence(val timeMs: Long?, val heading: String, val text: String)

internal fun aiVideoEvidenceResult(entry: LibraryEntry, video: JSONObject, evidence: AiVideoEvidence): AiCenterResult {
    val speech = evidence.transcript?.cues.orEmpty()
    val frames = evidence.frames?.frames.orEmpty()
    val speechStatus = evidence.speechIssue ?: if (speech.isEmpty()) "Разборчивая речь не найдена" else "Фрагментов: ${speech.size}"
    val frameStatus = evidence.frameIssue ?: evidence.frames?.let { scan ->
        "Текст на ${scan.frames.size} из ${scan.attempted} точек" +
            (if (scan.failures > 0) " · ошибок: ${scan.failures}" else "")
    }.orEmpty()
    val rows = (speech.map { cue ->
        TimedEvidence(cue.startMs, cue.startMs?.let { "Речь · ${playbackTime(it)}" } ?: "Речь", cue.text)
    } + frames.map { frame ->
        TimedEvidence(frame.timeMs, "Кадр · около ${playbackTime(frame.timeMs)}", frame.text)
    }).sortedBy { it.timeMs ?: Long.MAX_VALUE }
    val text = buildString {
        appendLine("## Речь и кадры")
        appendLine()
        appendLine("Проверенный участок · до ${playbackTime(evidence.windowMs)}")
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
        speech.isNotEmpty() && frames.isNotEmpty() -> "Локальный анализ · речь и кадры"
        evidence.hasContent -> "Локальный анализ · частичный результат"
        else -> "Локальный анализ · текст не найден"
    }
    val sources = if (evidence.hasContent) listOf(aiCenterSource(entry, AiVideoEvidenceKind, text, video)) else emptyList()
    return AiCenterResult(AiCenterTask.Video, text, sources, engine)
}
