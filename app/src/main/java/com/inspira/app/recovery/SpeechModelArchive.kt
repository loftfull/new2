package com.inspira.app.recovery

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal const val SpeechModelUnpackedLimit = 180L * 1024 * 1024

internal enum class SpeechModelStage(val label: String) {
    Downloading("Загружаем модель речи"),
    Checking("Проверяем модель речи"),
    Installing("Устанавливаем модель речи"),
    Ready("Модель речи готова"),
}

// Exact sizes from the pinned Russian and English archives. The download hash
// authenticates the archive, while this inexpensive check catches missing or truncated installed files.
private val speechModelFiles = mapOf(
    "am/final.mdl" to (15_862_383L to 15_962_575L),
    "conf/model.conf" to (289L to 290L),
    "conf/mfcc.conf" to (131L to 131L),
    "graph/Gr.fst" to (32_288_259L to 24_013_795L),
    "graph/HCLr.fst" to (32_993_810L to 22_416_994L),
    "graph/disambig_tid.int" to (25L to 102L),
    "graph/phones/word_boundary.int" to (2_166L to 1_761L),
    "ivector/final.dubm" to (168_048L to 168_048L),
    "ivector/final.ie" to (9_927_287L to 8_288_887L),
    "ivector/final.mat" to (44_975L to 44_975L),
    "ivector/global_cmvn.stats" to (1_077L to 1_080L),
    "ivector/online_cmvn.conf" to (95L to 95L),
    "ivector/splice.conf" to (35L to 35L),
)

internal fun speechModelReady(directory: File, language: LocalSpeechLanguage): Boolean =
    hasSpeechModelFiles(directory, language) && runCatching {
        val marker = directory.resolve("installed.sha256")
        marker.length() == language.sha.length.toLong() && marker.readText() == language.sha
    }.getOrDefault(false)

internal fun recoverSpeechModelInstallation(destination: File, language: LocalSpeechLanguage) {
    val parent = checkNotNull(destination.parentFile)
    // Recovery is called under the same lock as downloading and loading the model.
    parent.listFiles()?.forEach { file ->
        when {
            file.name.startsWith(".speech-stage-${destination.name}-") -> {
                val previous = file.resolve("previous")
                if (!speechModelReady(destination, language) && speechModelReady(previous, language)) {
                    check(!destination.exists() || destination.deleteRecursively()) { "Не удалось восстановить модель речи" }
                    Files.move(previous.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
                }
                file.deleteRecursively()
            }
            file.name.startsWith(".speech-download-") -> file.delete()
        }
    }
}

private fun hasSpeechModelFiles(directory: File, language: LocalSpeechLanguage): Boolean =
    speechModelFiles.all { (path, sizes) ->
        val file = directory.resolve(path)
        file.isFile && file.length() == if (language == LocalSpeechLanguage.Russian) sizes.first else sizes.second
    }

internal fun unpackSpeechModel(
    archive: File, staging: File, modelName: String, checkActive: () -> Unit,
): File {
    val base = staging.canonicalFile
    val model = base.resolve(modelName)
    require(model.parentFile == base)
    val written = hashSetOf<File>()
    var entries = 0
    var unpacked = 0L
    val buffer = ByteArray(64 * 1024)
    ZipInputStream(archive.inputStream().buffered()).use { zip ->
        while (true) {
            checkActive()
            val item = zip.nextEntry ?: break
            require(++entries <= 128) { "В архиве модели слишком много файлов" }
            val components = item.name.removeSuffix("/").split('/')
            require(components.firstOrNull() == modelName &&
                components.none { it.isEmpty() || it == "." || it == ".." || '\\' in it }) {
                "Неверная структура архива модели"
            }
            val output = base.resolve(item.name).canonicalFile
            require((output == model && item.isDirectory || output.toPath().startsWith(model.toPath()) && output != model) &&
                written.add(output)) { "Неверная структура архива модели" }
            if (item.isDirectory) {
                require(zip.read() == -1) { "Каталог модели содержит данные" }
                check(output.isDirectory || output.mkdirs()) { "Не удалось распаковать модель речи" }
            } else {
                val parent = checkNotNull(output.parentFile)
                check(parent.isDirectory || parent.mkdirs()) { "Не удалось распаковать модель речи" }
                output.outputStream().use { stream ->
                    while (true) {
                        checkActive()
                        val count = zip.read(buffer)
                        if (count < 0) break
                        unpacked += count
                        require(unpacked <= SpeechModelUnpackedLimit) { "Архив модели слишком большой" }
                        stream.write(buffer, 0, count)
                    }
                }
            }
            zip.closeEntry()
        }
    }
    return model
}

internal suspend fun installSpeechModelArchive(
    archive: File, destination: File, language: LocalSpeechLanguage,
    onStage: suspend (SpeechModelStage) -> Unit = {},
) {
    val coroutine = currentCoroutineContext()
    onStage(SpeechModelStage.Checking)
    require(archive.length() == language.bytes) { "Размер архива модели речи не совпадает с ожидаемым" }
    val digest = MessageDigest.getInstance("SHA-256")
    archive.inputStream().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            coroutine.ensureActive()
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    require(digest.digest().joinToString("") { "%02x".format(it) } == language.sha) {
        "Проверка контрольной суммы модели речи не прошла"
    }
    val parent = checkNotNull(destination.parentFile)
    val staging = Files.createTempDirectory(parent.toPath(), ".speech-stage-${language.model}-").toFile()
    try {
        onStage(SpeechModelStage.Installing)
        val model = unpackSpeechModel(archive, staging, language.model, coroutine::ensureActive)
        check(hasSpeechModelFiles(model, language)) { "В архиве отсутствуют обязательные файлы модели речи" }
        model.resolve("installed.sha256").writeText(language.sha)
        coroutine.ensureActive()
        val previous = staging.resolve("previous")
        if (destination.exists()) Files.move(destination.toPath(), previous.toPath(), StandardCopyOption.ATOMIC_MOVE)
        try {
            Files.move(model.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } catch (failure: Exception) {
            if (previous.exists()) {
                runCatching { Files.move(previous.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE) }
                    .exceptionOrNull()?.let(failure::addSuppressed)
            }
            throw failure
        }
        onStage(SpeechModelStage.Ready)
    } finally {
        // Retain recovery files when even the rollback move failed.
        if (speechModelReady(destination, language) || !staging.resolve("previous").exists()) staging.deleteRecursively()
    }
}
