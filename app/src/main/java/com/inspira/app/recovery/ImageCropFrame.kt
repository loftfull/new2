package com.inspira.app.recovery

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.asComposeColorFilter
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt

private val fullFrame = Rect(0f, 0f, 1f, 1f)

internal fun ImageEdit.displayFrame(): Rect {
    val x = if (mirror) right to 1f - left else left to 1f - right
    val y = top to 1f - bottom
    return when (turns) {
        1 -> Rect(1f - y.second, x.first, 1f - y.first, x.second)
        2 -> Rect(1f - x.second, 1f - y.second, 1f - x.first, 1f - y.first)
        3 -> Rect(y.first, 1f - x.second, y.second, 1f - x.first)
        else -> Rect(x.first, y.first, x.second, y.second)
    }
}

internal fun ImageEdit.withDisplayFrame(frame: Rect): ImageEdit {
    val source = when (turns) {
        1 -> Rect(frame.top, 1f - frame.right, frame.bottom, 1f - frame.left)
        2 -> Rect(1f - frame.right, 1f - frame.bottom, 1f - frame.left, 1f - frame.top)
        3 -> Rect(1f - frame.bottom, frame.left, 1f - frame.top, frame.right)
        else -> frame
    }
    return copy(left = if (mirror) 1f - source.right else source.left, top = source.top,
        right = if (mirror) source.left else 1f - source.right, bottom = 1f - source.bottom)
}

internal fun ImageEdit.cropToRatio(ratio: Float, width: Int, height: Int): ImageEdit {
    val imageRatio = if (turns % 2 == 0) width.toFloat() / height else height.toFloat() / width
    val target = ratio / imageRatio
    val w = minOf(1f, target)
    val h = minOf(1f, 1f / target)
    return withDisplayFrame(Rect((1f - w) / 2f, (1f - h) / 2f, (1f + w) / 2f, (1f + h) / 2f))
}

private fun photoBounds(canvas: Size, image: IntSize, sideways: Boolean): Rect {
    val w = if (sideways) image.height else image.width
    val h = if (sideways) image.width else image.height
    val scale = minOf(canvas.width / w, canvas.height / h)
    val width = w * scale
    val height = h * scale
    return Rect(Offset((canvas.width - width) / 2f, (canvas.height - height) / 2f), Size(width, height))
}

private fun Rect.toCanvas(bounds: Rect) = Rect(bounds.left + left * bounds.width, bounds.top + top * bounds.height,
    bounds.left + right * bounds.width, bounds.top + bottom * bounds.height)

private data class FrameHandle(val x: Int, val y: Int) {
    fun drag(frame: Rect, dx: Float, dy: Float): Rect {
        if (x == 0 && y == 0) return frame.translate(
            dx.coerceIn(-frame.left, 1f - frame.right), dy.coerceIn(-frame.top, 1f - frame.bottom),
        )
        val minWidth = .08f
        val minHeight = .08f
        return Rect(
            if (x < 0) (frame.left + dx).coerceIn(0f, (frame.right - minWidth).coerceAtLeast(0f)) else frame.left,
            if (y < 0) (frame.top + dy).coerceIn(0f, (frame.bottom - minHeight).coerceAtLeast(0f)) else frame.top,
            if (x > 0) (frame.right + dx).coerceIn((frame.left + minWidth).coerceAtMost(1f), 1f) else frame.right,
            if (y > 0) (frame.bottom + dy).coerceIn((frame.top + minHeight).coerceAtMost(1f), 1f) else frame.bottom,
        )
    }
}

private fun Rect.handleAt(point: Offset, touch: Float): FrameHandle? {
    if (!inflate(touch).contains(point)) return null
    fun edge(value: Float, start: Float, end: Float): Int {
        val first = abs(value - start)
        val last = abs(value - end)
        return when {
            minOf(first, last) > touch -> 0
            first < last -> -1
            else -> 1
        }
    }
    return FrameHandle(edge(point.x, left, right), edge(point.y, top, bottom))
}

@Composable internal fun ImageCropFrame(
    source: Bitmap,
    edit: ImageEdit,
    enabled: Boolean,
    adjustedPhoto: Bitmap? = null,
    onChangeFinished: () -> Unit = {},
    onChange: (ImageEdit) -> Unit,
) {
    val image = remember(source, adjustedPhoto) { (adjustedPhoto ?: source).asImageBitmap() }
    val imageSize = IntSize(image.width, image.height)
    val current by rememberUpdatedState(edit)
    val change by rememberUpdatedState(onChange)
    val finish by rememberUpdatedState(onChangeFinished)
    val sideways = edit.turns % 2 == 1
    val adjustments = edit.adjustmentsOnly()
    val colors = remember(adjustments, adjustedPhoto) {
        if (adjustedPhoto == null) edit.colorFilter()?.asComposeColorFilter() else null
    }
    Canvas(Modifier.fillMaxSize().testTag("photo-crop-frame").semantics {
        contentDescription = if (enabled) "Рамка обрезки" else "Предпросмотр изображения"
        val frame = edit.displayFrame()
        stateDescription = "Ширина ${(frame.width * 100).roundToInt()}%, высота ${(frame.height * 100).roundToInt()}%"
        if (enabled) customActions = buildList {
            for ((label, handle) in listOf(
                "слева" to FrameHandle(-1, 0), "справа" to FrameHandle(1, 0),
                "сверху" to FrameHandle(0, -1), "снизу" to FrameHandle(0, 1),
            )) {
                for ((name, direction) in listOf("Обрезать" to 1, "Расширить" to -1)) {
                    add(CustomAccessibilityAction("$name $label") {
                        change(current.withDisplayFrame(handle.drag(current.displayFrame(),
                            -.05f * handle.x * direction, -.05f * handle.y * direction)))
                        finish()
                        true
                    })
                }
            }
            add(CustomAccessibilityAction("Выбрать всё изображение") {
                change(current.withDisplayFrame(fullFrame)); finish(); true
            })
        }
    }.pointerInput(source, sideways, enabled) {
        if (!enabled) return@pointerInput
        var handle: FrameHandle? = null
        var frame = current.displayFrame()
        detectDragGestures(onDragStart = { point ->
            frame = current.displayFrame()
            val bounds = photoBounds(Size(size.width.toFloat(), size.height.toFloat()), imageSize, sideways)
            handle = frame.toCanvas(bounds).handleAt(point, 26.dp.toPx())
        }, onDragEnd = { if (handle != null) finish() }, onDragCancel = { if (handle != null) finish() }) { event, amount ->
            handle?.let {
                val bounds = photoBounds(Size(size.width.toFloat(), size.height.toFloat()), imageSize, sideways)
                frame = it.drag(frame, amount.x / bounds.width, amount.y / bounds.height)
                change(current.withDisplayFrame(frame))
                event.consume()
            }
        }
    }) {
        val bounds = photoBounds(size, imageSize, sideways)
        val w = if (sideways) bounds.height else bounds.width
        val h = if (sideways) bounds.width else bounds.height
        rotate(edit.turns * 90f) {
            scale(if (edit.mirror) -1f else 1f, 1f) {
                drawImage(image, dstOffset = IntOffset((center.x - w / 2).roundToInt(), (center.y - h / 2).roundToInt()),
                    dstSize = IntSize(w.roundToInt().coerceAtLeast(1), h.roundToInt().coerceAtLeast(1)),
                    colorFilter = colors)
            }
        }
        if (!enabled && edit.displayFrame() == fullFrame) return@Canvas
        val frame = edit.displayFrame().toCanvas(bounds)
        val shade = Color.Black.copy(alpha = .55f)
        for (area in listOf(
            Rect(bounds.left, bounds.top, bounds.right, frame.top),
            Rect(bounds.left, frame.bottom, bounds.right, bounds.bottom),
            Rect(bounds.left, frame.top, frame.left, frame.bottom),
            Rect(frame.right, frame.top, bounds.right, frame.bottom),
        )) drawRect(shade, area.topLeft, area.size)
        drawRect(Color.Black.copy(alpha = .65f), frame.topLeft, frame.size, style = Stroke(3.dp.toPx()))
        drawRect(Color.White, frame.topLeft, frame.size, style = Stroke(1.dp.toPx()))
        if (enabled) {
            for (position in listOf(1f / 3, 2f / 3)) {
                val x = frame.left + frame.width * position
                val y = frame.top + frame.height * position
                val grid = Color.White.copy(alpha = .55f)
                drawLine(grid, Offset(x, frame.top), Offset(x, frame.bottom), 1.dp.toPx())
                drawLine(grid, Offset(frame.left, y), Offset(frame.right, y), 1.dp.toPx())
            }
            for (point in listOf(frame.topLeft, frame.topRight, frame.bottomLeft, frame.bottomRight)) {
                drawCircle(Color.Black.copy(alpha = .65f), 5.dp.toPx(), point)
                drawCircle(Color.White, 4.dp.toPx(), point)
            }
        }
    }
}
