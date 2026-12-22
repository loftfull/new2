package com.inspira.app.recovery

import org.json.JSONArray
import org.json.JSONObject

internal const val VideoKnowledgeKey = "recoveryVideoKnowledge"
internal const val AiIndexedVideoKind = "Фрагменты речи и кадров"
private const val MaxKnowledgeBytes = 240_000
internal data class VideoFragment(val time: Long?, val frame: Boolean, val text: String)
internal data class VideoKnowledge(val body: String, val marks: List<Pair<Int, AiVideoMark>>, val fragments: List<VideoFragment>, val truncated: Boolean)

private fun LibraryEntry.exactVideo(id: String, digest: String) =
    if (id.isBlank() || digest.isBlank()) null else content.singleOrNull {
        it.text("id") == id && it.text("mimeType").startsWith("video/") && it.text("sha256") == digest
    }

// This local projection is independent of both the disposable job log and approved transcripts.
internal fun LibraryStore.commitVideoKnowledge(job: String, input: AiJobInput, result: AiCenterResult,
                                              backfill: Boolean = false): String? {
    val ref = input.references.singleOrNull() ?: return null
    val id = ref.text("attachmentId")
    val digest = ref.text("sha256")
    val entry = find(ref.text("materialId")) ?: return null
    if (result.task != AiCenterTask.Video || result.sources.any {
        it.id != entry.id || it.attachmentId != id || it.sha256 != digest
    }) return null
    val asset = entry.exactVideo(id, digest) ?: return null
    val limit = asset.optLong("durationMs").takeIf { it > 0 } ?: Long.MAX_VALUE
    val root = entry.json.optJSONObject(VideoKnowledgeKey) ?: JSONObject()
    val old = root.optJSONObject(id)?.takeIf { it.text("sha256") == digest }
    val lines = old?.optJSONArray("lines")?.objects().orEmpty().asReversed().toMutableList()
    var changed = false
    for (part in result.videoEvidence) {
        val start = part.startMs
        val end = minOf(limit, start + part.windowMs)
        fun replaceChannel(frame: Boolean, values: List<Pair<Long?, String>>) {
            val usable = values.mapNotNull { (time, raw) ->
                val text = raw.trim()
                if (text.isEmpty() || time != null && time !in start until end) null
                else JSONObject().put("t", time ?: -1).put("s", start).put("f", frame)
                    .put("x", recoveryAiPrefix(text, 4000)).put("job", job)
            }
            if (usable.isEmpty()) return
            fun same(row: JSONObject) = row.optLong("s") == start && row.optBoolean("f") == frame
            if (backfill && lines.any(::same)) return
            lines.removeAll(::same)
            lines.addAll(usable)
            changed = true
        }
        replaceChannel(false, part.transcript?.cues.orEmpty().map { it.startMs to it.text })
        replaceChannel(true, part.frames?.frames.orEmpty().map { it.timeMs to it.usefulText })
    }
    if (!changed) return null
    val baseBytes = entry.json.toString().toByteArray().size - (root.toString().toByteArray().size)
    val block = JSONObject().put("sha256", digest)
    root.put(id, block)
    val budget = minOf(MaxKnowledgeBytes, 1_600_000 - baseBytes)
    var remaining = budget - root.toString().toByteArray().size - 100
    val kept = JSONArray()
    for (line in lines.asReversed()) {
        remaining -= line.toString().toByteArray().size + 1
        if (remaining < 0) break
        kept.put(line)
    }
    if (kept.length() == 0) return null
    block.put("lines", kept).put("truncated", kept.length() < lines.size || old?.optBoolean("truncated") == true)
    updateKnowledge(entry, root)
    return entry.id
}

internal fun LibraryEntry.videoKnowledge(asset: JSONObject): VideoKnowledge? {
    val id = asset.text("id")
    val block = json.optJSONObject(VideoKnowledgeKey)?.optJSONObject(id) ?: return null
    if (asset.text("sha256") != block.text("sha256") || exactVideo(id, block.text("sha256")) == null) return null
    val manual = availableVideoTranscript(id) != null
    val marks = mutableListOf<Pair<Int, AiVideoMark>>()
    val fragments = mutableListOf<VideoFragment>()
    val body = buildString {
        block.optJSONArray("lines")?.objects().orEmpty()
            .sortedBy { it.optLong("t").takeIf { t -> t >= 0 } ?: it.optLong("s") }
            .distinctBy { Triple(it.optLong("t"), it.optBoolean("f"), it.text("x")) }
            .forEach { line ->
                val frame = line.optBoolean("f")
                if (manual && !frame) return@forEach
                val time = line.optLong("t", -1)
                fragments.add(VideoFragment(time.takeIf { it >= 0 }, frame, line.text("x")))
                if (time >= 0) {
                    marks.add(length to AiVideoMark(time, frame))
                    append("[").append(playbackTime(time)).append("] ")
                }
                append(if (frame) "Кадр: " else "Речь: ").appendLine(line.text("x"))
            }
    }.trim()
    return if (body.isEmpty()) null else VideoKnowledge(body, marks, fragments, block.optBoolean("truncated"))
}

internal fun LibraryEntry.searchableVideoText(): List<String> = buildList {
    val videos = content.filter { it.text("mimeType").startsWith("video/") }
    for (asset in videos) {
        availableVideoTranscript(asset.text("id"))?.let { add(formatCenterTranscript(it)) }
        videoKnowledge(asset)?.let { add(it.body) }
    }
    if (videos.isEmpty() && json.has("recoveryVideoTranscripts"))
        availableVideoTranscript(null)?.let { add(formatCenterTranscript(it)) }
}

// A separate citation kind preserves verification of older frame-only references.
// Only the reviewed speech and current frame channel can enter this projection.
internal const val ReviewedVideoKind = "Сохранённая транскрипция и надписи"

internal fun LibraryEntry.reviewedVideoSource(asset: JSONObject): AiCenterSource? {
    val transcript = availableVideoTranscript(asset.text("id")) ?: return null
    val frames = videoKnowledge(asset)?.fragments.orEmpty().filter { it.frame }
    if (frames.isEmpty()) return null
    val speech = transcript.cues.map { VideoFragment(it.startMs, false, it.text) }
    val marks = mutableListOf<AiVideoMark>()
    val text = buildString {
        for (line in (speech + frames).sortedBy { it.time ?: 0L }) {
            if (isNotEmpty()) appendLine()
            line.time?.let {
                if (length < AiSourceLimit) marks += AiVideoMark(it, line.frame)
                append("[").append(playbackTime(it)).append("] ")
            }
            append(if (line.frame) "Кадр: " else "Речь: ").append(line.text)
        }
    }
    return aiCenterSource(this, ReviewedVideoKind, text, asset).copy(videoMarks = marks.take(AiVideoMarkLimit))
}
