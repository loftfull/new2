package com.inspira.app.recovery

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Stream decoded, mono PCM16 without microphone access or temporary audio files. */
internal suspend fun readVideoAudio(
    file: File,
    maxDurationMs: Long,
    onPcm: (ShortArray, Int, Long) -> Boolean,
) {
    require(maxDurationMs in 1..LocalSpeechPreviewMs)
    val context = currentCoroutineContext()
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(file.path)
        val index = (0 until extractor.trackCount).firstOrNull {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        } ?: error("В видео нет звуковой дорожки")
        val track = extractor.getTrackFormat(index)
        val mime = checkNotNull(track.getString(MediaFormat.KEY_MIME))
        extractor.selectTrack(index)
        val decoder = MediaCodec.createDecoderByType(mime)
        try {
            decoder.configure(track, null, null, 0)
            decoder.start()
            var format = track
            var endOfInput = false
            var emptyIterations = 0
            var firstTimeUs: Long? = null
            var emittedDurationUs = 0L
            val limitUs = maxDurationMs * 1_000L
            val info = MediaCodec.BufferInfo()
            while (true) {
                context.ensureActive()
                if (!endOfInput) {
                    val inputIndex = decoder.dequeueInputBuffer(3_000)
                    if (inputIndex >= 0) {
                        val input = checkNotNull(decoder.getInputBuffer(inputIndex)).apply { clear() }
                        val size = extractor.readSampleData(input, 0)
                        val time = extractor.sampleTime
                        if (firstTimeUs == null && size >= 0) firstTimeUs = time
                        if (size < 0 || time - (firstTimeUs ?: 0L) >= limitUs) {
                            decoder.queueInputBuffer(inputIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            endOfInput = true
                        } else {
                            decoder.queueInputBuffer(inputIndex, 0, size, time, 0)
                            extractor.advance()
                        }
                    }
                }
                val output = decoder.dequeueOutputBuffer(info, 5_000)
                when {
                    output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        format = decoder.outputFormat
                        emptyIterations = 0
                    }
                    output >= 0 -> {
                        emptyIterations = 0
                        val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        val keepGoing = try {
                            if (info.size > 0) {
                                val buffer = checkNotNull(decoder.getOutputBuffer(output)).duplicate()
                                buffer.position(info.offset)
                                buffer.limit(info.offset + info.size)
                                val encoding = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                                    format.getInteger(MediaFormat.KEY_PCM_ENCODING)
                                } else AudioFormat.ENCODING_PCM_16BIT
                                val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                                require(rate in 8_000..192_000) { "Не поддерживается частота аудио" }
                                val samples = monoPcm(buffer, format.getInteger(MediaFormat.KEY_CHANNEL_COUNT), encoding)
                                val left = ((limitUs - emittedDurationUs) * rate / 1_000_000L).coerceAtLeast(0)
                                val count = minOf(left, samples.size.toLong()).toInt()
                                emittedDurationUs += count * 1_000_000L / rate
                                count > 0 && onPcm(if (count == samples.size) samples else samples.copyOf(count), rate,
                                    info.presentationTimeUs.coerceAtLeast(0L)) &&
                                    count == samples.size
                            } else true
                        } finally {
                            decoder.releaseOutputBuffer(output, false)
                        }
                        if (eos || !keepGoing) break
                    }
                    ++emptyIterations > 500 -> error("Аудиодекодер не вернул данные")
                }
            }
        } finally {
            decoder.release()
        }
    } finally {
        extractor.release()
    }
}

internal fun monoPcm(buffer: ByteBuffer, channels: Int, encoding: Int): ShortArray {
    require(channels in 1..16) { "Не поддерживается число аудиоканалов" }
    val pcm = buffer.order(ByteOrder.nativeOrder())
    return when (encoding) {
        AudioFormat.ENCODING_PCM_16BIT -> ShortArray(pcm.remaining() / (2 * channels)) {
            var sum = 0
            repeat(channels) { sum += pcm.short }
            (sum / channels).toShort()
        }
        AudioFormat.ENCODING_PCM_FLOAT -> ShortArray(pcm.remaining() / (4 * channels)) {
            var sum = 0f
            repeat(channels) { sum += pcm.float.takeIf(Float::isFinite) ?: 0f }
            ((sum / channels).coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort()
        }
        else -> error("Не поддерживается формат PCM")
    }
}
