package com.inspira.app.recovery

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
internal fun DocumentFrameEditor(
    source: Bitmap,
    frame: DocumentFrame,
    enabled: Boolean,
    onChangeFinished: () -> Unit,
    onChange: (DocumentFrame) -> Unit,
) {
    val image = remember(source) { source.asImageBitmap() }
    val current by rememberUpdatedState(frame)
    val finish by rememberUpdatedState(onChangeFinished)
    val change by rememberUpdatedState(onChange)
    fun bounds(canvas: Size): Rect {
        val scale = minOf(canvas.width / image.width, canvas.height / image.height)
        val scaled = Size(image.width * scale, image.height * scale)
        return Rect(Offset((canvas.width - scaled.width) / 2, (canvas.height - scaled.height) / 2), scaled)
    }
    fun DocumentPoint.toCanvas(rect: Rect) = Offset(rect.left + x * rect.width, rect.top + y * rect.height)
    Canvas(Modifier.fillMaxSize().testTag("document-perspective-frame").semantics {
        contentDescription = "Углы документа"
        if (enabled) customActions = buildList {
            listOf("Верхний левый угол", "Верхний правый угол", "Нижний правый угол", "Нижний левый угол")
                .forEachIndexed { index, corner ->
                    listOf("влево" to Offset(-.04f, 0f), "вправо" to Offset(.04f, 0f),
                        "вверх" to Offset(0f, -.04f), "вниз" to Offset(0f, .04f)).forEach { (direction, delta) ->
                        add(CustomAccessibilityAction("$corner $direction") {
                            val point = current.corners[index]
                            val next = current.move(index, point.x + delta.x, point.y + delta.y)
                            if (next == current) false else { change(next); finish(); true }
                        })
                    }
                }
            add(CustomAccessibilityAction("Выбрать всё изображение") { change(DocumentFrame.Full); finish(); true })
        }
    }.pointerInput(image, enabled) {
        if (!enabled) return@pointerInput
        var activeCorner: Int? = null
        var dragFrame = current
        var dragPoint = DocumentPoint(0f, 0f)
        detectDragGestures(onDragStart = { touch ->
            val rect = bounds(Size(size.width.toFloat(), size.height.toFloat()))
            dragFrame = current
            val points = dragFrame.corners
            activeCorner = (if (rect.width > 0 && rect.height > 0) points.indices.minByOrNull {
                (touch - points[it].toCanvas(rect)).getDistanceSquared()
            } else null)?.takeIf { (touch - points[it].toCanvas(rect)).getDistance() <= 26.dp.toPx() }
            activeCorner?.let { dragPoint = points[it] }
        }, onDragEnd = {
            if (activeCorner != null) finish()
            activeCorner = null
        }, onDragCancel = {
            if (activeCorner != null) finish()
            activeCorner = null
        }) { event, amount ->
            activeCorner?.let { index ->
                val rect = bounds(Size(size.width.toFloat(), size.height.toFloat()))
                dragPoint = DocumentPoint((dragPoint.x + amount.x / rect.width).coerceIn(0f, 1f),
                    (dragPoint.y + amount.y / rect.height).coerceIn(0f, 1f))
                dragFrame = dragFrame.move(index, dragPoint.x, dragPoint.y)
                change(dragFrame)
                event.consume()
            }
        }
    }) {
        val rect = bounds(size)
        drawImage(image, dstOffset = IntOffset(rect.left.roundToInt(), rect.top.roundToInt()),
            dstSize = IntSize(rect.width.roundToInt().coerceAtLeast(1), rect.height.roundToInt().coerceAtLeast(1)))
        val corners = frame.corners.map { it.toCanvas(rect) }
        fun Path.addFrame() {
            moveTo(corners.first().x, corners.first().y)
            corners.drop(1).forEach { lineTo(it.x, it.y) }
            close()
        }
        val shade = Path().apply {
            fillType = PathFillType.EvenOdd
            addRect(rect)
            addFrame()
        }
        drawPath(shade, Color.Black.copy(alpha = .53f))
        val border = Path().apply { addFrame() }
        drawPath(border, Color.Black.copy(alpha = .68f), style = Stroke(width = 3.dp.toPx()))
        drawPath(border, Color.White, style = Stroke(width = 1.dp.toPx()))
        for (position in listOf(1f / 3, 2f / 3)) {
            fun at(start: Offset, end: Offset) = start + (end - start) * position
            val rule = Color.White.copy(alpha = .58f)
            drawLine(rule, at(corners[0], corners[1]), at(corners[3], corners[2]), 1.dp.toPx())
            drawLine(rule, at(corners[0], corners[3]), at(corners[1], corners[2]), 1.dp.toPx())
        }
        if (enabled) for (point in corners) {
            drawCircle(Color.Black.copy(alpha = .65f), 7.dp.toPx(), point)
            drawCircle(Color.White, 5.dp.toPx(), point)
        }
    }
}

@Composable
internal fun DocumentCorrectionOptions(edit: ImageEdit, enabled: Boolean, onChange: (ImageEdit) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).testTag("document-correction-options"),
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        DocumentStyle.entries.forEach { style ->
            CompactChip(style.label, edit.documentStyle == style) {
                if (enabled) onChange(edit.copy(documentStyle = style))
            }
        }
    }
}
