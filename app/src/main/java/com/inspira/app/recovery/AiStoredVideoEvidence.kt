package com.inspira.app.recovery

import org.json.JSONArray
import org.json.JSONObject

internal fun AiVideoEvidence.storedJson(): JSONObject = JSONObject()
    .put("start", startMs).put("duration", windowMs).put("level", level.name).put("framesOnly", framesOnly)
    .put("speechIssue", speechIssue).put("frameIssue", frameIssue)
    .apply {
        transcript?.let { put("speech", transcriptJson(it).apply { remove("text") }) }
        audioCoverage?.let {
            put("audio", JSONObject().put("duration", it.durationMs).put("start", it.startMs)
                .put("end", it.endMs).put("segments", it.segments))
        }
        frames?.let { scan ->
            put("scan", JSONObject().put("attempted", scan.attempted).put("failed", scan.failures)
                .put("extracted", scan.extracted).put("duplicates", scan.duplicates)
                .put("probes", scan.probes).put("probeFailures", scan.probeFailures)
                .put("frames", JSONArray(scan.frames.map { frame ->
                    JSONObject().put("time", frame.timeMs).put("text", frame.text)
                        .put("truncated", frame.truncated).put("corrected", frame.correctedText)
                        .put("review", JSONArray(frame.reviewTokens))
                })))
        }
    }

internal fun storedVideoEvidence(json: JSONObject): AiVideoEvidence? = runCatching {
    val start = json.getLong("start")
    val duration = json.getLong("duration")
    require(start >= 0 && duration in 1..LocalSpeechPreviewMs && start <= Long.MAX_VALUE - duration)
    val level = AiVideoLevel.valueOf(json.getString("level"))
    val scan = json.optJSONObject("scan")?.let { scan ->
        AiFrameScan(scan.optInt("attempted"), scan.optInt("failed"),
            scan.optJSONArray("frames")?.objects().orEmpty().take(14).map { frame ->
                AiFrameText(frame.getLong("time"), frame.text("text"), frame.optBoolean("truncated"),
                    frame.text("corrected").takeIf(String::isNotBlank), frame.optJSONArray("review")?.strings().orEmpty())
            }.filter { it.timeMs in start until start + duration },
            scan.optInt("extracted"), scan.optInt("probes"), scan.optInt("probeFailures"),
            scan.optInt("duplicates"), start, start + duration, level)
    }
    val audio = json.optJSONObject("audio")?.let {
        AiAudioCoverage(it.getLong("duration"), it.getLong("start"), it.getLong("end"), it.getInt("segments"))
    }
    AiVideoEvidence(duration, parsedTranscript(json.opt("speech")), scan, json.text("speechIssue").ifBlank { null },
        json.text("frameIssue").ifBlank { null }, start, level, audio, json.optBoolean("framesOnly"))
}.getOrNull()

internal fun AiJobStore.completedVideoAnalyses(entry: LibraryEntry, attachment: JSONObject): Sequence<AiJobRecord> {
    val id = attachment.text("id")
    val digest = attachment.text("sha256")
    if (id.isBlank() || digest.isBlank()) return emptySequence()
    return records.value.asSequence().filter { job ->
        job.input.kind == AiJobKind.VideoLocal && job.state in setOf(AiJobState.Done, AiJobState.Partial) &&
            job.result?.videoEvidence?.isNotEmpty() == true &&
            job.input.references.any {
                it.text("materialId") == entry.id && it.text("attachmentId") == id && it.text("sha256") == digest
            }
    }
}

internal fun AiVideoEvidence.hasRecognizedContent(): Boolean =
    transcript?.cues?.isNotEmpty() == true || frames?.frames.orEmpty().any { it.usefulText.isNotBlank() }

internal const val AiVideoAnalysisTextKind = "Распознанная речь и надписи"

internal fun LibraryStore.preparedVideoSource(entry: LibraryEntry, attachment: JSONObject): AiCenterSource? =
    entry.videoKnowledge(attachment)?.let { index ->
        val source = aiCenterSource(entry, AiIndexedVideoKind, index.body, attachment)
        source.copy(videoMarks = index.marks.takeWhile { it.first < source.excerpt.length }
            .take(AiVideoMarkLimit).map { it.second })
    } ?: aiJobs.completedVideoAnalyses(entry, attachment).filter(AiJobRecord::hasPreparedVideoText).let { jobs ->
        (jobs.firstOrNull { it.result?.videoEvidence?.any { part -> part.transcript != null } == true }
            ?: jobs.firstOrNull())?.preparedVideoSource(entry, attachment)
    }

internal fun LibraryStore.verifiedPreparedVideoExcerpt(entry: LibraryEntry, reference: JSONObject): String? {
    if (reference.text("kind") in setOf(AiIndexedVideoKind, ReviewedVideoKind)) return currentAiReferenceExcerpt(reference, entry)
    val attachment = referencedAiAsset(entry, reference.text("attachmentId"), reference.text("sha256")) ?: return null
    if (attachment.text("id") != reference.text("attachmentId") || attachment.text("sha256") != reference.text("sha256")) return null
    return aiJobs.completedVideoAnalyses(entry, attachment).filter(AiJobRecord::hasPreparedVideoText)
        .map { it.preparedVideoSource(entry, attachment) }
        .firstOrNull { it.inputHash == reference.text("inputHash") }?.excerpt
}

private fun AiJobRecord.hasPreparedVideoText(): Boolean =
    result?.videoEvidence?.any(AiVideoEvidence::hasRecognizedContent) == true

private fun AiJobRecord.preparedVideoSource(entry: LibraryEntry, attachment: JSONObject): AiCenterSource {
    val parts = checkNotNull(result).videoEvidence
    val text = buildString {
        for (part in parts) {
            if (!part.hasRecognizedContent()) continue
            appendLine("Участок ${playbackTime(part.startMs)}–${playbackTime(part.startMs + part.windowMs)}")
            part.transcript?.let { appendLine(formatCenterTranscript(it)) }
            part.frames?.frames.orEmpty().filter { it.usefulText.isNotBlank() }.distinctBy { aiVideoOcrKey(it.usefulText) }.forEach {
                appendLine("[${playbackTime(it.timeMs)}] Надпись на кадре: ${it.usefulText}")
            }
            appendLine()
        }
    }
    return aiCenterSource(entry, AiVideoAnalysisTextKind, text, attachment)
        .copy(videoMarks = result.sources.firstOrNull()?.videoMarks.orEmpty())
}
