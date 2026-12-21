package com.inspira.app.recovery

import org.json.JSONObject
import java.net.URI

private val instagramHeading = Regex(
    """^(.+?)\s+on Instagram(?::\s*["“«](.*)["”»])?$""",
    setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
)
private val instagramMetrics = Regex(
    """^\s*[\d.,]+\s*[KMB]?\s+likes?(?:\s*[,·]\s*[\d.,]+\s*[KMB]?\s+comments?)?\s*[-–—]\s*[^\r\n:]+$""",
    RegexOption.IGNORE_CASE,
)
private val instagramMetricCaption = Regex(
    """^\s*[\d.,]+\s*[KMB]?\s+likes?.*?\s[-–—]\s.*?:\s*["“](.*)["”]\.?\s*$""",
    setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
)

internal fun splitInstagramHeading(raw: String): Pair<String, String?> {
    val title = displayText(raw).trim()
    val match = instagramHeading.matchEntire(title) ?: return title to null
    return match.groupValues[1].trim() to match.groupValues[2].trim().takeIf(String::isNotBlank)
}

internal fun instagramCaption(raw: String): String {
    val caption = raw.trim()
    val quotedCaption = instagramMetricCaption.matchEntire(caption)?.groupValues?.get(1)?.trim()
    return quotedCaption ?: caption.takeUnless(instagramMetrics::matches).orEmpty()
}

private val readerWhitespace = Regex("""[\s\u00a0]+""")

internal fun sameReaderText(first: String, second: String): Boolean {
    if (first == second && '&' !in first) return first.isNotBlank()
    // Compare the first divergent letters before normalizing thousands of characters.
    // Whitespace, entities and punctuation still go through the original comparison.
    for (i in 0 until minOf(first.length, second.length)) {
        val a = first[i]
        val b = second[i]
        if (a == '&' || b == '&') break
        if (a != b) {
            if (a.isLetterOrDigit() && b.isLetterOrDigit()) return false
            break
        }
    }
    fun normalized(text: String) = displayText(text).replace(readerWhitespace, " ").trim()
    val left = normalized(first)
    return left.isNotBlank() && left == normalized(second)
}

internal fun JSONObject.readerBlockText(): String =
    optJSONArray("runs")?.objects().orEmpty().joinToString("") { it.text("text") }

internal val LibraryEntry.readerTitle: String
    get() = if (source == "Instagram" && json.text("recoveryTitleOrigin") != "user") {
        splitInstagramHeading(title).first
    } else displayText(title)

internal val LibraryEntry.hasReaderBodyOverride: Boolean
    get() = json.has("recoveryReadingText") && json.opt("recoveryReadingText") is String

internal val LibraryEntry.sourceReaderBody: String
    get() {
        if (hasReaderBodyOverride) return json.text("recoveryReadingText").let {
            if (json.optBoolean(READER_LITERAL_EDIT_KEY)) it else displayText(it)
        }
        return web?.text("readableText").orEmpty()
            .ifBlank { json.optJSONObject("publication")?.text("caption").orEmpty() }
            .ifBlank {
                val description = web?.text("description").orEmpty()
                if (source == "Instagram") instagramCaption(description) else description
            }
            .ifBlank {
                if (source == "Instagram") {
                    val original = json.text("recoverySourceHeading").ifBlank { title }
                    splitInstagramHeading(original).second.orEmpty()
                } else ""
            }
            .ifBlank { json.optJSONObject("recoveryPreviewMetadata")?.let { metadata ->
                metadata.text("description").ifBlank { metadata.text("readerExcerpt") }
            }.orEmpty() }
            .ifBlank { sharedCaption }
            .ifBlank { json.text("originalText").takeUnless { it.trim() == url }.orEmpty() }
    }

internal val LibraryEntry.readerBody: String
    get() = sourceReaderBody.let { body ->
        if (hasReaderBodyOverride || json.optBoolean("recoverySharedContent")) body
        else body.takeUnless { sameReaderText(it, catalogTitle(this)) }.orEmpty()
    }

internal val LibraryEntry.sharedCaption: String
    get() = json.text("recoveryShareText").lineSequence().filterNot { line ->
        val value = line.trim()
        value.startsWith("content://") || value.startsWith("file://") ||
            (linksFromText(value).singleOrNull() == value)
    }.joinToString("\n").trim()

private val LibraryEntry.originalReaderBlocks: List<JSONObject>
    get() {
        val blocks = web?.optJSONArray("readerBlocks")?.objects().orEmpty()
        val firstText = blocks.indexOfFirst { it.readerBlockText().isNotBlank() }
        val heading = catalogTitle(this)
        return blocks.filterIndexed { index, block ->
            index != firstText || block.text("kind") !in setOf("HEADING", "PARAGRAPH") ||
                !sameReaderText(block.readerBlockText(), heading)
        }
    }

internal val LibraryEntry.readerBlocks: List<JSONObject>
    get() = if (hasReaderBodyOverride) reviseReaderBlocks(originalReaderBlocks, readerBody) else originalReaderBlocks

internal val LibraryEntry.editableReaderText: String
    get() {
        if (hasReaderBodyOverride) return readerBody
        val structured = originalReaderBlocks.map { it.editableBlockText() }.filter(String::isNotBlank)
        return if (structured.isNotEmpty()) structured.joinToString("\n\n")
        else readingParagraphs(displayText(readerBody), source == "Instagram").joinToString("\n\n") { it.text }
    }

internal val LibraryEntry.snapshotAttachmentId: String?
    get() {
        val snapshotKinds = setOf("LINK_SNAPSHOT", "METADATA_SNAPSHOT", "READER_SNAPSHOT")
        val storedId = web?.text("previewAttachmentId").orEmpty().takeIf { web?.text("previewKind") in snapshotKinds }
        return storedId?.takeIf(String::isNotBlank) ?: json.text("recoverySnapshotAttachmentId").takeIf(String::isNotBlank)
    }

internal val LibraryEntry.visualAttachments: List<JSONObject>
    get() {
        val snapshot = snapshotAttachmentId
        return attachments.filter { it.text("id") != snapshot && !hidesMedia(it) && !isMaxServiceCover(it) && !it.optBoolean("recoveryReplacementVariant") &&
            !(it.text("role") == "EDITED" && json.optJSONObject("recoveryImageReplacements")?.let { map -> map.keys().asSequence().any { key -> map.text(key) == it.text("id") } } == true)
        }.map(::renderAttachment)
    }

internal val LibraryEntry.orderedSocialMedia: List<String>
    get() = if (telegramLinkHost(runCatching { URI(url).host }.getOrNull()) || xPostId(url) != null ||
        vkWallPost(url) != null || maxMessagePath(url) != null) {
        val contentIds = content.mapTo(hashSetOf()) { it.text("id") }
        readerBlocks.asSequence()
        .filter { it.text("kind") in setOf("IMAGE", "VIDEO") }
        .map { it.text("attachmentId") }.filter { it in contentIds }.distinct().toList()
    } else emptyList()

internal fun sameReaderImage(first: JSONObject, second: JSONObject): Boolean {
    if (first.text("id").isNotBlank() && first.text("id") == second.text("id")) return true
    if (first.text("sha256").isNotBlank() && first.text("sha256") == second.text("sha256")) return true
    val firstUrl = first.text("originUrl")
    val secondUrl = second.text("originUrl")
    if (firstUrl.isNotBlank() && firstUrl == secondUrl) return true
    fun ixbtOriginal(url: String) = runCatching {
        val uri = URI(url)
        val marker = "/ixbt-images/"
        uri.rawPath?.substringAfter(marker, "")?.takeIf { uri.host == "media.ixbt.site" && it.isNotBlank() }
    }.getOrNull()
    val original = ixbtOriginal(firstUrl)
    return original != null && original == ixbtOriginal(secondUrl)
}

/** Current logical photos, excluding retained superseded downloads and derived history. */
internal val LibraryEntry.collectionPhotos: List<JSONObject>
    get() {
        val photos = content.filter { it.text("mimeType").startsWith("image/") }
        val order = web?.optJSONArray("instagramOriginalIds")?.strings().orEmpty().ifEmpty {
            if ((web?.optInt("pinterestExpectedAssets") ?: 0) > 0) {
                readerBlocks.filter { it.text("kind") == "IMAGE" }.map { it.text("attachmentId") }.filter(String::isNotBlank)
            } else emptyList()
        }
        if (order.isEmpty()) return photos
        val byId = photos.associateBy { it.text("id") }
        return order.distinct().mapNotNull(byId::get)
    }
