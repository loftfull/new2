package com.inspira.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** Deterministic 30dp topic glyph copied from the accepted Search reference. */
@Composable
internal fun ProductTopicGlyph(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        drawCircle(
            color = InspiraColors.Accent,
            radius = size.minDimension * .42f,
        )
    }
}
