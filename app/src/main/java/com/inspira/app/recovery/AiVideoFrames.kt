package com.inspira.app.recovery

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Build
import java.io.File
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.text.Normalizer
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal enum class AiVideoLevel(val label: String, val summary: String, val probeLimit: Int, val frameLimit: Int) {
    Quick("Быстрый", "Метаданные и быстрый OCR отдельных кадров без распознавания речи", 0, 6),
    Standard("Стандартный", "Речь, ключевые кадры и тезисы по найденному тексту", 25, 8),
    Deep("Глубокий", "Смена сцен, речь, главы и инструкции по найденным фрагментам", 49, 14),
}

internal fun aiVideoFramePositions(durationMs: Long, limit: Int = 3): List<Long> {
    if (durationMs <= 0 || limit <= 0) return emptyList()
    val count = minOf(durationMs, limit.toLong()).toInt()
    val bins = count * 2L
    return List(count) { index ->
        if (index == count - 1 && count > 1) durationMs - durationMs / bins - 1
        else {
            val center = index * 2L + 1
            durationMs / bins * center + durationMs % bins * center / bins
        }
    }
}

internal data class AiSceneProbe(val timeMs: Long, val luminance: IntArray)

internal fun aiVideoScenePositions(probes: List<AiSceneProbe>, startMs: Long, durationMs: Long, limit: Int): List<Long> {
    if (probes.isEmpty() || durationMs <= 0 || limit <= 0) return emptyList()
    fun distance(first: AiSceneProbe, second: AiSceneProbe): Double {
        require(first.luminance.isNotEmpty() && first.luminance.size == second.luminance.size)
        var total = 0
        var changed = 0
        for (index in first.luminance.indices) {
            val delta = abs(first.luminance[index] - second.luminance[index])
            total += delta
            if (delta >= 24) changed++
        }
        return (total + changed * 24).toDouble() / first.luminance.size
    }

    val candidates = probes.filter { it.timeMs >= startMs && it.timeMs - startMs < durationMs }
        .distinctBy(AiSceneProbe::timeMs).sortedBy(AiSceneProbe::timeMs)
    if (candidates.isEmpty()) return emptyList()
    val scores = candidates.mapIndexed { index, probe ->
        if (index == 0) 0.0 else distance(candidates[index - 1], probe)
    }
    val chosen = linkedSetOf<Int>()
    // Reserve dispersed anchors and prefer new scenes between those anchors.
    val anchors = minOf(limit, if (limit < 3) limit else (limit + 2) / 3)
    aiVideoFramePositions(durationMs, anchors).forEach { offset ->
        val nearest = candidates.indices.minBy { abs(candidates[it].timeMs - startMs - offset) }
        chosen += nearest
    }
    val minimumGap = maxOf(200L, durationMs / (limit * 4))
    for (index in candidates.indices.sortedByDescending { scores[it] }) {
        if (chosen.size >= limit || scores[index] < 7.0) break
        if (chosen.none { abs(candidates[it].timeMs - candidates[index].timeMs) < minimumGap }) chosen += index
    }
    return chosen.sorted().map { candidates[it].timeMs }
}

private val ocrSpaces = Regex("\\s+")
internal fun aiVideoOcrKey(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFC)
    .replace(ocrSpaces, " ").trim()

internal data class AiFrameText(val timeMs: Long, val text: String, val truncated: Boolean = false,
    val correctedText: String? = null, val reviewTokens: List<String> = emptyList()) {
    val usefulText: String get() = text.lineSequence().map(String::trim).filter(::readableVideoOcrLine).joinToString("\n")
}

private val noiseTokens = Regex("[\\p{L}\\p{N}]+")
private val shortTechnicalOcr = Regex("""(?i)(?:[a-zа-яё]{1,5}[-–‑]\d{1,8}|[\p{L}\p{N}]{1,8}\s*[=!<>+*/]+\s*[\p{L}\p{N}]{1,8}|[\d.,]+\s*[%₽$€]|[A-Z]{2,5})""")

internal fun readableVideoOcrLine(value: String): Boolean {
    if (value.isBlank()) return false
    if (shortTechnicalOcr.matches(value)) return true
    val words = noiseTokens.findAll(value).map { it.value }.toList()
    val significant = words.filter { it.length >= 3 && it.count(Char::isLetter) >= 2 }
    if (significant.isEmpty() || value.count(Char::isLetterOrDigit) * 2 < value.count { !it.isWhitespace() }) return false
    if (words.size <= 2 && aiVideoOcrReviewTokens(value).isNotEmpty()) return false
    if (words.size == 1) {
        val word = words.single()
        if (word.length > 22 || word.toSet().size < 2 || word.any(Char::isDigit) && word.length > 8) return false
        return word.any { it.lowercaseChar() in "aeiouyаеёиоуыэюя" }
    }
    return significant.any { word -> word.length <= 24 && word.any { it.lowercaseChar() in "aeiouyаеёиоуыэюя" } }
}
internal data class AiFrameScan(
    val attempted: Int, val failures: Int, val frames: List<AiFrameText>,
    val extracted: Int = attempted - failures, val probes: Int = 0, val probeFailures: Int = 0,
    val duplicates: Int = 0, val startMs: Long = 0, val endMs: Long? = null,
    val level: AiVideoLevel = AiVideoLevel.Quick,
) {
    fun coverage(): String = buildString {
        val readable = frames.count { it.usefulText.isNotBlank() }
        append("Выборочная проверка · извлечено $extracted из $attempted кадров · с текстом: $readable")
        if (readable < frames.size) append(" · сомнительных кадров: ${frames.size - readable}")
        if (probes > 0) append(" · проб для поиска сцен: $probes")
        if (duplicates > 0) append(" · повторов: $duplicates")
        if (failures > 0) append(" · ошибок: $failures")
        if (probeFailures > 0) append(" · ошибок отбора: $probeFailures")
    }
}

internal suspend fun scanAiVideoFrames(
    context: Context, file: File, durationMs: Long, startMs: Long = 0, level: AiVideoLevel = AiVideoLevel.Quick,
): AiFrameScan = withContext(Dispatchers.IO) {
    require(startMs >= 0 && durationMs > 0)
    val endMs = Math.addExact(startMs, durationMs)
    val retriever = MediaMetadataRetriever()
    try {
        retriever.setDataSource(file.path)
        val size = requireNotNull(retriever.videoDisplaySize()) { "Видеодорожка недоступна" }
        val (width, height) = size.width to size.height

        fun frameAt(timeMs: Long, maxSide: Int, mode: Int): Bitmap? {
            val timeUs = Math.multiplyExact(timeMs, 1_000)
            if (Build.VERSION.SDK_INT >= 27) {
                val scale = minOf(1f, maxSide.toFloat() / maxOf(width, height))
                return retriever.getScaledFrameAtTime(timeUs, mode,
                    (width * scale).roundToInt().coerceAtLeast(1), (height * scale).roundToInt().coerceAtLeast(1))
            }
            require(width.toLong() * height <= 8_000_000L) { "Разрешение видео слишком велико для захвата кадра" }
            return retriever.getFrameAtTime(timeUs, mode)
        }

        val probeInterval = if (level == AiVideoLevel.Deep) 750L else 1_500L
        val probeCount = if (level.probeLimit == 0) 0 else
            minOf(level.probeLimit.toLong(), (durationMs - 1) / probeInterval + 3).toInt()
        var probeFailures = 0
        val probes = aiVideoFramePositions(durationMs, probeCount).mapNotNull { offset ->
            ensureActive()
            val time = startMs + offset
            try {
                val frame = requireNotNull(frameAt(time, 96, MediaMetadataRetriever.OPTION_CLOSEST))
                try { AiSceneProbe(time, sceneLuminance(frame)) } finally { frame.recycle() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                probeFailures++
                null
            }
        }
        val frameLimit = if (level == AiVideoLevel.Quick) minOf(level.frameLimit.toLong(), (durationMs - 1) / 15_000 + 3).toInt()
            else level.frameLimit
        val times = if (probes.size >= 3) aiVideoScenePositions(probes, startMs, durationMs, frameLimit)
            else aiVideoFramePositions(durationMs, if (probeCount == 0) frameLimit else minOf(frameLimit, 3)).map { startMs + it }
        val output = mutableListOf<AiFrameText>()
        val seenText = hashSetOf<String>()
        val scannedFrames = hashSetOf<String>()
        var failures = 0
        var extracted = 0
        var duplicates = 0
        val proofreader by lazy { OcrProofreader.load(context) }
        for (time in times) {
            ensureActive()
            val scratch = File.createTempFile("frame-ocr-", ".png", context.cacheDir)
            try {
                val bitmap = frameAt(time, 1920, MediaMetadataRetriever.OPTION_CLOSEST)
                    ?: requireNotNull(frameAt(time, 1920, MediaMetadataRetriever.OPTION_CLOSEST_SYNC))
                extracted++
                val digest = MessageDigest.getInstance("SHA-256")
                try {
                    DigestOutputStream(scratch.outputStream(), digest).use {
                        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                    }
                } finally { bitmap.recycle() }
                // Exact PNG only. Similar frames may differ by a single important digit.
                val fingerprint = digest.digest().toString(Charsets.ISO_8859_1)
                if (fingerprint in scannedFrames) {
                    duplicates++
                    continue
                }
                val text = scanLocalText(context, scratch, tesseractOnly = level == AiVideoLevel.Quick).text.trim()
                scannedFrames.add(fingerprint)
                ensureActive()
                if (text.isBlank()) continue
                if (!seenText.add(aiVideoOcrKey(text))) {
                    duplicates++
                    continue
                }
                val raw = recoveryAiPrefix(text, 900)
                val readable = raw.lineSequence().map(String::trim).filter(::readableVideoOcrLine).joinToString("\n")
                val corrected = readable.takeIf(String::isNotBlank)?.let { candidate ->
                    runCatching { proofreader.revise(candidate).takeIf { it != candidate } }.getOrNull()
                }
                output += AiFrameText(time, raw, raw.length < text.length, corrected, aiVideoOcrReviewTokens(raw))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: LinkageError) {
                error("Движок OCR недоступен на этом устройстве")
            } catch (_: Exception) {
                failures++
            } finally { scratch.delete() }
        }
        AiFrameScan(times.size, failures, output, extracted, probes.size + probeFailures, probeFailures, duplicates,
            startMs, endMs, level)
    } finally { retriever.release() }
}

private val ocrLetterTokens = Regex("[\\p{L}\\p{N}._-]+")
internal fun aiVideoOcrReviewTokens(text: String): List<String> = ocrLetterTokens.findAll(text).map { it.value }
    .filter { word -> word.any { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.CYRILLIC } &&
        word.any { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.LATIN } }
    .distinct().take(8).toList()

private fun sceneLuminance(frame: Bitmap): IntArray {
    val thumbnail = Bitmap.createScaledBitmap(frame, 24, 16, true)
    try {
        val pixels = IntArray(24 * 16)
        thumbnail.getPixels(pixels, 0, 24, 0, 0, 24, 16)
        return IntArray(pixels.size) { index ->
            val pixel = pixels[index]
            ((pixel shr 16 and 255) * 77 + (pixel shr 8 and 255) * 150 + (pixel and 255) * 29) shr 8
        }
    } finally { if (thumbnail !== frame) thumbnail.recycle() }
}

internal fun readAiVideoDuration(file: File): Long? = runCatching {
    val retriever = MediaMetadataRetriever()
    try {
        retriever.setDataSource(file.path)
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.takeIf { it > 0 }
    } finally { retriever.release() }
}.getOrNull()
