package com.inspira.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/** Exact 18dp search glyph geometry used by the accepted canonical Search reference. */
@Composable
fun ProductSearchQueryGlyph(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = 1.5.dp.toPx()
        drawCircle(
            color = InspiraColors.TextPrimary,
            radius = size.minDimension * .31f,
            center = Offset(size.width * .40f, size.height * .40f),
            style = Stroke(stroke),
        )
        drawLine(
            color = InspiraColors.TextPrimary,
            start = Offset(size.width * .62f, size.height * .62f),
            end = Offset(size.width * .88f, size.height * .88f),
            strokeWidth = stroke,
        )
    }
}
