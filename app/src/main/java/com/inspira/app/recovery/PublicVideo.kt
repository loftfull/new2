package com.inspira.app.recovery

import android.media.MediaMetadataRetriever
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import java.util.UUID

internal const val VIDEO_LIMIT = 64L * 1024 * 1024

/** Cheap enough for display. Digest verification is explicitly reserved for background import/repair. */
internal fun LibraryStore.usableVideoFile(asset: JSONObject, verifySha256: Boolean = false): File? {
    if (!asset.text("mimeType").startsWith("video/")) return null
    val file = localFile(asset) ?: return null
    val length = file.length()
    if (length !in 1L..VIDEO_LIMIT || (asset.has("byteSize") && asset.optLong("byteSize", -1L) != length)) return null
    if (verifySha256 && runCatching { hash(file).equals(asset.text("sha256"), true) }.getOrDefault(false).not()) return null
    return file
}

/** Remote bytes have already passed decoder/MIME validation before this atomic installation. */
internal fun installVerifiedMediaDownload(temp: File, mediaRoot: File): File {
    val digest = hash(temp)
    val target = File(mediaRoot, digest)
    if (target.isFile && runCatching { hash(target) == digest }.getOrDefault(false)) return target
    // A corrupt file with the intended content hash is replaceable only by bytes hashing to that name.
    // Never remove the previous file before the replacement is complete.
    java.nio.file.Files.move(temp.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING,
        java.nio.file.StandardCopyOption.ATOMIC_MOVE)
    return target
}

internal fun LibraryEntry.expectsInstagramVideo(allowRouteHint: Boolean = true): Boolean {
    val (route, shortcode) = instagramPostIdentity(url) ?: return false
    val address = web?.text("requestedUrl").orEmpty().ifBlank { web?.text("resolvedUrl").orEmpty() }
    val kind = web?.text("instagramKind").orEmpty().takeIf { instagramPostIdentity(address)?.second == shortcode }
    val publication = json.optJSONObject("publication")
    val legacyVideo = publication?.text("kind") == "VIDEO" && publication.text("shortcode") == shortcode
    val confirmedVideo = kind == "VIDEO" && (allowRouteHint || web?.optBoolean("instagramVideoVerified") == true ||
        web?.optJSONArray("readerBlocks")?.objects()?.any { it.text("kind") == "VIDEO" } == true)
    return confirmedVideo || legacyVideo ||
        (allowRouteHint && route in setOf("reel", "tv") && kind !in setOf("PHOTO", "CAROUSEL"))
}

/** Background-only migration predicate. Explicit cancellation/removal always wins over automatic repair. */
internal fun needsInstagramVideoRecovery(entry: LibraryEntry, store: LibraryStore): Boolean {
    if (entry.state !in setOf("READY", "PARTIAL", "FAILED", "ERROR") || entry.collectionOnly || entry.hiddenMedia.isNotEmpty()) return false
    return entry.expectsInstagramVideo() && entry.content.none { store.usableVideoFile(it, verifySha256 = true) != null }
}


internal fun isDirectVideoUrl(url: String): Boolean {
    val uri = runCatching { URI(url) }.getOrNull() ?: return false
    return uri.scheme == "https" && uri.path.orEmpty().lowercase().substringAfterLast('.') in setOf("mp4", "webm")
}

internal fun youtubeVideoId(url: String): String? {
    val uri = runCatching { URI(url) }.getOrNull() ?: return null
    val parts = uri.path.orEmpty().trim('/').split('/')
    val host = uri.host.orEmpty().lowercase().removePrefix("www.").removePrefix("m.")
    val id = when {
        host == "youtu.be" && parts.size == 1 -> parts.first()
        host == "youtube.com" && parts == listOf("watch") -> uri.rawQuery?.split('&')
            ?.firstOrNull { it.startsWith("v=") }?.substringAfter('=')
        host in setOf("youtube.com", "youtube-nocookie.com") && parts.size == 2 &&
            parts.first() in setOf("embed", "shorts", "live") -> parts.last()
        else -> null
    }
    return id?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{11}")) }
}

internal fun downloadPublicVideo(url: String, store: LibraryStore, instagram: Boolean = false,
    allowUrl: (String) -> Boolean = { true }): JSONObject {
    val temp = File(store.mediaRoot, ".video-${UUID.randomUUID()}")
    try {
        val outputFile = try { FileOutputStream(temp) } catch (error: java.io.IOException) { throw ImportStorageException(error) }
        val mime = outputFile.use { output ->
            PublicHttp.read(url, VIDEO_LIMIT, { (!instagram || isInstagramMediaUrl(it)) && allowUrl(it) }) { body, type, _ ->
                val normalized = type.substringBefore(';').trim().lowercase()
                require(normalized in setOf("video/mp4", "video/webm")) { "Источник не предоставил файл MP4 или WebM" }
                body.use { copyBounded(it, object : java.io.OutputStream() {
                    override fun write(value: Int) {
                        try { output.write(value) } catch (error: java.io.IOException) { throw ImportStorageException(error) }
                    }

                    override fun write(bytes: ByteArray, offset: Int, length: Int) {
                        try { output.write(bytes, offset, length) } catch (error: java.io.IOException) { throw ImportStorageException(error) }
                    }
                }, VIDEO_LIMIT) }
                try { output.fd.sync() } catch (error: java.io.IOException) { throw ImportStorageException(error) }
                normalized
            }
        }
        val metadata = JSONObject()
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(temp.path)
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            require(width > 0 && height > 0) { "Файл не содержит читаемой видеодорожки" }
            val rotated = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) in setOf("90", "270")
            metadata.put("width", if (rotated) height else width).put("height", if (rotated) width else height)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.let { metadata.put("durationMs", it) }
        } finally {
            retriever.release()
        }
        val file = try { installVerifiedMediaDownload(temp, store.mediaRoot) }
        catch (error: java.io.IOException) { throw ImportStorageException(error) }
        val digest = file.name
        return metadata.put("id", UUID.randomUUID().toString()).put("sha256", digest)
            .put("fileName", "$digest.${mime.substringAfter('/')}")
            .put("mimeType", mime).put("byteSize", file.length()).put("role", "CONTENT").put("originUrl", url)
    } finally {
        temp.delete()
    }
}

private fun publicYouTubeMedia(url: String): Boolean = runCatching {
    val uri = URI(url)
    uri.scheme == "https" && uri.host.orEmpty().endsWith(".googlevideo.com") && uri.userInfo == null
}.getOrDefault(false)

internal fun youtubeProgressiveUrls(html: String, id: String): List<String> {
    val marker = Regex("""(?:var\s+)?ytInitialPlayerResponse\s*=\s*(?=\{)""").find(html) ?: return emptyList()
    val response = runCatching { org.json.JSONTokener(html.substring(marker.range.last + 1)).nextValue() as? JSONObject }
        .getOrNull() ?: return emptyList()
    if (response.optJSONObject("videoDetails")?.text("videoId") != id ||
        response.optJSONObject("playabilityStatus")?.text("status") != "OK") return emptyList()
    return response.optJSONObject("streamingData")?.optJSONArray("formats")?.objects().orEmpty()
        .filter { it.text("mimeType").startsWith("video/mp4") && it.optInt("audioChannels") > 0 &&
            it.text("contentLength").toLongOrNull()?.let { length -> length <= VIDEO_LIMIT } != false }
        .sortedByDescending { it.optInt("height") }.map { it.text("url") }
        .filter(::publicYouTubeMedia).distinct().take(3)
}

internal fun fetchPublicYouTubeVideo(id: String, store: LibraryStore): JSONObject? {
    val urls = listOf("https://www.youtube.com/watch?v=$id", "https://www.youtube.com/embed/$id")
    return runCatching {
        firstDownload(urls) { page ->
            val (html, _, _) = PublicHttp.fetch(page, 4L * 1024 * 1024)
            firstDownload(youtubeProgressiveUrls(html.toString(Charsets.UTF_8), id)) {
                downloadPublicVideo(it, store, allowUrl = ::publicYouTubeMedia)
            }
        }
    }.getOrNull()
}
