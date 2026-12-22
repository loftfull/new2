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
    startMs: Long = 0,
    onPcm: (ShortArray, Int, Long) -> Boolean,
) {
    require(maxDurationMs in 1..LocalSpeechPreviewMs)
    require(startMs in 0..(Long.MAX_VALUE / 1_000 - maxDurationMs))
    val startUs = startMs * 1_000
    val endUs = startUs + maxDurationMs * 1_000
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
        val offsetUs = if (mime == MediaFormat.MIMETYPE_AUDIO_AAC && track.containsKey(MediaFormat.KEY_ENCODER_DELAY)
            && track.containsKey(MediaFormat.KEY_SAMPLE_RATE) && track.containsKey("track-id") && extractor.sampleTime == 0L)
            aacEditOffsetUs(file, track.getInteger("track-id"), track.getInteger(MediaFormat.KEY_SAMPLE_RATE),
                track.getInteger(MediaFormat.KEY_ENCODER_DELAY)) else 0L
        // Apply the verified edit once, in presentation time. This also prevents
        // MediaCodec discarding priming samples again after a non-zero seek.
        if (offsetUs > 0) track.setInteger(MediaFormat.KEY_ENCODER_DELAY, 0)
        // Some Android AAC decoders discard initial output after a seek. Feed preroll
        // into the decoder and clip its output using the original presentation timestamps.
        val seekUs = (startUs - 2_000_000L).coerceAtLeast(0)
        if (seekUs > 0) extractor.seekTo(seekUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        val decoder = MediaCodec.createDecoderByType(mime)
        try {
            decoder.configure(track, null, null, 0)
            decoder.start()
            var format = track
            var endOfInput = false
            var emptyIterations = 0
            val info = MediaCodec.BufferInfo()
            while (true) {
                context.ensureActive()
                if (!endOfInput) {
                    val inputIndex = decoder.dequeueInputBuffer(3_000)
                    if (inputIndex >= 0) {
                        val input = checkNotNull(decoder.getInputBuffer(inputIndex)).apply { clear() }
                        val size = extractor.readSampleData(input, 0)
                        val time = extractor.sampleTime
                        if (size < 0 || time - offsetUs >= endUs) {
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
                                val timeUs = info.presentationTimeUs - offsetUs
                                val start = audioSampleOffset(startUs, timeUs, rate, samples.size)
                                val end = audioSampleOffset(endUs, timeUs, rate, samples.size)
                                val keepReading = if (start < end) {
                                    val clipped = if (start == 0 && end == samples.size) samples else samples.copyOfRange(start, end)
                                    onPcm(clipped, rate, timeUs + start.toLong() * 1_000_000 / rate)
                                } else true
                                keepReading && end == samples.size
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

/** First sample whose timestamp is at or after the boundary. */
internal fun audioSampleOffset(boundaryUs: Long, bufferTimeUs: Long, rate: Int, size: Int): Int {
    val bufferDurationUs = (size.toLong() * 1_000_000 + rate - 1) / rate
    if (boundaryUs <= bufferTimeUs) return 0
    // Bound the subtraction even for malformed timestamps far outside the selected window.
    if (bufferTimeUs <= boundaryUs - bufferDurationUs) return size
    val deltaUs = boundaryUs - bufferTimeUs
    return ((deltaUs * rate + 999_999) / 1_000_000).toInt().coerceAtMost(size)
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
