package com.inspira.app.recovery

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag

@Composable
internal fun AiVideoTimestamp(timeMs: Long, approximate: Boolean, onOpen: ((Long) -> Unit)?) {
    val label = if (approximate) "Около ${playbackTime(timeMs)}" else playbackTime(timeMs)
    if (onOpen == null) Text(label, style = HubType.CardTitle)
    else TextButton(onClick = { onOpen(timeMs) }, modifier = Modifier.testTag("ai-video-timestamp-$timeMs")) {
        Text(label, style = HubType.CardTitle)
    }
}

@Composable
internal fun AiVideoTranscriptSection(transcript: ParsedTranscript, onOpen: ((Long) -> Unit)?) {
    var limit by remember(transcript) { mutableIntStateOf(24) }
    transcript.cues.take(limit).forEach { cue ->
        cue.startMs?.let { AiVideoTimestamp(it, false, onOpen) }
        ReviewSpeechWords(cue)
        SelectionContainer { Text(cue.text, style = HubType.Body) }
    }
    if (transcript.cues.size > limit) TextButton(onClick = { limit += 24 }) {
        Text("Показать ещё")
    }
}

@Composable
internal fun AiVideoChapterSection(chapters: List<AiVideoChapter>, onOpen: ((Long) -> Unit)?) {
    var limit by remember(chapters) { mutableIntStateOf(20) }
    Text("Переходы по темам и паузам · фрагменты распознанного текста",
        style = HubType.Metadata, color = HubPalette.Muted)
    chapters.take(limit).forEach { chapter ->
        AiVideoTimestamp(chapter.timeMs, chapter.frame, onOpen)
        SelectionContainer { Text(chapter.text, style = HubType.Body) }
    }
    if (limit < chapters.size) TextButton(onClick = { limit += 20 }) {
        Text("Показать ещё главы")
    }
}

@Composable
internal fun AiVideoFramesSection(scan: AiFrameScan, onOpen: ((Long) -> Unit)?) {
    Text(scan.coverage(), style = HubType.Metadata, color = HubPalette.Muted)
    val end = scan.endMs
    if (end != null) Text("Границы выборки · ${playbackTime(scan.startMs)}–${playbackTime(end)}",
        style = HubType.Metadata, color = HubPalette.Muted)
    scan.frames.forEach { frame ->
        AiVideoTimestamp(frame.timeMs, true, onOpen)
        val useful = frame.usefulText
        if (useful.isNotBlank()) SelectionContainer { Text(useful, style = HubType.Body) }
        else Text("Надпись не удалось прочитать уверенно", style = HubType.Metadata, color = HubPalette.Muted)
        if (useful != frame.text) {
            var raw by rememberSaveable(frame.timeMs, frame.text) { mutableStateOf(false) }
            TextButton(onClick = { raw = !raw }) { Text(if (raw) "Скрыть исходный OCR" else "Показать исходный OCR") }
            if (raw) SelectionContainer { Text(frame.text, style = HubType.Body) }
        }
        if (frame.truncated) Text("Исходное распознавание сокращено", style = HubType.Metadata, color = HubPalette.Muted)
        frame.correctedText?.let { corrected ->
            var open by rememberSaveable(frame.timeMs, corrected) { mutableStateOf(false) }
            TextButton(onClick = { open = !open }) {
                Text(if (open) "Скрыть исправленный вариант" else "Показать исправленный вариант")
            }
            if (open) SelectionContainer { Text(corrected, style = HubType.Body) }
        }
    }
}

@Composable
internal fun AiTranscriptEditor(transcript: ParsedTranscript, enabled: Boolean, onEdit: (Int, String) -> Unit) {
    var limit by remember { mutableIntStateOf(12) }
    transcript.cues.take(limit).forEachIndexed { index, cue ->
        androidx.compose.runtime.key(index) {
            ReviewSpeechWords(cue)
            val timing = listOfNotNull(cue.startMs?.let(::playbackTime), cue.endMs?.let(::playbackTime)).joinToString("–")
            OutlinedTextField(cue.text, { onEdit(index, it) }, Modifier.fillMaxWidth().testTag("ai-transcript-cue-$index"), enabled = enabled,
                label = { Text(timing.ifEmpty { "Фрагмент ${index + 1}" }) }, maxLines = 5)
        }
    }
    if (limit < transcript.cues.size) TextButton(onClick = { limit += 12 }) { Text("Показать ещё фрагменты") }
}

@Composable
private fun ReviewSpeechWords(cue: TranscriptCue) {
    if (cue.reviewWords.isNotEmpty()) Text("Сверьте со звуком · " + cue.reviewWords.joinToString(", "),
        style = HubType.Metadata, color = HubPalette.Accent)
}
