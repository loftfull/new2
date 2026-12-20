package com.inspira.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/**
 * Source-level migration inventory for the remaining font-dependent icon
 * stand-ins in Tags/Search/Material Detail. The mapping records which stable
 * Canvas primitive owns each legacy glyph while the measured shells are wired
 * incrementally without changing their geometry or copy.
 */
object LegacyPhase1GlyphContract {
    val replacements: Map<String, String> = linkedMapOf(
        "×" to "CloseCanvasGlyph",
        "⌄" to "ChevronDownCanvasGlyph",
        "≡+" to "ListAddCanvasGlyph",
        "⋮" to "OverflowCanvasGlyph",
        "●" to "TopicDotCanvasGlyph",
        "◎" to "InstagramCameraCanvasGlyph",
        "▣" to "GenericImageCanvasGlyph",
        "◉" to "AuthorCommentCanvasGlyph",
        "›" to "ChevronRightCanvasGlyph",
        "▧" to "OcrCanvasGlyph",
        "▤" to "NoteCanvasGlyph",
        "◇" to "TopicMoveCanvasGlyph",
        "⌯" to "ShareCanvasGlyph",
        "♥" to "SavedHeartCanvasGlyph",
        "◷" to "HistoryCanvasGlyph",
    )

    fun replacementFor(glyph: String): String? = replacements[glyph]
}

@Composable
fun ChevronRightCanvasGlyph(
    color: Color = InspiraColors.TextPrimary,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        val stroke = 1.35.dp.toPx()
        drawLine(
            color,
            Offset(size.width * .34f, size.height * .20f),
            Offset(size.width * .66f, size.height * .50f),
            strokeWidth = stroke,
        )
        drawLine(
            color,
            Offset(size.width * .66f, size.height * .50f),
            Offset(size.width * .34f, size.height * .80f),
            strokeWidth = stroke,
        )
    }
}

@Composable
fun ListAddCanvasGlyph(
    color: Color = InspiraColors.TextSecondary,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        val stroke = 1.15.dp.toPx()
        listOf(.26f, .50f, .74f).forEach { y ->
            drawLine(
                color,
                Offset(size.width * .08f, size.height * y),
                Offset(size.width * .60f, size.height * y),
                strokeWidth = stroke,
            )
        }
        drawLine(
            color,
            Offset(size.width * .79f, size.height * .42f),
            Offset(size.width * .79f, size.height * .78f),
            strokeWidth = stroke,
        )
        drawLine(
            color,
            Offset(size.width * .61f, size.height * .60f),
            Offset(size.width * .97f, size.height * .60f),
            strokeWidth = stroke,
        )
    }
}

@Composable
fun TopicDotCanvasGlyph(
    color: Color = InspiraColors.Accent,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        drawCircle(
            color = color,
            radius = size.minDimension * .28f,
            center = Offset(size.width * .50f, size.height * .50f),
        )
    }
}

@Composable
fun GenericImageCanvasGlyph(
    color: Color = Color.White,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        val stroke = 1.15.dp.toPx()
        drawRoundRect(
            color = color,
            topLeft = Offset(size.width * .08f, size.height * .10f),
            size = Size(size.width * .84f, size.height * .80f),
            cornerRadius = CornerRadius(size.minDimension * .10f),
            style = Stroke(stroke),
        )
        val mountain = Path().apply {
            moveTo(size.width * .16f, size.height * .75f)
            lineTo(size.width * .39f, size.height * .49f)
            lineTo(size.width * .54f, size.height * .63f)
            lineTo(size.width * .69f, size.height * .47f)
            lineTo(size.width * .84f, size.height * .75f)
        }
        drawPath(mountain, color = color, style = Stroke(stroke))
        drawCircle(
            color = color,
            radius = size.minDimension * .06f,
            center = Offset(size.width * .69f, size.height * .30f),
        )
    }
}

@Composable
fun OcrCanvasGlyph(
    color: Color = InspiraColors.Accent,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        val stroke = 1.25.dp.toPx()
        val x0 = size.width * .16f
        val x1 = size.width * .84f
        val y0 = size.height * .14f
        val y1 = size.height * .86f
        val arm = size.minDimension * .18f

        drawLine(color, Offset(x0, y0 + arm), Offset(x0, y0), strokeWidth = stroke)
        drawLine(color, Offset(x0, y0), Offset(x0 + arm, y0), strokeWidth = stroke)
        drawLine(color, Offset(x1 - arm, y0), Offset(x1, y0), strokeWidth = stroke)
        drawLine(color, Offset(x1, y0), Offset(x1, y0 + arm), strokeWidth = stroke)
        drawLine(color, Offset(x0, y1 - arm), Offset(x0, y1), strokeWidth = stroke)
        drawLine(color, Offset(x0, y1), Offset(x0 + arm, y1), strokeWidth = stroke)
        drawLine(color, Offset(x1 - arm, y1), Offset(x1, y1), strokeWidth = stroke)
        drawLine(color, Offset(x1, y1), Offset(x1, y1 - arm), strokeWidth = stroke)

        listOf(.39f, .55f, .71f).forEachIndexed { index, y ->
            val endX = if (index == 1) .69f else .76f
            drawLine(
                color,
                Offset(size.width * .27f, size.height * y),
                Offset(size.width * endX, size.height * y),
                strokeWidth = stroke * .90f,
            )
        }
    }
}

@Composable
fun NoteCanvasGlyph(
    color: Color = InspiraColors.Accent,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        val stroke = 1.2.dp.toPx()
        drawRoundRect(
            color = color,
            topLeft = Offset(size.width * .18f, size.height * .12f),
            size = Size(size.width * .64f, size.height * .76f),
            cornerRadius = CornerRadius(size.minDimension * .08f),
            style = Stroke(stroke),
        )
        listOf(.38f, .52f, .66f).forEach { y ->
            drawLine(
                color,
                Offset(size.width * .31f, size.height * y),
                Offset(size.width * .69f, size.height * y),
                strokeWidth = stroke * .85f,
            )
        }
    }
}

@Composable
fun TopicMoveCanvasGlyph(
    color: Color = InspiraColors.Accent,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        val stroke = 1.15.dp.toPx()
        val tag = Path().apply {
            moveTo(size.width * .14f, size.height * .48f)
            lineTo(size.width * .48f, size.height * .16f)
            lineTo(size.width * .78f, size.height * .18f)
            lineTo(size.width * .80f, size.height * .48f)
            lineTo(size.width * .48f, size.height * .82f)
            close()
        }
        drawPath(tag, color = color, style = Stroke(stroke))
        drawCircle(
            color = color,
            radius = size.minDimension * .055f,
            center = Offset(size.width * .64f, size.height * .33f),
        )
    }
}

@Composable
fun ShareCanvasGlyph(
    color: Color = InspiraColors.Accent,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        val stroke = 1.2.dp.toPx()
        val left = Offset(size.width * .24f, size.height * .54f)
        val topRight = Offset(size.width * .73f, size.height * .27f)
        val bottomRight = Offset(size.width * .73f, size.height * .76f)
        val r = size.minDimension * .10f

        drawLine(color, left, topRight, strokeWidth = stroke)
        drawLine(color, left, bottomRight, strokeWidth = stroke)
        drawCircle(color, radius = r, center = left, style = Stroke(stroke))
        drawCircle(color, radius = r, center = topRight, style = Stroke(stroke))
        drawCircle(color, radius = r, center = bottomRight, style = Stroke(stroke))
    }
}

@Composable
fun HistoryCanvasGlyph(
    color: Color = InspiraColors.TextPrimary,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        val stroke = 1.15.dp.toPx()
        drawCircle(
            color = color,
            radius = size.minDimension * .34f,
            center = Offset(size.width * .52f, size.height * .50f),
            style = Stroke(stroke),
        )
        drawLine(
            color,
            Offset(size.width * .52f, size.height * .50f),
            Offset(size.width * .52f, size.height * .31f),
            strokeWidth = stroke,
        )
        drawLine(
            color,
            Offset(size.width * .52f, size.height * .50f),
            Offset(size.width * .67f, size.height * .59f),
            strokeWidth = stroke,
        )
        val arrow = Path().apply {
            moveTo(size.width * .14f, size.height * .29f)
            lineTo(size.width * .14f, size.height * .53f)
            lineTo(size.width * .34f, size.height * .43f)
            close()
        }
        drawPath(arrow, color = color)
    }
}
