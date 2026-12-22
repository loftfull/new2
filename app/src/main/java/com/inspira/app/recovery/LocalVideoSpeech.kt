package com.inspira.app.recovery

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal const val LocalSpeechPreviewMs = 180_000L

// A short recording can take longer than a long one on a cold or slow decoder.
// The absolute deadline still bounds the job, even on a stream of tiny buffers.
internal class SpeechProgress(private val clock: () -> Long = System::nanoTime) {
    private var lastAdvance = clock()
    private var processedUntilUs = -1L

    fun check(endUs: Long? = null) {
        val now = clock()
        if (now - lastAdvance >= TimeUnit.MINUTES.toNanos(3)) {
            throw IOException("Распознавание речи не продвинулось за 3 минуты. Попробуйте более короткий участок.")
        }
        if (endUs != null && endUs > processedUntilUs) {
            processedUntilUs = endUs
            lastAdvance = now
        }
    }
}

internal enum class LocalSpeechLanguage(val label: String, val model: String, val bytes: Long, val sha: String) {
    Russian("Русский", "vosk-model-small-ru-0.22", 46_236_750L,
        "961d5ff98a17f4aa6de69864d0aa71fa5bac682301d2b5d17a3f24c5c99a46d4"),
    English("English", "vosk-model-small-en-us-0.15", 41_205_931L,
        "30f26242c4eb449f948e42cb302dd7a686cb29a3423a8367f99ff41780942498"),
}

private val speechLock = Mutex()
private val speechClient = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
    .readTimeout(12, TimeUnit.SECONDS).callTimeout(3, TimeUnit.MINUTES).build()
private fun speechModel(context: Context, language: LocalSpeechLanguage): File =
    context.noBackupFilesDir.resolve("speech-models").resolve(language.model)

internal fun localSpeechModelInstalled(context: Context, language: LocalSpeechLanguage): Boolean =
    speechModelReady(speechModel(context, language), language)

internal fun automaticReelSpeechLanguage(context: Context, projectId: String): LocalSpeechLanguage? {
    val selected = topicCatalogPreferences(context, projectId).getString("instagram-speech-language", null)
    return LocalSpeechLanguage.entries.firstOrNull { it.name == selected && localSpeechModelInstalled(context, it) }
}

/** Public model files only. The video/audio data stays in this process. */
internal suspend fun installLocalSpeechModel(
    context: Context, language: LocalSpeechLanguage, onStage: suspend (SpeechModelStage) -> Unit = {},
) =
    withContext(Dispatchers.IO) {
        speechLock.withLock {
            onStage(SpeechModelStage.Checking)
            val destination = speechModel(context, language)
            val root = checkNotNull(destination.parentFile)
            check(root.isDirectory || root.mkdirs()) { "Не удалось создать каталог модели речи" }
            recoverSpeechModelInstallation(destination, language)
            if (localSpeechModelInstalled(context, language)) {
                onStage(SpeechModelStage.Ready)
                return@withLock
            }
            check(root.usableSpace >= language.bytes + SpeechModelUnpackedLimit + 8L * 1024 * 1024) {
                "Недостаточно места для установки модели речи"
            }
            val archive = File.createTempFile(".speech-download-", ".zip", root)
            try {
                onStage(SpeechModelStage.Downloading)
                val request = Request.Builder().url("https://alphacephei.com/vosk/models/${language.model}.zip").build()
                speechClient.newCall(request).downloadModel(archive, language.bytes)
                installSpeechModelArchive(archive, destination, language, onStage)
            } finally {
                archive.delete()
            }
        }
    }

private suspend fun Call.downloadModel(archive: File, expectedBytes: Long) =
    suspendCancellableCoroutine<Unit> { continuation ->
        continuation.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    response.use {
                        if (!response.isSuccessful) throw IOException("Не удалось скачать модель речи (HTTP ${response.code})")
                        val input = checkNotNull(response.body)
                        var size = 0L
                        input.byteStream().use { stream ->
                            Files.newOutputStream(archive.toPath(), StandardOpenOption.WRITE).use { output ->
                                val buffer = ByteArray(64 * 1024)
                                while (true) {
                                    if (!continuation.isActive) return
                                    val count = stream.read(buffer)
                                    if (count < 0) break
                                    size += count
                                    require(size <= expectedBytes) { "Размер модели не совпадает с ожидаемым" }
                                    output.write(buffer, 0, count)
                                }
                            }
                        }
                        require(size == expectedBytes) { "Загрузка модели речи прервалась" }
                    }
                    if (continuation.isActive) continuation.resume(Unit)
                } catch (failure: Exception) {
                    if (continuation.isActive) continuation.resumeWithException(failure)
                }
            }
        })
    }

internal suspend fun transcribeLocalVideo(
    context: Context, file: File, language: LocalSpeechLanguage, maxDurationMs: Long = LocalSpeechPreviewMs,
    startMs: Long = 0, onAudioRead: (Long, Long) -> Unit = { _, _ -> },
    splitForReview: Boolean = language == LocalSpeechLanguage.Russian,
): ParsedTranscript = withContext(Dispatchers.IO) {
    speechLock.withLock {
        // Waiting for the lock must not consume the next job's deadline.
        // Russian decoding may outlive a cold model load on a slow CPU. Keep the
        // separate three-minute watchdog for stalled buffers, and bound total work.
        withTimeout(TimeUnit.MINUTES.toMillis(if (language == LocalSpeechLanguage.Russian) 20L else 12L)) {
            val progress = SpeechProgress()
            val speechContext = currentCoroutineContext()
            val directory = speechModel(context, language)
            recoverSpeechModelInstallation(directory, language)
            require(speechModelReady(directory, language)) { "Сначала скачайте модель речи" }
            val cues = mutableListOf<TranscriptCue>()
            val model = try {
                Model(directory.path)
            } catch (failure: IOException) {
                directory.resolve("installed.sha256").delete()
                throw IOException("Не удалось открыть модель речи. Запустите распознавание, чтобы скачать её заново.", failure)
            }
            var recognizer: Recognizer? = null
            var sampleRate = 0
            var originUs = 0L
            var sampleCount = 0L
            val endMs = Math.addExact(startMs, maxDurationMs)
            fun collect(raw: String) {
                val result = JSONObject(raw)
                val text = result.text("text").trim()
                val words = result.optJSONArray("result") ?: return
                val first = words.optJSONObject(0) ?: return
                val last = words.optJSONObject(words.length() - 1) ?: return
                val confidence = words.objects().map { it.optDouble("conf", 0.0) }.average()
                if (text.isBlank() || !confidence.isFinite() ||
                    (if (words.length() == 1 && splitForReview) confidence < .9 else words.length() < 2 || confidence < .65)) return
                val originMs = originUs / 1_000
                if (splitForReview) {
                    speechReviewCues(words.objects(), originMs, startMs, endMs)
                        .filter { it.startMs!! >= (cues.lastOrNull()?.startMs ?: 0L) }
                        .forEach { if (cues.size < 300) cues += it }
                    return
                }
                val start = (originMs + (first.optDouble("start", 0.0) * 1_000).toLong().coerceIn(0L, maxDurationMs))
                    .coerceIn(startMs, endMs)
                val end = (originMs + (last.optDouble("end", 0.0) * 1_000).toLong().coerceIn(0L, maxDurationMs))
                    .coerceIn(start, endMs)
                if (start >= (cues.lastOrNull()?.startMs ?: 0L)) cues += TranscriptCue(start, end, text)
            }
            try {
                progress.check()
                readVideoAudio(file, maxDurationMs, startMs) { pcm, rate, presentationTimeUs ->
                    progress.check()
                    if (recognizer != null && sampleRate == rate &&
                        speechTimestampDiscontinuity(originUs, sampleCount, rate, presentationTimeUs)) {
                        val previous = checkNotNull(recognizer)
                        recognizer = null
                        try { collect(previous.finalResult) } finally { previous.close() }
                        if (cues.size >= 300) return@readVideoAudio false
                    }
                    if (recognizer == null) {
                        sampleRate = rate
                        originUs = presentationTimeUs
                        sampleCount = 0
                        recognizer = Recognizer(model, rate.toFloat()).apply { setWords(true) }
                    }
                    check(sampleRate == rate) { "Частота аудио изменилась внутри файла" }
                    val active = checkNotNull(recognizer)
                    if (pcm.isNotEmpty()) {
                        if (active.acceptWaveForm(pcm, pcm.size)) collect(active.result)
                        speechContext.ensureActive()
                        val endUs = presentationTimeUs + pcm.size * 1_000_000L / rate
                        progress.check(endUs)
                        onAudioRead(presentationTimeUs, endUs)
                    }
                    sampleCount += pcm.size
                    cues.size < 300
                }
                recognizer?.let { collect(it.finalResult) }
                progress.check()
                require(cues.isNotEmpty()) { "Разборчивая речь не найдена. Проверьте язык и звуковую дорожку." }
                ParsedTranscript(TranscriptFormat.PLAIN, cues)
            } finally {
                recognizer?.close()
                model.close()
            }
        }
    }
}

internal fun speechReviewCues(words: List<JSONObject>, originMs: Long, startMs: Long, endMs: Long): List<TranscriptCue> {
    data class Word(val value: String, val start: Long, val end: Long, val uncertain: Boolean)
    fun JSONObject.time(key: String): Long? = optDouble(key).takeIf { it.isFinite() && it >= 0 }
        ?.let { (originMs + (it * 1_000).toLong()).coerceIn(startMs, endMs) }
    val timed = words.mapNotNull { item ->
        val value = item.text("word").takeIf(String::isNotBlank) ?: return@mapNotNull null
        val start = item.time("start") ?: return@mapNotNull null
        val end = item.time("end") ?: return@mapNotNull null
        Word(value, start, end, item.optDouble("conf", 1.0) < .78).takeIf { end > start }
    }
    val chunks = mutableListOf<MutableList<Word>>()
    for (word in timed) {
        val tail = chunks.lastOrNull()
        val boundary = tail != null && tail.size >= 4 && word.start - tail.last().end >= 120 &&
            word.value in setOf("сначала", "затем", "далее", "теперь", "первая", "вторая", "третья", "четвёртая", "четвертая", "следующий")
        if (tail == null || boundary || tail.size >= 13 || word.start - tail.last().end >= 400 || word.end - tail.first().start > 7_000) {
            chunks += mutableListOf(word)
        } else tail += word
    }
    return chunks.map { chunk ->
        TranscriptCue(chunk.first().start, chunk.last().end, chunk.joinToString(" ") { it.value },
            chunk.filter { it.uncertain }.map { it.value }.distinct())
    }
}

internal fun speechTimestampDiscontinuity(originUs: Long, sampleCount: Long, rate: Int, nextUs: Long): Boolean {
    val expectedUs = originUs + sampleCount * 1_000_000L / rate
    // Container time bases can round each audio buffer independently.
    return kotlin.math.abs(nextUs - expectedUs) > 40_000L
}
