package com.inspira.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/** Deterministic bookmark geometry shared by Search posts and Material Detail. */
@Composable
internal fun ProductBookmarkGlyph(
    modifier: Modifier = Modifier,
    color: Color = InspiraColors.TextPrimary,
    filled: Boolean = false,
) {
    Canvas(modifier) {
        val path = Path().apply {
            moveTo(size.width * .23f, size.height * .08f)
            lineTo(size.width * .77f, size.height * .08f)
            lineTo(size.width * .77f, size.height * .92f)
            lineTo(size.width * .50f, size.height * .72f)
            lineTo(size.width * .23f, size.height * .92f)
            close()
        }
        val resolvedColor = if (filled) InspiraColors.Accent else color
        drawPath(
            path = path,
            color = resolvedColor,
            style = if (filled) Fill else Stroke(1.4.dp.toPx()),
        )
    }
}
