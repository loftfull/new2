package com.inspira.app.recovery

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import java.nio.FloatBuffer
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.ceil
import kotlin.math.roundToInt

internal data class MediaOcrResult(val text: String, val model: String, val engine: String,
    val grid: List<List<String>>? = null,
) : java.io.Serializable

internal data class RapidOcrResult(val text: String, val grid: List<List<String>>? = null)

internal class OcrRegionTooDenseException : IllegalStateException("На изображении слишком много строк. Выделите меньшую область.")

/** PP-OCRv5, models and dictionaries pinned to the RapidOCR registry. */
internal object RapidPhotoOcr {
    private const val HEIGHT = 48
    private const val MAX_WIDTH = 2048
    private const val MODEL_FOLDER = "ocr/rapid"
    private val environment by lazy { OrtEnvironment.getEnvironment() }
    private val recognition = ReentrantLock()

    fun recognize(context: Context, image: Bitmap): String = read(context, image).text

    fun read(context: Context, image: Bitmap, tableOnly: Boolean = false): RapidOcrResult = recognition.withLock {
        OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(2)
            options.setInterOpNumThreads(1)
            fun open(name: String): OrtSession = environment.createSession(
                context.assets.open("$MODEL_FOLDER/$name.onnx").use { it.readBytes() }, options,
            )
            fun dictionary(name: String) = listOf("") + context.assets.open("$MODEL_FOLDER/$name.txt")
                .bufferedReader().use { it.readLines() } + listOf(" ")

            val downscale = minOf(1f, 1440f / maxOf(image.width, image.height))
            val w = ((image.width * downscale / 32).roundToInt().coerceAtLeast(1)) * 32
            val h = ((image.height * downscale / 32).roundToInt().coerceAtLeast(1)) * 32
            val lines = open("detector").use { detector ->
                val prediction = run(detector, image, w, h, w)
                val mapWidth = prediction.shape.last().toInt()
                val mapHeight = prediction.shape[prediction.shape.lastIndex - 1].toInt()
                detectedLines(prediction.values, mapWidth, mapHeight, image.width, image.height)
            }
            if (lines.isEmpty()) return RapidOcrResult("")
            if (lines.size > 180) throw OcrRegionTooDenseException()
            val cyrillic = dictionary("cyrillic")
            val english = dictionary("english")
            open("cyrillic").use { russianSession ->
                open("english").use { englishSession ->
                    val fragments = lines.mapNotNull { bounds ->
                        val line = Bitmap.createBitmap(image, bounds.left, bounds.top, bounds.width(), bounds.height())
                        try {
                            val actualWidth = ceil(HEIGHT * line.width.toFloat() / line.height).toInt().coerceIn(1, MAX_WIDTH)
                            val tensorWidth = maxOf(320, ((actualWidth + 31) / 32) * 32)
                            val primary = decode(run(russianSession, line, actualWidth, HEIGHT, tensorWidth), cyrillic)
                            val commandCandidate = primary.text.firstOrNull() in listOf('/', '|', '[')
                            val result = if (commandCandidate || primary.text.none { it in 'А'..'я' || it in "Ёё" } ||
                                primary.text.isBlank()) {
                                val alternative = decode(run(englishSession, line, actualWidth, HEIGHT, tensorWidth), english)
                                val latinCommand = commandCandidate && alternative.text.matches(Regex("""^[/|\[][A-Za-z][A-Za-z0-9_-]{1,30}:?$"""))
                                if (alternative.confidence >= primary.confidence - .02f ||
                                    latinCommand && alternative.confidence >= .58f) alternative else primary
                            } else primary
                            result.text.takeIf { result.confidence >= .55f && it.any(Char::isLetterOrDigit) }?.let {
                                OcrFragment(bounds.left, bounds.top, bounds.right, bounds.bottom, it)
                            }
                        } finally {
                            if (line !== image) line.recycle()
                        }
                    }
                    val commands = arrangeOcrTable(fragments)
                    val text = commands ?: if (tableOnly) "" else formatDocumentOcr(arrangeOcrText(fragments))
                    return RapidOcrResult(text, if (commands == null && !tableOnly) detectOcrGrid(fragments) else null)
                }
            }
        }
    }

    // The caller already knows the position of each cell. Reuse one recognizer without running detection.
    fun verifyNumericCells(context: Context, bounds: List<Rect>, crop: (Rect) -> Bitmap): List<String?> {
        if (bounds.isEmpty() || !recognition.tryLock()) return emptyList()
        try {
            return readNumericCrops(context, bounds, crop)
        } finally {
            recognition.unlock()
        }
    }

    private fun readNumericCrops(context: Context, bounds: List<Rect>, crop: (Rect) -> Bitmap): List<String?> {
        val alphabet = listOf("") + context.assets.open("$MODEL_FOLDER/english.txt")
            .bufferedReader().use { it.readLines() } + listOf(" ")
        OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(2)
            options.setInterOpNumThreads(1)
            val model = context.assets.open("$MODEL_FOLDER/english.onnx").use { it.readBytes() }
            environment.createSession(model, options).use { session ->
                return bounds.map { rect ->
                    val image = crop(rect)
                    try {
                        val width = ceil(HEIGHT * image.width.toFloat() / image.height).toInt().coerceIn(1, MAX_WIDTH)
                        val paddedWidth = maxOf(320, ((width + 31) / 32) * 32)
                        val reading = decode(run(session, image, width, HEIGHT, paddedWidth), alphabet)
                        reading.text.takeIf { reading.minimumConfidence >= .80f && ocrNumericCell.matches(it) }
                    } finally {
                        image.recycle()
                    }
                }
            }
        }
    }

    private data class Prediction(val values: FloatArray, val shape: LongArray)

    private fun run(session: OrtSession, bitmap: Bitmap, width: Int, height: Int, paddedWidth: Int): Prediction {
        val scaled = Bitmap.createScaledBitmap(bitmap, width, height, true)
        val pixels = IntArray(width * height)
        try { scaled.getPixels(pixels, 0, width, 0, 0, width, height) }
        finally { if (scaled !== bitmap) scaled.recycle() }
        val plane = paddedWidth * height
        val input = FloatArray(plane * 3)
        for (y in 0 until height) for (x in 0 until width) {
            val pixel = pixels[y * width + x]
            val alpha = pixel ushr 24
            val position = y * paddedWidth + x
            for (channel in 0..2) {
                val value = (pixel ushr (8 * channel)) and 255
                val opaque = (value * alpha + 255 * (255 - alpha)) / 255f
                input[channel * plane + position] = opaque / 127.5f - 1f
            }
        }
        return OnnxTensor.createTensor(environment, FloatBuffer.wrap(input),
            longArrayOf(1, 3, height.toLong(), paddedWidth.toLong())).use { tensor ->
            session.run(mapOf("x" to tensor)).use { output ->
                val value = output[0] as OnnxTensor
                val buffer = value.floatBuffer
                Prediction(FloatArray(buffer.remaining()).also { buffer.get(it) }, value.info.shape)
            }
        }
    }

    private data class LineText(val text: String, val confidence: Float, val minimumConfidence: Float)

    private fun decode(prediction: Prediction, alphabet: List<String>): LineText {
        val classes = prediction.shape.last().toInt()
        check(classes == alphabet.size) { "Алфавит OCR не совпадает с моделью" }
        var previous = 0
        var score = 0f
        var minimumConfidence = 1f
        var length = 0
        val text = buildString {
            for (start in prediction.values.indices step classes) {
                var best = 0
                for (index in 1 until classes) {
                    if (prediction.values[start + index] > prediction.values[start + best]) best = index
                }
                if (best != 0 && best != previous) {
                    append(alphabet[best])
                    val confidence = prediction.values[start + best]
                    score += confidence
                    minimumConfidence = minOf(minimumConfidence, confidence)
                    length++
                }
                previous = best
            }
        }
        return LineText(text.trim(), score / length.coerceAtLeast(1), if (length == 0) 0f else minimumConfidence)
    }

    private fun detectedLines(values: FloatArray, w: Int, h: Int, sourceWidth: Int, sourceHeight: Int): List<Rect> {
        val mask = BooleanArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            if (values[y * w + x] < .35f) continue
            // A small horizontal dilation bridges broken strokes while keeping rows separate.
            for (column in maxOf(0, x - 1)..minOf(w - 1, x + 1)) mask[y * w + column] = true
        }
        val queue = IntArray(mask.size)
        val lines = mutableListOf<Rect>()
        for (index in mask.indices) {
            if (!mask[index]) continue
            var read = 0
            var size = 0
            fun push(point: Int) {
                if (!mask[point]) return
                mask[point] = false
                queue[size++] = point
            }
            push(index)
            var left = w
            var top = h
            var right = 0
            var bottom = 0
            var score = 0f
            while (read < size) {
                val point = queue[read++]
                val x = point % w
                val y = point / w
                left = minOf(left, x); top = minOf(top, y)
                right = maxOf(right, x); bottom = maxOf(bottom, y)
                score += values[point]
                if (x > 0) push(point - 1)
                if (x < w - 1) push(point + 1)
                if (y > 0) push(point - w)
                if (y < h - 1) push(point + w)
            }
            if (right - left < 6 || bottom - top < 2 || score / size < .40f) continue
            val margin = ((bottom - top + 1) * .52f).coerceAtLeast(2f)
            val sx = sourceWidth.toFloat() / w
            val sy = sourceHeight.toFloat() / h
            val l = ((left - margin) * sx).roundToInt().coerceIn(0, sourceWidth - 1)
            val t = ((top - margin) * sy).roundToInt().coerceIn(0, sourceHeight - 1)
            val r = ((right + margin + 1) * sx).roundToInt().coerceIn(l + 1, sourceWidth)
            val b = ((bottom + margin + 1) * sy).roundToInt().coerceIn(t + 1, sourceHeight)
            lines += Rect(l, t, r, b)
        }
        return lines.sortedWith(compareBy<Rect> { it.centerY() }.thenBy { it.left })
    }
}
