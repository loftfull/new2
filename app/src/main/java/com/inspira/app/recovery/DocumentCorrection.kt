package com.inspira.app.recovery

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal data class DocumentPoint(val x: Float, val y: Float) : java.io.Serializable {
    fun mix(other: DocumentPoint, fraction: Float) =
        DocumentPoint(x + (other.x - x) * fraction, y + (other.y - y) * fraction)
}

internal data class DocumentFrame(
    val topLeft: DocumentPoint,
    val topRight: DocumentPoint,
    val bottomRight: DocumentPoint,
    val bottomLeft: DocumentPoint,
) : java.io.Serializable {
    val corners get() = listOf(topLeft, topRight, bottomRight, bottomLeft)

    fun move(index: Int, x: Float, y: Float): DocumentFrame {
        val before = corners[index]
        if (!x.isFinite() || !y.isFinite()) return this
        val after = DocumentPoint(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))
        fun candidate(point: DocumentPoint) = when (index) {
            0 -> copy(topLeft = point)
            1 -> copy(topRight = point)
            2 -> copy(bottomRight = point)
            else -> copy(bottomLeft = point)
        }
        val requested = candidate(after)
        if (requested.isValid()) return requested
        // Allow movement towards the other corners without letting edges cross or collapse.
        var accepted = 0f
        var rejected = 1f
        repeat(12) {
            val fraction = (accepted + rejected) / 2
            if (candidate(before.mix(after, fraction)).isValid()) accepted = fraction else rejected = fraction
        }
        return candidate(before.mix(after, accepted))
    }

    fun isValid(): Boolean {
        val points = corners
        return points.indices.all { index ->
            val a = points[index]
            val b = points[(index + 1) % 4]
            val c = points[(index + 2) % 4]
            a.x in 0f..1f && a.y in 0f..1f &&
                hypot(b.x - a.x, b.y - a.y) >= .035f &&
                (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x) >= .0015f
        }
    }

    fun metadata(): JSONArray = JSONArray().apply {
        corners.forEach { put(JSONObject().put("x", it.x.toDouble()).put("y", it.y.toDouble())) }
    }

    companion object {
        val Full = DocumentFrame(DocumentPoint(0f, 0f), DocumentPoint(1f, 0f),
            DocumentPoint(1f, 1f), DocumentPoint(0f, 1f))

        fun fromCrop(edit: ImageEdit) =
            DocumentFrame(DocumentPoint(edit.left, edit.top), DocumentPoint(1 - edit.right, edit.top),
                DocumentPoint(1 - edit.right, 1 - edit.bottom),
                DocumentPoint(edit.left, 1 - edit.bottom)).takeIf(DocumentFrame::isValid) ?: Full
    }
}

internal enum class DocumentStyle(val label: String) {
    Original("Исходные цвета"), Color("Очистить фон"), Grayscale("Ч/б"),
}

internal fun ImageEdit.withDocumentFrame(frame: DocumentFrame): ImageEdit {
    if (!frame.isValid()) return this
    val normalized = frame.takeUnless { it == DocumentFrame.Full }
    return if (documentFrame == null || normalized == null) {
        copy(left = 0f, top = 0f, right = 0f, bottom = 0f, documentFrame = normalized)
    }
    else copy(documentFrame = normalized)
}

internal fun ImageEdit.documentBase(original: Bitmap, checkCancelled: () -> Unit = {}): Bitmap {
    val rectified = documentFrame?.rectify(original, checkCancelled) ?: original
    if (documentStyle == DocumentStyle.Original) return rectified
    val output = try {
        // Rectifying creates a private mutable bitmap. If no geometry was required, leave the source untouched.
        if (rectified === original) checkNotNull(original.copy(Bitmap.Config.ARGB_8888, true)) else rectified
    } catch (failure: Throwable) {
        if (rectified !== original) rectified.recycle()
        throw failure
    }
    try {
        output.cleanDocument(documentStyle == DocumentStyle.Grayscale, checkCancelled)
        return output
    } catch (failure: Throwable) {
        output.recycle()
        throw failure
    }
}

private fun DocumentFrame.rectify(source: Bitmap, checkCancelled: () -> Unit): Bitmap {
    if (this == DocumentFrame.Full || !isValid()) return source
    checkCancelled()
    val width = source.width.toFloat()
    val height = source.height.toFloat()
    fun edge(a: DocumentPoint, b: DocumentPoint) = hypot((a.x - b.x) * width, (a.y - b.y) * height)
    val outWidth = maxOf(edge(topLeft, topRight), edge(bottomLeft, bottomRight))
    val outHeight = maxOf(edge(topLeft, bottomLeft), edge(topRight, bottomRight))
    val scale = minOf(1f, maxOf(width, height) / maxOf(outWidth, outHeight),
        sqrt(width * height / (outWidth * outHeight)))
    val targetWidth = (outWidth * scale).roundToInt().coerceAtLeast(1)
    val targetHeight = (outHeight * scale).roundToInt().coerceAtLeast(1)
    val sourcePoints = corners.flatMap { listOf(it.x * width, it.y * height) }.toFloatArray()
    val destinationPoints = floatArrayOf(0f, 0f, targetWidth.toFloat(), 0f,
        targetWidth.toFloat(), targetHeight.toFloat(), 0f, targetHeight.toFloat())
    val transform = Matrix()
    check(transform.setPolyToPoly(sourcePoints, 0, destinationPoints, 0, 4)) { "Не удалось выпрямить документ" }
    val result = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
    try {
        Canvas(result).drawBitmap(source, transform, Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG))
        checkCancelled()
        return result
    } catch (failure: Throwable) {
        result.recycle()
        throw failure
    }
}

private fun documentLuminance(pixel: Int): Int {
    val light = (54 * Color.red(pixel) + 183 * Color.green(pixel) + 19 * Color.blue(pixel)) ushr 8
    return (light * Color.alpha(pixel) + 255 * (255 - Color.alpha(pixel))) / 255
}

private fun histogramPercentile(histogram: IntArray, fraction: Float): Int {
    val target = (histogram.sum() * fraction).roundToInt().coerceAtLeast(1)
    var total = 0
    return histogram.indices.firstOrNull { value -> total += histogram[value]; total >= target } ?: 255
}

/** Estimates paper brightness across the page with a sparse grid. Lines and glyphs stay in the source pixels. */
private fun Bitmap.cleanDocument(grayscale: Boolean, checkCancelled: () -> Unit) {
    val columns = minOf(width, (width * 12f / maxOf(width, height)).roundToInt().coerceAtLeast(2))
    val rows = minOf(height, (height * 12f / maxOf(width, height)).roundToInt().coerceAtLeast(2))
    val paper = Array(rows) { FloatArray(columns) }
    val global = IntArray(256)
    val histogram = IntArray(256)
    val scanline = IntArray(width)
    for (y in 0 until rows) {
        val y0 = y * height / rows
        val y1 = (y + 1) * height / rows
        for (x in 0 until columns) {
            checkCancelled()
            val x0 = x * width / columns
            val x1 = (x + 1) * width / columns
            val stride = maxOf(1, (maxOf(x1 - x0, y1 - y0) / 22f).roundToInt())
            histogram.fill(0)
            for (sampleY in y0 until y1 step stride) {
                getPixels(scanline, 0, x1 - x0, x0, sampleY, x1 - x0, 1)
                for (i in 0 until x1 - x0 step stride) histogram[documentLuminance(scanline[i])]++
            }
            for (value in histogram.indices) global[value] += histogram[value]
            paper[y][x] = histogramPercentile(histogram, .8f).toFloat()
        }
    }
    // Leave dark-mode screenshots unchanged in color mode. Local highlights on such a page are probably ink.
    val lightPage = histogramPercentile(global, .55f) >= 125
    if (!lightPage && !grayscale) return

    fun coordinate(index: Int, size: Int, count: Int) =
        (((index + .5f) * count / size) - .5f).coerceIn(0f, (count - 1).toFloat())
    val gridX = FloatArray(width) { coordinate(it, width, columns) }
    for (y in 0 until height) {
        checkCancelled()
        val gridY = coordinate(y, height, rows)
        val top = floor(gridY).toInt()
        val lower = paper[minOf(top + 1, rows - 1)]
        val upper = paper[top]
        val yFraction = gridY - top
        getPixels(scanline, 0, width, 0, y, width, 1)
        for (x in scanline.indices) {
            val pixel = scanline[x]
            val light = documentLuminance(pixel)
            val left = floor(gridX[x]).toInt()
            val right = minOf(left + 1, columns - 1)
            val xFraction = gridX[x] - left
            val topPaper = upper[left] + (upper[right] - upper[left]) * xFraction
            val bottomPaper = lower[left] + (lower[right] - lower[left]) * xFraction
            val background = maxOf(112f, topPaper + (bottomPaper - topPaper) * yFraction)
            // Stronger lift for pixels near the page tone. Deep ink remains dark, preserving stroke edges.
            val nearPaper = ((light / background - .40f) / .60f).coerceIn(0f, 1f)
            val delta = if (lightPage) (minOf(65f, (246f - background).coerceAtLeast(0f)) *
                nearPaper * nearPaper).roundToInt() else 0
            val alpha = Color.alpha(pixel)
            if (grayscale) {
                val gray = (light + delta).coerceIn(0, 255)
                scanline[x] = Color.argb(alpha, gray, gray, gray)
            } else if (delta > 0) {
                scanline[x] = Color.argb(alpha, (Color.red(pixel) + delta).coerceAtMost(255),
                    (Color.green(pixel) + delta).coerceAtMost(255), (Color.blue(pixel) + delta).coerceAtMost(255))
            }
        }
        setPixels(scanline, 0, width, 0, y, width, 1)
    }
}
