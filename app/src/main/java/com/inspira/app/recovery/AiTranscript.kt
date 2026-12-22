package com.inspira.app.recovery

import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup

internal enum class TranscriptFormat { SRT, WEBVTT, PLAIN }
internal data class TranscriptCue(val startMs: Long?, val endMs: Long?, val text: String, val reviewWords: List<String> = emptyList())
internal data class ParsedTranscript(val format: TranscriptFormat, val cues: List<TranscriptCue>) {
    val text: String get() = cues.joinToString("\n\n") { it.text }
}
internal data class TranscriptChapter(val startMs: Long, val title: String)
internal data class StoredVideoTranscript(val transcript: ParsedTranscript, val importedAt: Long)

private const val TRANSCRIPT_INPUT_LIMIT = 256_000
private const val TRANSCRIPT_TEXT_LIMIT = 200_000
private const val TRANSCRIPT_CUE_LIMIT = 4_000
private const val MAX_CUE_TIME = 360_000_000L
private val clock = Regex("(?:(\\d{1,3}):)?(\\d{1,2}):(\\d{2})(?:[.,](\\d{1,3}))?")
private val timingLine = Regex("^\\s*(\\S+)\\s+-->\\s+(\\S+)(?:\\s+.*)?$")

private fun cueTime(raw: String): Long {
    val match = clock.matchEntire(raw) ?: throw IllegalArgumentException("Некорректная временная метка транскрипта")
    val hours = match.groupValues[1].toLongOrNull() ?: 0L
    val minutes = match.groupValues[2].toLong()
    val seconds = match.groupValues[3].toLong()
    require(minutes < 60 && seconds < 60) { "Некорректная временная метка транскрипта" }
    val millis = match.groupValues[4].padEnd(3, '0').toLongOrNull() ?: 0L
    return ((hours * 60 + minutes) * 60 + seconds) * 1000 + millis
}

private fun spokenText(raw: String): String {
    val withoutVttTimes = raw.replace(Regex("<\\d{1,3}:\\d{2}(?::\\d{2})?[.,]\\d{3}>"), "")
    return withoutVttTimes.lineSequence().map { line ->
        // Strip subtitle styling without executing or fetching HTML. Preserve spoken line breaks.
        Jsoup.parseBodyFragment(line).apply { select("script,style").remove() }.text()
            .replace('\u00a0', ' ').replace(Regex("[ \\t]+"), " ").trim()
    }.filter(String::isNotBlank).joinToString("\n")
}

internal fun parseAiTranscript(raw: String): ParsedTranscript {
    require(raw.length <= TRANSCRIPT_INPUT_LIMIT) { "Транскрипт слишком большой (до 256 000 символов)" }
    val input = raw.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n').trim()
    require(input.isNotBlank()) { "Транскрипт пуст" }
    val vtt = input.lineSequence().first().matches(Regex("WEBVTT(?:[ \\t].*)?"))
    val subtitles = vtt || input.lineSequence().any { Regex("^\\s*\\d{1,3}:\\d{2}[^\\n]*-->").containsMatchIn(it) }
    val cues = mutableListOf<TranscriptCue>()
    if (subtitles) {
        val groups = input.split(Regex("\n[ \\t]*\n"))
        for ((index, group) in groups.withIndex()) {
            val lines = group.lines()
            if (vtt && index == 0 && lines.first().startsWith("WEBVTT")) continue
            if (vtt && (lines.first().matches(Regex("NOTE(?:[ \\t].*)?")) || lines.first() in setOf("STYLE", "REGION"))) continue
            val position = lines.indexOfFirst { "-->" in it }
            require(position in 0..1) { "Некорректный блок субтитров" }
            val timing = timingLine.matchEntire(lines[position]) ?: throw IllegalArgumentException("Некорректные метки субтитров")
            val start = cueTime(timing.groupValues[1])
            val end = cueTime(timing.groupValues[2])
            require(end >= start && end <= MAX_CUE_TIME) { "Конец субтитра раньше начала или за пределами допустимого времени" }
            val text = spokenText(lines.drop(position + 1).joinToString("\n"))
            if (text.isNotBlank()) cues += TranscriptCue(start, end, text)
            require(cues.size <= TRANSCRIPT_CUE_LIMIT) { "Слишком много строк субтитров" }
        }
    } else {
        // Plain transcripts may contain cue timestamps, but ordinary prose gets no synthetic timing.
        var start: Long? = null
        val paragraph = mutableListOf<String>()
        fun flush() {
            val text = paragraph.joinToString("\n").trim()
            if (text.isNotBlank()) cues += TranscriptCue(start, null, text)
            paragraph.clear()
        }
        for (line in input.lines()) {
            // Separate matching here avoids fragile nested capture indices in the clock expression.
            val bracket = Regex("^\\s*\\[([^]]+)\\](?:\\s+|$)(.*)$").matchEntire(line)
            val naked = Regex("^\\s*(\\d{1,3}:\\d{2}(?::\\d{2})?(?:[.,]\\d{1,3})?)(?:\\s+|$)(.*)$").matchEntire(line)
            val mark = bracket?.takeIf { clock.matches(it.groupValues[1]) } ?: naked
            if (mark != null && clock.matches(mark.groupValues[1])) {
                flush()
                val time = cueTime(mark.groupValues[1])
                require(time <= MAX_CUE_TIME) { "Временная метка слишком большая" }
                start = time
                mark.groupValues[2].trim().takeIf(String::isNotBlank)?.let(paragraph::add)
            } else if (line.isBlank()) {
                flush()
                start = null
            } else paragraph += line.trim()
            require(cues.size <= TRANSCRIPT_CUE_LIMIT) { "Слишком много фрагментов транскрипта" }
        }
        flush()
    }
    val parsed = ParsedTranscript(if (vtt) TranscriptFormat.WEBVTT else if (subtitles) TranscriptFormat.SRT else TranscriptFormat.PLAIN, cues)
    validateTranscript(parsed)
    return parsed
}

private fun validateTranscript(parsed: ParsedTranscript) {
    require(parsed.cues.isNotEmpty() && parsed.cues.size <= TRANSCRIPT_CUE_LIMIT) { "В транскрипте нет текста или слишком много фрагментов" }
    require(parsed.text.length <= TRANSCRIPT_TEXT_LIMIT) { "Текст транскрипта слишком большой" }
    var last = -1L
    for (cue in parsed.cues) {
        require(cue.text.isNotBlank()) { "Пустой фрагмент транскрипта" }
        cue.startMs?.let {
            require(it in 0..MAX_CUE_TIME && it >= last) { "Временные метки должны идти по порядку" }
            last = it
        }
        cue.endMs?.let { require(cue.startMs != null && it in cue.startMs..MAX_CUE_TIME) { "Некорректный конец фрагмента" } }
    }
}

/** Navigation excerpts sampled only at real cue times; these are not inferred chapter titles. */
internal fun transcriptChapters(parsed: ParsedTranscript, intervalMs: Long = 60_000L, maxChapters: Int = 40): List<TranscriptChapter> {
    require(intervalMs > 0 && maxChapters in 1..100)
    val result = mutableListOf<TranscriptChapter>()
    for (cue in parsed.cues) {
        val time = cue.startMs ?: continue
        if (result.isEmpty() || time - result.last().startMs >= intervalMs) {
            result += TranscriptChapter(time, cue.text.replace(Regex("\\s+"), " ").take(100))
            if (result.size == maxChapters) break
        }
    }
    return result
}

internal fun transcriptJson(parsed: ParsedTranscript): JSONObject = JSONObject()
    .put("format", parsed.format.name).put("text", parsed.text)
    .put("cues", JSONArray(parsed.cues.map { cue -> JSONObject().put("text", cue.text).apply {
        if (cue.reviewWords.isNotEmpty()) put("reviewWords", JSONArray(cue.reviewWords))
        cue.startMs?.let { put("startMs", it) }; cue.endMs?.let { put("endMs", it) }
    } }))

internal fun parsedTranscript(value: Any?): ParsedTranscript? = runCatching {
    when (value) {
        is String -> parseAiTranscript(value)
        is JSONObject -> {
            val cues = value.optJSONArray("cues")?.objects()
            if (!cues.isNullOrEmpty()) ParsedTranscript(
                runCatching { TranscriptFormat.valueOf(value.text("format")) }.getOrDefault(TranscriptFormat.PLAIN),
                cues.map { TranscriptCue(if (it.has("startMs") && !it.isNull("startMs")) it.getLong("startMs") else null,
                    if (it.has("endMs") && !it.isNull("endMs")) it.getLong("endMs") else null, it.text("text"),
                    it.optJSONArray("reviewWords")?.strings().orEmpty().filter { word -> word.length in 1..80 && word in it.text("text") }.take(13)) },
            ).also(::validateTranscript)
            else parseAiTranscript(value.text("text"))
        }
        else -> null
    }
}.getOrNull()

private fun LibraryEntry.transcriptBinding(attachmentId: String?): Pair<String, String>? {
    if (attachmentId != null) {
        val asset = content.singleOrNull { it.text("id") == attachmentId && it.text("mimeType").startsWith("video/") } ?: return null
        val sha = asset.text("sha256").lowercase()
        return sha.takeIf { it.matches(Regex("[a-f0-9]{64}")) }?.let { attachmentId to it }
    }
    if (content.any { it.text("mimeType").startsWith("video/") }) return null
    if (youtubeVideoId(url) == null && instagramPostIdentity(url)?.first !in setOf("reel", "tv")) return null
    return runCatching { "" to canonicalUrl(url) }.getOrNull()
}

/** Append versions and reject late work for replaced/deleted video content. Never edits source text or notes. */
internal fun LibraryStore.saveVideoTranscript(
    materialId: String,
    attachmentId: String?,
    expectedSha256: String?,
    transcript: ParsedTranscript,
    expectedSourceUrl: String? = null,
): Boolean = synchronized(this) {
    validateTranscript(transcript)
    val entry = find(materialId) ?: return@synchronized false
    val binding = entry.transcriptBinding(attachmentId) ?: return@synchronized false
    if (attachmentId != null) {
        if (binding.second != expectedSha256?.lowercase()) return@synchronized false
    } else if (expectedSourceUrl == null || runCatching { canonicalUrl(expectedSourceUrl) }.getOrNull() != binding.second) return@synchronized false
    edit(materialId) { record ->
        val versions = record.optJSONArray("recoveryVideoTranscripts") ?: JSONArray()
        val json = transcriptJson(transcript).put("sourceAttachmentId", binding.first).put("importedAt", System.currentTimeMillis())
            .put(if (attachmentId == null) "sourceUrl" else "sourceSha256", binding.second)
        val duplicate = versions.objects().lastOrNull()?.let { old ->
            old.text("sourceAttachmentId") == binding.first && old.text(if (attachmentId == null) "sourceUrl" else "sourceSha256") == binding.second &&
                old.text("format") == json.text("format") && old.optJSONArray("cues")?.toString() == json.optJSONArray("cues")?.toString()
        } == true
        if (!duplicate) versions.put(json)
        require(versions.length() <= 20 && versions.objects().sumOf { it.text("text").length } <= 1_000_000) {
            "Превышен лимит сохранённых версий транскрипта"
        }
        record.put("recoveryVideoTranscripts", versions)
        if (attachmentId != null && entry.source == "Instagram" && !entry.needsImport && !entry.hasReaderBodyOverride) {
            val match = InstagramTopicEvidence.match(listOf(entry.description, entry.sharedCaption),
                entry.activeSearchScans().take(4), instagramTopics(), LibraryEntry(record).boundTopicSpeech())
            record.applyInstagramTopic(match, verifiedContent = false)
        }
    }
    true
}

internal fun LibraryEntry.videoTranscripts(attachmentId: String?): List<StoredVideoTranscript> {
    val binding = transcriptBinding(attachmentId) ?: return emptyList()
    return json.optJSONArray("recoveryVideoTranscripts")?.objects().orEmpty().take(20).mapNotNull { stored ->
        val source = stored.text(if (attachmentId == null) "sourceUrl" else "sourceSha256")
        if (stored.text("sourceAttachmentId") != binding.first || source != binding.second) null
        else parsedTranscript(stored)?.let { StoredVideoTranscript(it, stored.optLong("importedAt")) }
    }
}

internal fun LibraryEntry.boundTopicSpeech(): List<String> = content.asSequence()
    .filter { it.text("mimeType").startsWith("video/") }.take(3)
    .mapNotNull { videoTranscripts(it.text("id")).lastOrNull()?.transcript?.evidenceExcerpt() }
    .toList()

internal fun ParsedTranscript.evidenceExcerpt(): String = buildString {
    for (cue in cues) {
        val space = 4_000 - length
        if (space <= 1) break
        if (isNotEmpty()) append(' ')
        append(cue.text.take(space - 1))
    }
}

internal fun ParsedTranscript.asWebVtt(): String = buildString {
    fun timestamp(ms: Long): String = "%02d:%02d:%02d.%03d".format(java.util.Locale.ROOT,
        ms / 3_600_000, (ms / 60_000) % 60, (ms / 1_000) % 60, ms % 1_000)
    append("WEBVTT\n\n")
    for (cue in cues) {
        val start = cue.startMs ?: continue
        val end = cue.endMs ?: continue
        append(timestamp(start)).append(" --> ").append(timestamp(end)).append('\n')
        append(cue.text).append("\n\n")
    }
}

/** Existing payload candidates must be attached to this video, or unambiguous for the sole video target. */
internal fun LibraryEntry.availableVideoTranscript(attachmentId: String?): ParsedTranscript? {
    videoTranscripts(attachmentId).lastOrNull()?.let { return it.transcript }
    val binding = transcriptBinding(attachmentId) ?: return null
    val asset = if (attachmentId != null) content.singleOrNull { it.text("id") == attachmentId } else null
    for (field in listOf("transcript", "transcriptText", "subtitles")) {
        val candidate = asset?.opt(field)
        if (candidate is JSONObject &&
            ((candidate.text("sourceAttachmentId").isNotBlank() && candidate.text("sourceAttachmentId") != binding.first) ||
                (candidate.text("sourceSha256").isNotBlank() && candidate.text("sourceSha256") != binding.second))) continue
        parsedTranscript(candidate)?.let { return it }
    }
    val soleTarget = attachmentId == null || content.count { it.text("mimeType").startsWith("video/") } == 1
    if (!soleTarget) return null
    for (container in listOfNotNull(json, json.optJSONObject("externalPublication"), json.optJSONObject("publication"))) {
        for (field in listOf("transcript", "transcriptText", "subtitles")) {
            val value = container.opt(field)
            if (value is JSONObject) {
                if (value.text("sourceAttachmentId").isNotBlank() && value.text("sourceAttachmentId") != binding.first) continue
                if (value.text("sourceSha256").isNotBlank() && value.text("sourceSha256") != binding.second) continue
                if (value.text("sourceUrl").isNotBlank() && runCatching { canonicalUrl(value.text("sourceUrl")) }.getOrNull() != runCatching { canonicalUrl(url) }.getOrNull()) continue
            }
            parsedTranscript(value)?.let { return it }
        }
    }
    return null
}
