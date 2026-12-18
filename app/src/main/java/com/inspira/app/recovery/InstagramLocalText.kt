package com.inspira.app.recovery

import android.content.Context
import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

private val instagramOcrDispatcher = Dispatchers.IO.limitedParallelism(1)

/** Only inspect verified local media. A bounded sample keeps imports usable on older phones. */
internal suspend fun instagramLocalText(context: Context, files: List<Pair<File, JSONObject>>): List<String> =
    withContext(instagramOcrDispatcher) {
        val videos = files.filter { it.second.text("mimeType").startsWith("video/") }
        val images = files.filter { it.second.text("mimeType").startsWith("image/") }
        val samples = buildList<() -> Bitmap?> {
            for ((file, asset) in videos.take(1)) {
                val duration = asset.optLong("durationMs").coerceIn(0, 24 * 60 * 60_000L)
                for (fraction in listOf(.14, .48, .79)) {
                    add { videoThumbnail(file, 960, (duration * fraction * 1_000).toLong()) }
                }
            }
            val indexes = when {
                images.size <= 2 -> images.indices.toList()
                videos.isNotEmpty() -> listOf(images.size / 2)
                else -> listOf(0, images.size / 2, images.lastIndex)
            }
            for (index in indexes) add { decodeMediaImage(images[index].first, 960) }
        }
        samples.take(4).mapNotNull { load ->
            ensureActive()
            waitForInstagramPlaybackIdle()
            val bitmap = try {
                load()
            } catch (_: java.io.IOException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
            try {
                bitmap?.let { RapidPhotoOcr.recognize(context, it).trim().take(2_000) }?.takeIf(String::isNotBlank)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            } catch (_: LinkageError) {
                null
            } finally {
                bitmap?.recycle()
            }
        }
    }
