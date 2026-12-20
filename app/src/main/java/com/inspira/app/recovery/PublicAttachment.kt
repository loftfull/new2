package com.inspira.app.recovery

import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import java.util.UUID

internal enum class PublicFileKind { Image, Pdf }

internal class DirectAttachmentHtml(val content: ByteArray, val mime: String, val resolved: String) :
    IllegalArgumentException("Источник вернул страницу вместо файла")

private val pdfHeader = "%PDF-".toByteArray(Charsets.US_ASCII)

internal fun directPublicFileKind(url: String): PublicFileKind? {
    val uri = runCatching { URI(url) }.getOrNull() ?: return null
    if (uri.scheme != "https" || uri.host.isNullOrBlank() || uri.userInfo != null || uri.port !in setOf(-1, 443)) return null
    return when (uri.path.orEmpty().substringAfterLast('/').substringAfterLast('.', "").lowercase()) {
        "jpg", "jpeg", "png", "webp", "gif" -> PublicFileKind.Image
        "pdf" -> PublicFileKind.Pdf
        else -> null
    }
}

internal fun downloadPublicPdf(url: String, store: LibraryStore): JSONObject {
    val temp = File(store.mediaRoot, ".pdf-${UUID.randomUUID()}")
    try {
        PublicHttp.read(url, VIDEO_LIMIT) { stream, mime, resolved ->
            val mediaType = mime.substringBefore(';').trim().lowercase()
            if (mediaType == "text/html" || mediaType == "application/xhtml+xml") {
                val output = java.io.ByteArrayOutputStream()
                copyBounded(stream, output, 4L * 1024 * 1024)
                throw DirectAttachmentHtml(output.toByteArray(), mime, resolved)
            }
            require(mediaType in setOf("application/pdf", "application/octet-stream")) {
                "Источник не предоставил файл PDF"
            }
            FileOutputStream(temp).use { output ->
                copyBounded(stream, output, VIDEO_LIMIT)
                output.fd.sync()
            }
        }
        require(temp.length() >= pdfHeader.size && temp.inputStream().use { input ->
            pdfHeader.all { input.read() == it.toInt() }
        }) {
            "Источник не предоставил файл PDF"
        }
        val installed = installVerifiedMediaDownload(temp, store.mediaRoot)
        return JSONObject().put("id", UUID.randomUUID().toString()).put("fileName", "${installed.name}.pdf")
            .put("mimeType", "application/pdf").put("byteSize", installed.length()).put("sha256", installed.name)
            .put("role", "CONTENT").put("originUrl", url)
    } finally {
        temp.delete()
    }
}
