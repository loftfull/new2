package com.inspira.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp

/** Deterministic 20dp back glyph copied from the accepted Phase-1 reference. */
@Composable
internal fun ProductBackGlyph(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val color = InspiraColors.TextPrimary
        val stroke = 1.7.dp.toPx()
        drawLine(
            color = color,
            start = Offset(size.width * .78f, size.height * .18f),
            end = Offset(size.width * .28f, size.height * .50f),
            strokeWidth = stroke,
        )
        drawLine(
            color = color,
            start = Offset(size.width * .28f, size.height * .50f),
            end = Offset(size.width * .78f, size.height * .82f),
            strokeWidth = stroke,
        )
    }
}
