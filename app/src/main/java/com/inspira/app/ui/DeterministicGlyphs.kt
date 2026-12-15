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
import com.inspira.app.domain.MaterialKind

enum class SavedFilterGlyphKind {
    PHOTO,
    VIDEO,
    CAROUSEL,
    COMMENT;

    companion object {
        fun fromLabel(label: String): SavedFilterGlyphKind = when (label) {
            "Фото" -> PHOTO
            "Видео" -> VIDEO
            "Карусели" -> CAROUSEL
            "С комментариями" -> COMMENT
            else -> COMMENT
        }
    }
}

enum class MediaBadgeGlyphKind {
    IMAGE,
    VIDEO;

    companion object {
        fun fromMaterialKind(kind: MaterialKind): MediaBadgeGlyphKind = when (kind) {
            MaterialKind.VIDEO -> VIDEO
            else -> IMAGE
        }
    }
}

@Composable
fun SavedFilterCanvasGlyph(
    label: String,
    color: Color = InspiraColors.TextPrimary,
    modifier: Modifier = Modifier,
) {
    val kind = SavedFilterGlyphKind.fromLabel(label)
    Canvas(modifier) {
        val stroke = 1.25.dp.toPx()
        when (kind) {
            SavedFilterGlyphKind.PHOTO -> {
                drawRoundRect(
                    color = color,
                    topLeft = Offset(size.width * .10f, size.height * .13f),
                    size = Size(size.width * .80f, size.height * .74f),
                    cornerRadius = CornerRadius(size.minDimension * .12f),
                    style = Stroke(stroke),
                )
                drawCircle(
                    color = color,
                    radius = size.minDimension * .075f,
                    center = Offset(size.width * .66f, size.height * .34f),
                )
                val mountain = Path().apply {
                    moveTo(size.width * .18f, size.height * .72f)
                    lineTo(size.width * .41f, size.height * .49f)
                    lineTo(size.width * .55f, size.height * .62f)
                    lineTo(size.width * .68f, size.height * .51f)
                    lineTo(size.width * .84f, size.height * .72f)
                }
                drawPath(mountain, color = color, style = Stroke(stroke))
            }

            SavedFilterGlyphKind.VIDEO -> {
                val triangle = Path().apply {
                    moveTo(size.width * .31f, size.height * .20f)
                    lineTo(size.width * .78f, size.height * .50f)
                    lineTo(size.width * .31f, size.height * .80f)
                    close()
                }
                drawPath(triangle, color = color)
            }

            SavedFilterGlyphKind.CAROUSEL -> {
                repeat(3) { index ->
                    val x = size.width * (.12f + index * .21f)
                    drawRoundRect(
                        color = color,
                        topLeft = Offset(x, size.height * .18f),
                        size = Size(size.width * .39f, size.height * .64f),
                        cornerRadius = CornerRadius(size.minDimension * .08f),
                        style = Stroke(stroke),
                    )
                }
            }

            SavedFilterGlyphKind.COMMENT -> {
                drawCircle(
                    color = color,
                    radius = size.minDimension * .34f,
                    center = Offset(size.width * .46f, size.height * .45f),
                    style = Stroke(stroke),
                )
                drawLine(
                    color = color,
                    start = Offset(size.width * .61f, size.height * .69f),
                    end = Offset(size.width * .77f, size.height * .84f),
                    strokeWidth = stroke,
                )
            }
        }
    }
}

@Composable
fun MediaTypeCanvasGlyph(
    kind: MaterialKind,
    color: Color = Color.White,
    modifier: Modifier = Modifier,
) {
    val resolved = MediaBadgeGlyphKind.fromMaterialKind(kind)
    Canvas(modifier) {
        val stroke = 1.2.dp.toPx()
        when (resolved) {
            MediaBadgeGlyphKind.VIDEO -> {
                val triangle = Path().apply {
                    moveTo(size.width * .30f, size.height * .18f)
                    lineTo(size.width * .80f, size.height * .50f)
                    lineTo(size.width * .30f, size.height * .82f)
                    close()
                }
                drawPath(triangle, color = color)
            }

            MediaBadgeGlyphKind.IMAGE -> {
                drawRoundRect(
                    color = color,
                    topLeft = Offset(size.width * .08f, size.height * .10f),
                    size = Size(size.width * .84f, size.height * .80f),
                    cornerRadius = CornerRadius(size.minDimension * .10f),
                    style = Stroke(stroke),
                )
                val mountain = Path().apply {
                    moveTo(size.width * .17f, size.height * .75f)
                    lineTo(size.width * .40f, size.height * .49f)
                    lineTo(size.width * .55f, size.height * .63f)
                    lineTo(size.width * .70f, size.height * .47f)
                    lineTo(size.width * .84f, size.height * .75f)
                }
                drawPath(mountain, color = color, style = Stroke(stroke))
                drawCircle(color, radius = size.minDimension * .065f, center = Offset(size.width * .69f, size.height * .30f))
            }
        }
    }
}

@Composable
fun InstagramCameraCanvasGlyph(
    color: Color = Color.White,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        val stroke = 1.65.dp.toPx()
        val side = size.minDimension * .72f
        val left = (size.width - side) / 2f
        val top = (size.height - side) / 2f
        drawRoundRect(
            color = color,
            topLeft = Offset(left, top),
            size = Size(side, side),
            cornerRadius = CornerRadius(side * .25f),
            style = Stroke(stroke),
        )
        drawCircle(
            color = color,
            radius = side * .20f,
            center = Offset(size.width / 2f, size.height / 2f),
            style = Stroke(stroke),
        )
        drawCircle(
            color = color,
            radius = side * .055f,
            center = Offset(left + side * .76f, top + side * .24f),
        )
    }
}

@Composable
fun CloseCanvasGlyph(
    color: Color = InspiraColors.TextSecondary,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        val stroke = 1.35.dp.toPx()
        drawLine(color, Offset(size.width * .24f, size.height * .24f), Offset(size.width * .76f, size.height * .76f), strokeWidth = stroke)
        drawLine(color, Offset(size.width * .76f, size.height * .24f), Offset(size.width * .24f, size.height * .76f), strokeWidth = stroke)
    }
}

@Composable
fun ChevronDownCanvasGlyph(
    color: Color = InspiraColors.TextPrimary,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        val stroke = 1.2.dp.toPx()
        drawLine(color, Offset(size.width * .20f, size.height * .36f), Offset(size.width * .50f, size.height * .66f), strokeWidth = stroke)
        drawLine(color, Offset(size.width * .50f, size.height * .66f), Offset(size.width * .80f, size.height * .36f), strokeWidth = stroke)
    }
}

@Composable
fun SavedHeartCanvasGlyph(
    color: Color = InspiraColors.Teal,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        val path = Path().apply {
            moveTo(size.width * .50f, size.height * .84f)
            cubicTo(size.width * .43f, size.height * .77f, size.width * .12f, size.height * .58f, size.width * .12f, size.height * .34f)
            cubicTo(size.width * .12f, size.height * .16f, size.width * .27f, size.height * .10f, size.width * .40f, size.height * .17f)
            cubicTo(size.width * .45f, size.height * .20f, size.width * .48f, size.height * .24f, size.width * .50f, size.height * .28f)
            cubicTo(size.width * .52f, size.height * .24f, size.width * .55f, size.height * .20f, size.width * .60f, size.height * .17f)
            cubicTo(size.width * .73f, size.height * .10f, size.width * .88f, size.height * .16f, size.width * .88f, size.height * .34f)
            cubicTo(size.width * .88f, size.height * .58f, size.width * .57f, size.height * .77f, size.width * .50f, size.height * .84f)
            close()
        }
        drawPath(path, color = color)
    }
}

@Composable
fun OverflowCanvasGlyph(
    color: Color = InspiraColors.TextPrimary,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        val r = size.minDimension * .075f
        listOf(.25f, .50f, .75f).forEach { y ->
            drawCircle(color = color, radius = r, center = Offset(size.width * .50f, size.height * y))
        }
    }
}

@Composable
fun AuthorCommentCanvasGlyph(
    color: Color = InspiraColors.TextSecondary,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        val stroke = 1.05.dp.toPx()
        drawCircle(
            color = color,
            radius = size.minDimension * .34f,
            center = Offset(size.width * .46f, size.height * .45f),
            style = Stroke(stroke),
        )
        drawCircle(color = color, radius = size.minDimension * .07f, center = Offset(size.width * .46f, size.height * .45f))
    }
}
