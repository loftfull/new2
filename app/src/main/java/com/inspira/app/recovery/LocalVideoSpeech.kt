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
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal const val LocalSpeechPreviewMs = 180_000L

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

internal fun localSpeechModelInstalled(context: Context, language: LocalSpeechLanguage): Boolean {
    val directory = speechModel(context, language)
    return directory.resolve("am/final.mdl").isFile && directory.resolve("conf/model.conf").isFile &&
        runCatching { directory.resolve("installed.sha256").readText() == language.sha }.getOrDefault(false)
}

internal fun automaticReelSpeechLanguage(context: Context, projectId: String): LocalSpeechLanguage? {
    val selected = topicCatalogPreferences(context, projectId).getString("instagram-speech-language", null)
    return LocalSpeechLanguage.entries.firstOrNull { it.name == selected && localSpeechModelInstalled(context, it) }
}

/** Public model files only. The video/audio data stays in this process. */
internal suspend fun installLocalSpeechModel(context: Context, language: LocalSpeechLanguage) =
    withContext(Dispatchers.IO) {
        speechLock.withLock {
            if (localSpeechModelInstalled(context, language)) return@withLock
            val destination = speechModel(context, language)
            val root = checkNotNull(destination.parentFile).apply { mkdirs() }
            val temp = Files.createTempDirectory(root.toPath(), ".speech-").toFile()
            try {
                val archive = temp.resolve("model.zip")
                val digest = MessageDigest.getInstance("SHA-256")
                val request = Request.Builder().url("https://alphacephei.com/vosk/models/${language.model}.zip").build()
                speechClient.newCall(request).downloadModel(archive, language, digest)
                val job = currentCoroutineContext()
                val extracted = temp.resolve(language.model)
                ZipInputStream(archive.inputStream().buffered()).use { zip ->
                    var count = 0
                    var unpacked = 0L
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        job.ensureActive()
                        val item = zip.nextEntry ?: break
                        require(++count <= 128) { "В архиве модели слишком много файлов" }
                        val output = temp.resolve(item.name).canonicalFile
                        require(output == extracted || output.toPath().startsWith(extracted.toPath())) {
                            "Неверная структура архива модели"
                        }
                        if (item.isDirectory) output.mkdirs() else {
                            checkNotNull(output.parentFile).mkdirs()
                            output.outputStream().use { stream ->
                                while (true) {
                                    job.ensureActive()
                                    val bytes = zip.read(buffer)
                                    if (bytes < 0) break
                                    unpacked += bytes
                                    require(unpacked <= 180L * 1024 * 1024) { "Архив модели слишком большой" }
                                    stream.write(buffer, 0, bytes)
                                }
                            }
                        }
                        zip.closeEntry()
                    }
                }
                check(extracted.resolve("am/final.mdl").isFile && extracted.resolve("conf/model.conf").isFile) {
                    "Модель речи неполная"
                }
                job.ensureActive()
                extracted.resolve("installed.sha256").writeText(language.sha)
                if (destination.exists()) check(destination.deleteRecursively()) { "Не удалось обновить модель речи" }
                Files.move(extracted.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } finally {
                temp.deleteRecursively()
            }
        }
    }

private suspend fun Call.downloadModel(archive: File, language: LocalSpeechLanguage, digest: MessageDigest) =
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
                            archive.outputStream().use { output ->
                                val buffer = ByteArray(64 * 1024)
                                while (true) {
                                    if (!continuation.isActive) return
                                    val count = stream.read(buffer)
                                    if (count < 0) break
                                    size += count
                                    require(size <= language.bytes) { "Размер модели не совпадает с ожидаемым" }
                                    digest.update(buffer, 0, count)
                                    output.write(buffer, 0, count)
                                }
                            }
                        }
                        require(size == language.bytes && digest.digest().joinToString("") { "%02x".format(it) } == language.sha) {
                            "Проверка модели речи не прошла"
                        }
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
    startMs: Long = 0,
): ParsedTranscript = withTimeout(120_000L) {
    withContext(Dispatchers.IO) {
        speechLock.withLock {
            require(localSpeechModelInstalled(context, language)) { "Сначала скачайте модель речи" }
            val cues = mutableListOf<TranscriptCue>()
            val model = Model(speechModel(context, language).path)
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
                if (text.isBlank() || words.length() < 2 || !confidence.isFinite() || confidence < .65) return
                val originMs = originUs / 1_000
                val start = (originMs + (first.optDouble("start", 0.0) * 1_000).toLong().coerceIn(0L, maxDurationMs))
                    .coerceIn(startMs, endMs)
                val end = (originMs + (last.optDouble("end", 0.0) * 1_000).toLong().coerceIn(0L, maxDurationMs))
                    .coerceIn(start, endMs)
                if (start >= (cues.lastOrNull()?.startMs ?: 0L)) cues += TranscriptCue(start, end, text)
            }
            try {
                readVideoAudio(file, maxDurationMs, startMs) { pcm, rate, presentationTimeUs ->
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
                    if (pcm.isNotEmpty() && active.acceptWaveForm(pcm, pcm.size)) collect(active.result)
                    sampleCount += pcm.size
                    cues.size < 300
                }
                recognizer?.let { collect(it.finalResult) }
                require(cues.isNotEmpty()) { "Разборчивая речь не найдена. Проверьте язык и звуковую дорожку." }
                ParsedTranscript(TranscriptFormat.PLAIN, cues)
            } finally {
                recognizer?.close()
                model.close()
            }
        }
    }
}

internal fun speechTimestampDiscontinuity(originUs: Long, sampleCount: Long, rate: Int, nextUs: Long): Boolean {
    val expectedUs = originUs + sampleCount * 1_000_000L / rate
    // Container time bases can round each audio buffer independently.
    return kotlin.math.abs(nextUs - expectedUs) > 40_000L
}
