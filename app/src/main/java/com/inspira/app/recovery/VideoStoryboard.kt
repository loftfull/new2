package com.inspira.app.recovery

import android.graphics.*
import android.media.MediaMetadataRetriever
import android.os.Build
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** A contact sheet is a sample. No soundtrack, source URL or raw video is uploaded. */
internal suspend fun videoStoryboard(file: File, digest: String, evidence: String?): RecoveryChatAttachment.Photo {
    require(digest.isNotBlank() && hash(file) == digest)
    val decoder = MediaMetadataRetriever()
    try {
        decoder.setDataSource(file.path)
        fun field(key: Int) = requireNotNull(decoder.extractMetadata(key)?.toLongOrNull()).also { require(it > 0) }
        val duration = field(MediaMetadataRetriever.METADATA_KEY_DURATION)
        val size = requireNotNull(decoder.videoDisplaySize())
        val width = size.width.toLong()
        val height = size.height.toLong()
        require(width in 1..16384 && height in 1..16384 && duration <= Long.MAX_VALUE / 1000)
        val sheet = Bitmap.createBitmap(1280, 1280, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(sheet)
            canvas.drawColor(Color.BLACK)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                color = Color.WHITE
                textSize = 26f
            }
            val times = aiVideoFramePositions(duration, 4)
            for ((index, time) in times.withIndex()) {
                currentCoroutineContext().ensureActive()
                fun decode(mode: Int): Bitmap? {
                    val us = time * 1000
                    if (Build.VERSION.SDK_INT >= 27) {
                        val factor = minOf(1f, 632f / width, 590f / height)
                        val scaled = decoder.getScaledFrameAtTime(us, mode, (width * factor).toInt().coerceAtLeast(1),
                            (height * factor).toInt().coerceAtLeast(1))
                        if (scaled != null) return scaled
                    }
                    return if (width * height <= 8_000_000) decoder.getFrameAtTime(us, mode) else null
                }
                val frame = requireNotNull(decode(MediaMetadataRetriever.OPTION_CLOSEST)
                    ?: decode(MediaMetadataRetriever.OPTION_CLOSEST_SYNC)) { "Кадр недоступен" }
                try {
                    val scale = minOf(632f / frame.width, 590f / frame.height)
                    val x = index % 2 * 640f
                    val y = index / 2 * 640f
                    val dx = frame.width * scale / 2
                    val dy = frame.height * scale / 2
                    canvas.drawBitmap(frame, null, RectF(x+320-dx, y+297-dy, x+320+dx, y+297+dy), paint)
                    canvas.drawText("${index+1}  ≈ ${playbackTime(time)}", x+16, y+625, paint)
                } finally { frame.recycle() }
            }
            require(hash(file) == digest)
            val bytes = ByteArrayOutputStream().use {
                check(sheet.compress(Bitmap.CompressFormat.JPEG, 88, it))
                it.toByteArray().also { data -> require(data.size in 1..AiCenterMaxPhotoBytes) }
            }
            val title = "Выборка кадров · ${times.size}"
            val positions = times.joinToString { "[" + playbackTime(it) + "]" }
            val caption = "$title · примерные позиции $positions"
            return RecoveryChatAttachment.Photo(caption, bytes, RecoveryAiContext(caption, "",
                evidence?.takeIf(String::isNotBlank) ?: "Речь и надписи не распознаны."), times)
        } finally { sheet.recycle() }
    } finally { decoder.release() }
}
