package com.inspira.app.recovery

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import kotlin.math.abs
import kotlin.math.roundToInt

/** A low-resolution connected region stored as normalized horizontal runs. */
internal class LocalPhotoSelection(private val path: Path) {
    fun draw(canvas: Canvas, width: Float, height: Float, paint: Paint) {
        val layer = canvas.save()
        canvas.scale(width, height)
        canvas.drawPath(path, paint)
        canvas.restoreToCount(layer)
    }
}

internal fun selectConnectedPhotoColors(photo: Bitmap, point: ErasePoint): LocalPhotoSelection? {
    val scale = minOf(1f, 384f / maxOf(photo.width, photo.height))
    val width = (photo.width * scale).roundToInt().coerceAtLeast(1)
    val height = (photo.height * scale).roundToInt().coerceAtLeast(1)
    val area = width * height
    val colors = IntArray(area)
    val resized = Bitmap.createScaledBitmap(photo, width, height, true)
    try {
        resized.getPixels(colors, 0, width, 0, 0, width, height)
    } finally {
        if (resized !== photo) resized.recycle()
    }

    val startX = (point.x * width).toInt().coerceIn(0, width - 1)
    val startY = (point.y * height).toInt().coerceIn(0, height - 1)
    val start = startY * width + startX
    val seed = colors[start]
    if (Color.alpha(seed) < 32) return null

    val visited = ByteArray(area)
    val pending = IntArray(area)
    var size = 0
    var next = 0
    fun accept(index: Int) {
        if (visited[index].toInt() != 0) return
        visited[index] = 1
        if (similarPhotoColor(seed, colors[index])) {
            visited[index] = 2
            pending[size++] = index
        }
    }

    accept(start)
    while (next < size) {
        if (size * 5 >= area * 4) return null
        val index = pending[next++]
        val column = index % width
        if (column > 0) accept(index - 1)
        if (column + 1 < width) accept(index + 1)
        if (index >= width) accept(index - width)
        if (index + width < area) accept(index + width)
    }
    if (size < maxOf(4, area / 4096)) return null

    return LocalPhotoSelection(Path().apply {
        for (y in 0 until height) {
            var x = 0
            while (x < width) {
                if (visited[y * width + x].toInt() != 2) {
                    x++
                    continue
                }
                val left = x++
                while (x < width && visited[y * width + x].toInt() == 2) x++
                addRect(left.toFloat() / width, y.toFloat() / height,
                    x.toFloat() / width, (y + 1f) / height, Path.Direction.CW)
            }
        }
    })
}

private fun similarPhotoColor(seed: Int, color: Int): Boolean {
    if (abs(Color.alpha(seed) - Color.alpha(color)) > 48 || Color.alpha(color) < 32) return false
    val red = Color.red(seed) - Color.red(color)
    val green = Color.green(seed) - Color.green(color)
    val blue = Color.blue(seed) - Color.blue(color)
    return 2 * red * red + 4 * green * green + 3 * blue * blue <= 9 * 36 * 36
}
