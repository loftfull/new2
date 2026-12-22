package com.inspira.app.recovery

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer

internal sealed interface RecoveryChatAttachment {
    val title: String

    data class Source(val context: RecoveryAiContext) : RecoveryChatAttachment {
        override val title get() = context.displayTitle
    }

    data class Photo(override val title: String, val jpeg: ByteArray, val evidence: RecoveryAiContext? = null,
        val frameTimes: List<Long> = emptyList()) : RecoveryChatAttachment
}

internal suspend fun readRecoveryChatAttachment(context: Context, uri: Uri): RecoveryChatAttachment =
    withContext(Dispatchers.IO) {
        require(uri.scheme == ContentResolver.SCHEME_CONTENT) { "Выберите файл через системное окно" }
        val resolver = context.contentResolver
        val title = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
            ?.let { recoveryAiPrefix(it.trim(), 160) }.orEmpty().ifBlank { "Приложенный файл" }
        val mime = resolver.getType(uri).orEmpty().substringBefore(';').lowercase(java.util.Locale.ROOT)
        if (mime.startsWith("image/")) {
            val temp = File.createTempFile("ai-chat-photo-", ".image", context.cacheDir)
            try {
                requireNotNull(resolver.openInputStream(uri)) { "Не удалось открыть изображение" }.use { input ->
                    temp.outputStream().use { copyBounded(input, it, 24L * 1024 * 1024) }
                }
                RecoveryChatAttachment.Photo(title, aiCenterVisionJpeg(temp))
            } finally {
                temp.delete()
            }
        } else {
            require(mime in setOf("text/plain", "text/markdown") ||
                (mime in setOf("", "application/octet-stream") &&
                    (title.endsWith(".txt", true) || title.endsWith(".md", true)))) {
                "Поддерживаются изображения и текстовые файлы TXT или Markdown"
            }
            val output = ByteArrayOutputStream()
            requireNotNull(resolver.openInputStream(uri)) { "Не удалось открыть файл" }.use { copyBounded(it, output, 256_000) }
            val raw = try {
                Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(output.toByteArray())).toString()
            } catch (_: java.nio.charset.CharacterCodingException) {
                error("Сохраните текстовый файл в UTF-8")
            }
            val body = raw.removePrefix("\uFEFF").trim()
            require(body.isNotBlank() && '\u0000' !in body) { "Текстовый файл пуст или повреждён" }
            RecoveryChatAttachment.Source(RecoveryAiContext(title, "", recoveryAiPrefix(body, AiSourceLimit + 1)))
        }
    }
