package com.inspira.app.recovery

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp

@Composable
private fun AiVideoTimestamp(timeMs: Long, approximate: Boolean, onOpen: ((Long) -> Unit)?) {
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
        SelectionContainer { Text(cue.text, style = HubType.Body) }
    }
    if (transcript.cues.size > limit) TextButton(onClick = { limit += 24 }) {
        Text("Показать ещё")
    }
}

@Composable
internal fun AiVideoChapterSection(chapters: List<AiVideoChapter>, onOpen: ((Long) -> Unit)?) {
    chapters.forEach { chapter ->
        AiVideoTimestamp(chapter.timeMs, chapter.frame, onOpen)
        Text(chapter.text, style = HubType.Body)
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
        SelectionContainer { Text(frame.text, style = HubType.Body) }
        if (frame.truncated) Text("Исходное распознавание сокращено", style = HubType.Metadata, color = HubPalette.Muted)
        if (frame.reviewTokens.isNotEmpty()) Text("Проверьте смешение кириллицы и латиницы · ${frame.reviewTokens.joinToString()}",
            style = HubType.Metadata, color = HubPalette.Muted)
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
internal fun AiVideoResultPreview(text: String) {
    val blocks = remember(text) {
        text.split("\n\n").filter(String::isNotBlank).map { block ->
            val heading = block.substringBefore('\n').takeIf { it.startsWith("#") && it.contains(' ') }
            (heading?.substringAfter(' ') to if (heading == null) block else block.substringAfter('\n', ""))
        }
    }
    var limit by remember(text) { mutableIntStateOf(12) }
    Column(Modifier.fillMaxWidth().testTag("ai-center-result"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((heading, body) in blocks.take(limit)) {
            heading?.let { Text(it, Modifier.semantics { heading() }, style = HubType.CardTitle) }
            if (body.isNotEmpty()) {
                val marked = remember(body) {
                    notePreview(AnnotatedString(body.lineSequence().joinToString("\n") {
                        if (it.startsWith("- ")) "• " + it.drop(2) else it
                    }))
                }
                SelectionContainer { Text(marked, style = HubType.Body) }
            }
        }
        if (blocks.size > limit) TextButton(onClick = { limit += 12 }) { Text("Показать ещё") }
    }
}
