package com.inspira.app.recovery

import android.content.Context
import android.content.Intent
import android.net.Uri
import org.json.JSONObject
import org.json.JSONArray
import java.io.File

internal sealed interface PostPart {
    val label: String
    data class Media(val asset: JSONObject, val prepared: PreparedImage? = null) : PostPart {
        override val label: String
            get() = if (asset.text("mimeType").startsWith("video/")) "Видео" else "Фото"
    }
    data class Text(
        val body: String,
        val source: JSONObject? = null,
        val blocks: List<JSONObject> = emptyList(),
    ) : PostPart {
        override val label: String get() = if (source == null) "Текст" else "Скан"
    }
}

internal val LibraryEntry.textPart: PostPart.Text?
    get() {
        if (hasReaderBodyOverride) return readerBody.takeIf(String::isNotBlank)?.let { PostPart.Text(it) }
        val blocks = readerBlocks.filter { it.readerBlockText().isNotBlank() }
        val raw = blocks.joinToString("\n\n") { block ->
            val marker = if (block.text("kind") == "LIST_ITEM") block.text("marker").ifBlank { "•" } + " " else ""
            marker + if (block.text("kind") == "CODE") block.readerBlockText() else displayText(block.readerBlockText())
        }.ifBlank {
            readingParagraphs(displayText(readerBody), source == "Instagram").joinToString("\n\n") { it.text }
        }.ifBlank { note }
        return raw.takeIf(String::isNotBlank)?.let {
            PostPart.Text(it, blocks = blocks)
        }
    }

internal fun partFile(store: LibraryStore, part: PostPart.Media): File =
    checkNotNull(part.prepared?.file?.takeIf(File::isFile) ?: store.localFile(part.asset)) { "Файл недоступен" }

internal fun partDocument(part: PostPart): Intent {
    val (mime, name) = when (part) {
        is PostPart.Media -> part.asset.text("mimeType") to
            part.asset.text("displayName").ifBlank { part.asset.text("fileName") }
        is PostPart.Text -> "text/plain" to if (part.source == null) "Текст поста.txt" else "Распознанный текст.txt"
    }
    return Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
        .setType(mime).putExtra(Intent.EXTRA_TITLE, name)
}

internal fun writePartDocument(context: Context, store: LibraryStore, uri: Uri, part: PostPart) {
    val output = checkNotNull(context.contentResolver.openOutputStream(uri, "wt")) { "Файл назначения недоступен" }
    output.use { stream ->
        when (part) {
            is PostPart.Media -> partFile(store, part).inputStream().use { it.copyTo(stream) }
            is PostPart.Text -> stream.write(part.body.toByteArray(Charsets.UTF_8))
        }
    }
}

internal fun serializePostPart(part: PostPart): String = when (part) {
    is PostPart.Media -> JSONObject().put("asset", part.asset)
        .put("temporary", part.prepared?.file?.name).toString()
    is PostPart.Text -> JSONObject().put("body", part.body).put("source", part.source)
        .put("blocks", JSONArray(part.blocks)).toString()
}

internal fun deserializePostPart(value: String, store: LibraryStore): PostPart? = runCatching {
    val data = JSONObject(value)
    val asset = data.optJSONObject("asset")
    if (asset == null) PostPart.Text(data.text("body"), data.optJSONObject("source"),
        data.optJSONArray("blocks")?.objects().orEmpty())
    else {
        val temp = data.text("temporary").takeIf { it.matches(Regex("[.]derived-[0-9]+[.]png")) }
        PostPart.Media(asset, temp?.let { PreparedImage(asset, File(store.mediaRoot, it)) })
    }
}.getOrNull()

internal fun JSONObject.videoTimeLabel(): String? {
    return optLong("durationMs").takeIf { it >= 1_000 }?.let(::playbackTime)
}

internal fun playbackTime(millis: Long): String {
    val seconds = millis.coerceAtLeast(0) / 1000
    val remainder = (seconds % 60).toString().padStart(2, '0')
    return if (seconds < 3600) "${seconds / 60}:$remainder"
    else "${seconds / 3600}:${(seconds / 60 % 60).toString().padStart(2, '0')}:$remainder"
}
