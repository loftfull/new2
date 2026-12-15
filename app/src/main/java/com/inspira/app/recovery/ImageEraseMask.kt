package com.inspira.app.recovery

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlin.math.abs
import kotlin.math.roundToInt

/** Coordinates refer to the EXIF-oriented image, never to padding around a Fit preview. */
internal data class ErasePoint(val x: Float, val y: Float) {
    init { require(x.isFinite() && y.isFinite() && x in 0f..1f && y in 0f..1f) }
}

/** One brush gesture may leave/re-enter the image without connecting across its padding. */
internal data class ImageEraseStroke(val segments: List<List<ErasePoint>>, val radius: Float, val subtract: Boolean = false) {
    init {
        require(radius.isFinite() && radius in .005f.. .15f)
        require(segments.isNotEmpty() && segments.size <= 2048 && segments.all { it.isNotEmpty() })
        require(segments.sumOf { it.size } <= ImageEraseMask.MAX_POINTS)
    }
    val pointCount: Int get() = segments.sumOf { it.size }
}

internal data class ImageEraseMask(val strokes: List<ImageEraseStroke> = emptyList(), val region: LocalPhotoSelection? = null) {
    init { require(strokes.size <= MAX_STROKES && strokes.sumOf { it.pointCount } <= MAX_POINTS) }
    val hasSelection: Boolean get() = region != null || strokes.any { !it.subtract }
    val pointCount: Int get() = strokes.sumOf { it.pointCount }
    fun snapshot() = copy(strokes = strokes.map { stroke -> stroke.copy(segments = stroke.segments.map { it.toList() }) })
    fun undo() = if (strokes.isNotEmpty()) copy(strokes = strokes.dropLast(1)) else copy(region = null)
    companion object { const val MAX_STROKES = 512; const val MAX_POINTS = 20_000 }
}

internal fun erasePhotoBounds(canvasWidth: Float, canvasHeight: Float, imageWidth: Int, imageHeight: Int): Rect {
    if (canvasWidth <= 0f || canvasHeight <= 0f || imageWidth <= 0 || imageHeight <= 0) return Rect.Zero
    val scale = minOf(canvasWidth / imageWidth, canvasHeight / imageHeight)
    val width = imageWidth * scale
    val height = imageHeight * scale
    return Rect((canvasWidth - width) / 2f, (canvasHeight - height) / 2f,
        (canvasWidth + width) / 2f, (canvasHeight + height) / 2f)
}

internal fun erasePointAt(point: Offset, bounds: Rect): ErasePoint? {
    if (bounds.width <= 0f || bounds.height <= 0f || point.x < bounds.left || point.x > bounds.right ||
        point.y < bounds.top || point.y > bounds.bottom) return null
    return ErasePoint(((point.x - bounds.left) / bounds.width).coerceIn(0f, 1f),
        ((point.y - bounds.top) / bounds.height).coerceIn(0f, 1f))
}

/** OpenAI edit masks use transparent pixels for the editable area and opaque pixels elsewhere. */
internal fun renderEraseMask(mask: ImageEraseMask, width: Int, height: Int): Bitmap {
    require(mask.hasSelection) { "Сначала выделите область удаления" }
    require(width > 0 && height > 0 && width.toLong() * height <= 9_500_000)
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    bitmap.eraseColor(Color.WHITE)
    drawEraseSelection(Canvas(bitmap), mask, width.toFloat(), height.toFloat(), null)
    return bitmap
}

/** The preview and upload mask share geometry. White restores an upload area, while Clear restores a preview area. */
internal fun drawEraseSelection(canvas: Canvas, mask: ImageEraseMask, width: Float, height: Float, overlay: Int?) {
    val whiteOrOverlay = overlay ?: Color.WHITE
    val clear = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
    val restoring = PorterDuffXfermode(PorterDuff.Mode.SRC)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = whiteOrOverlay
        style = Paint.Style.FILL
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    fun operation(subtract: Boolean) = if (overlay == null) {
        if (subtract) restoring else clear
    } else {
        if (subtract) clear else restoring
    }
    paint.xfermode = operation(false)
    mask.region?.draw(canvas, width, height, paint)
    mask.strokes.forEach { stroke ->
        val radius = stroke.radius * minOf(width, height)
        paint.strokeWidth = radius * 2f
        paint.xfermode = operation(stroke.subtract)
        stroke.segments.forEach { points ->
            if (points.size == 1) {
                paint.style = Paint.Style.FILL
                canvas.drawCircle(points[0].x * width, points[0].y * height, radius, paint)
            } else {
                paint.style = Paint.Style.STROKE
                val path = Path().apply {
                    moveTo(points.first().x * width, points.first().y * height)
                    for (i in 1 until points.size) lineTo(points[i].x * width, points[i].y * height)
                }
                canvas.drawPath(path, paint)
            }
        }
    }
}

internal fun hasEditableMaskPixels(mask: Bitmap): Boolean {
    val row = IntArray(mask.width)
    for (y in 0 until mask.height) {
        mask.getPixels(row, 0, mask.width, 0, y, mask.width, 1)
        if (row.any { Color.alpha(it) < 128 }) return true
    }
    return false
}

/** Keep the input frame and every opaque-mask pixel, even if the model modifies its whole output. */
internal fun compositeEraseResult(original: Bitmap, generated: Bitmap, mask: Bitmap): Bitmap {
    require(mask.width == original.width && mask.height == original.height)
    val originalRatio = original.width.toDouble() / original.height
    val generatedRatio = generated.width.toDouble() / generated.height
    require(abs(generatedRatio / originalRatio - 1.0) <= .02) {
        "ИИ изменил пропорции изображения. Результат не сохранён; попробуйте уточнить выделение."
    }
    val fitted = if (generated.width == original.width && generated.height == original.height) generated
        else Bitmap.createScaledBitmap(generated, original.width, original.height, true)
    val result = checkNotNull(original.copy(Bitmap.Config.ARGB_8888, true))
    try {
        val base = IntArray(original.width)
        val edit = IntArray(original.width)
        val selection = IntArray(original.width)
        for (y in 0 until original.height) {
            original.getPixels(base, 0, original.width, 0, y, original.width, 1)
            fitted.getPixels(edit, 0, original.width, 0, y, original.width, 1)
            mask.getPixels(selection, 0, original.width, 0, y, original.width, 1)
            for (x in base.indices) {
                val weight = 255 - Color.alpha(selection[x])
                if (weight == 0) continue
                if (weight == 255) { base[x] = edit[x]; continue }
                val sourceAlpha = Color.alpha(base[x]) * (255 - weight)
                val editAlpha = Color.alpha(edit[x]) * weight
                val alpha = sourceAlpha + editAlpha
                fun blend(source: Int, target: Int) = if (alpha == 0) 0 else
                    (source * sourceAlpha + target * editAlpha + alpha / 2) / alpha
                base[x] = Color.argb((alpha + 127) / 255,
                    blend(Color.red(base[x]), Color.red(edit[x])),
                    blend(Color.green(base[x]), Color.green(edit[x])),
                    blend(Color.blue(base[x]), Color.blue(edit[x])))
            }
            result.setPixels(base, 0, original.width, 0, y, original.width, 1)
        }
        return result
    } catch (failure: Throwable) {
        result.recycle(); throw failure
    } finally { if (fitted !== generated) fitted.recycle() }
}

/** Supported square API input with a reversible Fit transform; padding is never editable. */
internal data class SquareEraseInput(
    val image: Bitmap,
    val mask: Bitmap,
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int,
    val sourceWidth: Int,
    val sourceHeight: Int,
) {
    fun recycle() { image.recycle(); mask.recycle() }
}

internal fun prepareSquareEraseInput(original: Bitmap, mask: Bitmap, side: Int = 1024): SquareEraseInput {
    require(mask.width == original.width && mask.height == original.height && side in 8..2048)
    val scale = minOf(side.toFloat() / original.width, side.toFloat() / original.height)
    val width = (original.width * scale).roundToInt().coerceIn(1, side)
    val height = (original.height * scale).roundToInt().coerceIn(1, side)
    val left = (side - width) / 2
    val top = (side - height) / 2
    val target = android.graphics.Rect(left, top, left + width, top + height)
    val image = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
    var selection: Bitmap? = null
    try {
        val canvas = Canvas(image)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawColor(original.getPixel(0, 0))
        // Extend the nearest original edge; no synthetic scenery or destructive crop is introduced.
        if (left > 0) canvas.drawBitmap(original, android.graphics.Rect(0, 0, 1, original.height),
            android.graphics.Rect(0, top, left, top + height), paint)
        if (left + width < side) canvas.drawBitmap(original,
            android.graphics.Rect(original.width - 1, 0, original.width, original.height),
            android.graphics.Rect(left + width, top, side, top + height), paint)
        if (top > 0) canvas.drawBitmap(original, android.graphics.Rect(0, 0, original.width, 1),
            android.graphics.Rect(left, 0, left + width, top), paint)
        if (top + height < side) canvas.drawBitmap(original,
            android.graphics.Rect(0, original.height - 1, original.width, original.height),
            android.graphics.Rect(left, top + height, left + width, side), paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC)
        canvas.drawBitmap(original, null, target, paint)
        val squareMask = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        selection = squareMask
        squareMask.eraseColor(Color.WHITE)
        Canvas(squareMask).drawBitmap(mask, null, target, paint)
        return SquareEraseInput(image, squareMask, left, top, width, height, original.width, original.height)
    } catch (failure: Throwable) {
        image.recycle(); selection?.recycle(); throw failure
    }
}

/** The provider edits a square; remove its padding before restoring the original image frame. */
internal fun restoreSquareEraseResult(generated: Bitmap, input: SquareEraseInput): Bitmap {
    require(abs(generated.width.toDouble() / generated.height - 1.0) <= .02) {
        "ИИ изменил размер кадра. Результат не сохранён; повторите запрос."
    }
    val side = input.image.width
    val square = if (generated.width == side && generated.height == side) generated
        else Bitmap.createScaledBitmap(generated, side, side, true)
    var cropped: Bitmap? = null
    try {
        val crop = Bitmap.createBitmap(square, input.left, input.top, input.width, input.height)
        cropped = crop
        return if (crop.width == input.sourceWidth && crop.height == input.sourceHeight)
            checkNotNull(crop.copy(Bitmap.Config.ARGB_8888, false))
        else Bitmap.createScaledBitmap(crop, input.sourceWidth, input.sourceHeight, true)
    } finally {
        cropped?.takeIf { it !== square && it !== generated }?.recycle()
        if (square !== generated) square.recycle()
    }
}
