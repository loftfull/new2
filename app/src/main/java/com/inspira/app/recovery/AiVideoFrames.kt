package com.inspira.app.recovery

import android.content.Context
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal fun aiVideoFramePositions(durationMs: Long): List<Long> {
    if (durationMs <= 0) return emptyList()
    return listOf(durationMs / 6, durationMs / 2, durationMs - durationMs / 6 - 1).distinct().sorted()
}

internal data class AiFrameText(val timeMs: Long, val text: String, val truncated: Boolean = false)
internal data class AiFrameScan(val attempted: Int, val failures: Int, val frames: List<AiFrameText>,
    val extracted: Int = attempted - failures)

internal suspend fun scanAiVideoFrames(context: Context, file: File, durationMs: Long, startMs: Long = 0): AiFrameScan =
    withContext(Dispatchers.IO) {
        val times = aiVideoFramePositions(durationMs).map { startMs + it }
        val output = mutableListOf<AiFrameText>()
        var failures = 0
        var extracted = 0
        for (time in times) {
            ensureActive()
            val scratch = File.createTempFile("frame-ocr-", ".jpg", context.cacheDir)
            try {
                val bitmap = extractVideoFrame(file, time)
                extracted++
                try {
                    scratch.outputStream().use { check(bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it)) }
                } finally { bitmap.recycle() }
                val text = scanLocalText(context, scratch).text.trim()
                ensureActive()
                if (text.isNotBlank()) output += AiFrameText(time, recoveryAiPrefix(text, 3000), text.length > 3000)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failures++
            } finally { scratch.delete() }
        }
        AiFrameScan(times.size, failures, output, extracted)
    }

internal fun readAiVideoDuration(file: File): Long? = runCatching {
    val retriever = android.media.MediaMetadataRetriever()
    try {
        retriever.setDataSource(file.path)
        retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.takeIf { it > 0 }
    } finally { retriever.release() }
}.getOrNull()
