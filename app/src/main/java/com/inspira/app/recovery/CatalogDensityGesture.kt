package com.inspira.app.recovery

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.math.abs

internal enum class CatalogDensity(val columns: Int, val feed: Boolean) {
    Feed(1, true), TwoColumns(2, false), ThreeColumns(3, false);

    fun step(denser: Boolean): CatalogDensity = entries[(ordinal + if (denser) 1 else -1)
        .coerceIn(0, entries.lastIndex)]
}

internal fun Modifier.catalogDensityGesture(
    enabled: Boolean,
    isOnMaterial: (Offset) -> Boolean,
    onStep: (denser: Boolean) -> Unit,
): Modifier = if (!enabled) this else pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = true, pass = PointerEventPass.Initial)
        if (!isOnMaterial(down.position)) return@awaitEachGesture
        val slop = viewConfiguration.touchSlop
        var zoom = 1f
        var initialRadius = 0f
        var denser: Boolean? = null
        var paired = false
        var pinchEnded = false
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val pointing = event.changes.filter { it.pressed }
            if (!paired) {
                if (event.changes.any { it.isConsumed } || pointing.isEmpty() || pointing.size > 2) break
                if ((event.changes.firstOrNull { it.id == down.id }?.position?.minus(down.position)
                        ?: Offset.Zero).getDistance() > slop) break
                if (pointing.size != 2) continue
                if (pointing.any { !isOnMaterial(it.position) }) break
                initialRadius = (pointing[0].position - pointing[1].position).getDistance() / 2f
                paired = true
            }
            // Once two fingers are on the catalog, keep drag and press recognizers from stealing the pinch.
            if (pointing.size > 2) denser = null
            if (pointing.size != 2) pinchEnded = true
            if (!pinchEnded && denser == null) {
                zoom *= event.calculateZoom()
                val spanMovement = abs(1f - zoom) * initialRadius
                if ((zoom <= .80f || zoom >= 1.25f) && spanMovement > slop) {
                    denser = zoom < 1f
                }
            }
            event.changes.forEach { it.consume() }
            if (pointing.isEmpty()) {
                denser?.let(onStep)
                break
            }
        }
    }
}
