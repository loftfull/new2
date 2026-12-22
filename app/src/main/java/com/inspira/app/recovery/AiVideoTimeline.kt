package com.inspira.app.recovery

/** A frame is associated by time only. It never verifies or rewrites what was said. */
internal data class VideoMoment(
    val speech: TranscriptCue?,
    val captions: List<AiVideoChapter>,
) {
    val timeMs get() = speech?.startMs ?: captions.firstOrNull()?.timeMs
    val endMs get() = maxOf(speech?.endMs ?: timeMs ?: 0L, captions.lastOrNull()?.timeMs ?: 0L)
    val anchor get() = speech?.startMs?.let { AiVideoChapter(it, speech.text) } ?: captions.firstOrNull()
}

internal fun AiVideoEvidence.windowSpeech() = transcript?.cues.orEmpty().filter {
    !framesOnly && level != AiVideoLevel.Quick && it.text.isNotBlank() && it.startMs?.let(::includes) != false
}

internal fun AiVideoEvidence.timeline(): List<VideoMoment> {
    val cues = windowSpeech()
    val paired = mutableMapOf<Int, MutableList<AiVideoChapter>>()
    val solo = mutableListOf<VideoMoment>()
    val lastSeen = mutableMapOf<String, Long>()
    for (frame in frames?.frames.orEmpty().sortedBy { it.timeMs }) {
        if (!includes(frame.timeMs)) continue
        val time = frame.timeMs
        val nearest = cues.indices.mapNotNull { i ->
            val start = cues[i].startMs ?: return@mapNotNull null
            val gap = maxOf(start - time, time - (cues[i].endMs ?: start), 0L)
            if (gap <= 3_000L) i to gap else null
        }.minByOrNull { it.second }?.first
        val speech = nearest?.let { aiVideoOcrKey(cues[it].text) }.orEmpty()
        // Keep punctuation, case and decimal signs intact for technical instructions.
        val text = frame.usefulText.lineSequence().filter { line ->
            val key = aiVideoOcrKey(line)
            val previous = lastSeen.put(key, time)
            key.isNotBlank() && (previous == null || time - previous > 12_000) &&
                key != speech && !(key.length >= 10 && " $key " in " $speech ")
        }.joinToString("\n")
        if (text.isBlank()) continue
        val caption = AiVideoChapter(time, text, frame = true)
        if (nearest == null) solo += VideoMoment(null, listOf(caption))
        else paired.getOrPut(nearest) { mutableListOf() }.add(caption)
    }
    return (cues.mapIndexed { i, cue -> VideoMoment(cue, paired[i].orEmpty()) } + solo)
        .sortedBy { it.timeMs ?: Long.MAX_VALUE }
}

private val topicWords = Regex("""[\p{L}]{4,}""")
private val transition = Regex("""(?iu)^(?:(?:глава|шаг|часть|chapter|step|part)\s+\d+|(?:переходим|перейдём|перейдем|далее рассмотрим|следующий шаг)(?![\p{L}\p{N}]))""")
private val stopWords = setOf("этот", "того", "затем", "если", "после", "теперь", "чтобы", "когда", "можно", "будет", "this", "that", "with", "then")

private fun VideoMoment.terms(): Set<String> = (listOfNotNull(speech?.text) + captions.map { it.text })
    .flatMap { text -> topicWords.findAll(text.lowercase()).map { it.value }.filterNot { it in stopWords }.map { it.take(5) }.toList() }
    .toSet()

/** Lexical topic shifts, explicit section headings and pauses, anchored to real cues only. */
internal fun List<VideoMoment>.topicChapters(): List<AiVideoChapter> {
    val result = mutableListOf<AiVideoChapter>()
    var previousEnd = 0L
    val vocabulary = mutableSetOf<String>()
    for (moment in this) {
        val point = moment.anchor ?: continue
        val previous = result.lastOrNull()
        val elapsed = point.timeMs - (previous?.timeMs ?: 0L)
        val pause = point.timeMs - previousEnd
        val terms = moment.terms()
        val shift = elapsed >= 6_000 && terms.size >= 3 && vocabulary.size >= 2 && terms.none(vocabulary::contains)
        val heading = transition.containsMatchIn(point.text.trimStart())
        val boundary = elapsed > 0 && (heading || shift || elapsed >= 45_000 ||
            pause >= (if (point.frame) 8_000L else 12_000L))
        val excerpt = point.copy(text = recoveryAiPrefix(aiVideoOcrKey(point.text), 160))
        if (previous == null || boundary) {
            result += excerpt
            vocabulary.clear()
        } else if (previous.frame && !point.frame) {
            result[result.lastIndex] = excerpt
        }
        vocabulary += terms
        previousEnd = maxOf(previousEnd, moment.endMs)
    }
    return result
}

internal fun transcriptVideoChapters(transcript: ParsedTranscript): List<AiVideoChapter> =
    transcript.cues.filter { it.startMs != null && it.text.isNotBlank() }
        .map { VideoMoment(it, emptyList()) }.topicChapters()

private val explicitCommand = Regex("""(?iu)^(?:(?:команда|промпт|промт|запрос|prompt|command)\s*[:—–-]\s*\S|(?:[$>]\s*)?(?:git|npm|pip3?|python3?|docker|adb|curl|ffmpeg|gradle|(?:\./)?gradlew)\s+\S)""")

internal fun AiVideoEvidence.commands(): List<AiVideoChapter> = selectedVideoLines(explicitCommand)

internal fun AiVideoEvidence.selectedVideoLines(pattern: Regex): List<AiVideoChapter> {
    if (level != AiVideoLevel.Deep || framesOnly) return emptyList()
    return timeline().flatMap { moment ->
        (listOfNotNull(moment.anchor?.takeUnless { it.frame }) + moment.captions).flatMap { point ->
            point.text.lines().map(String::trim).filter(pattern::containsMatchIn).map { point.copy(text = it) }
        }
    }.sortedBy { it.timeMs }.distinctBy { aiVideoOcrKey(it.text) }.take(14)
}
