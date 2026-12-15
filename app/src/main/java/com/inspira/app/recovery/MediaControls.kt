package com.inspira.app.recovery

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MediaSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    enabled: Boolean,
    onValueChangeFinished: () -> Unit,
    modifier: Modifier = Modifier,
    neutral: Float = valueRange.start,
) {
    val interaction = remember { MutableInteractionSource() }
    val dragging by interaction.collectIsDraggedAsState()
    val pressed by interaction.collectIsPressedAsState()
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val range = valueRange.endInclusive - valueRange.start
    fun fraction(current: Float) = ((current - valueRange.start) / range).coerceIn(0f, 1f).let { if (rtl) 1f - it else it }
    val neutralFraction = fraction(neutral)
    val active = if (enabled) HubPalette.Accent else HubPalette.Muted.copy(alpha = .55f)
    Slider(value = value, onValueChange = onValueChange, modifier = modifier.heightIn(min = 48.dp),
        enabled = enabled, valueRange = valueRange, onValueChangeFinished = onValueChangeFinished,
        interactionSource = interaction,
        thumb = {
            Box(Modifier.size(14.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.size(if (dragging || pressed) 14.dp else 10.dp)
                    .background(HubPalette.Surface, CircleShape).border(2.dp, active, CircleShape))
            }
        },
        track = { state ->
            Canvas(Modifier.fillMaxWidth().height(12.dp)) {
                val y = center.y
                val pivot = size.width * neutralFraction
                val knob = size.width * fraction(state.value)
                drawLine(HubPalette.Border, Offset(0f, y), Offset(size.width, y), 3.dp.toPx(), StrokeCap.Round)
                if (pivot != knob) drawLine(active, Offset(pivot, y), Offset(knob, y), 3.dp.toPx(), StrokeCap.Round)
                if (neutralFraction in .01f.. .99f) {
                    drawLine(HubPalette.Muted, Offset(pivot, y - 3.dp.toPx()), Offset(pivot, y + 3.dp.toPx()), 1.dp.toPx())
                }
            }
        },
    )
}

@Composable
internal fun MediaControlIcon(
    glyph: String,
    label: String,
    onClick: () -> Unit,
    selected: Boolean = false,
    enabled: Boolean = true,
    accessibilityState: String? = null,
    caption: String? = null,
) {
    val tint = when {
        !enabled -> HubPalette.Muted.copy(alpha = .55f)
        selected -> HubPalette.Accent
        else -> HubPalette.Ink
    }
    val playback = glyph == "play" || glyph == "pause"
    Column(Modifier.widthIn(min = 48.dp).heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .semantics {
            if (caption == null || caption != label) contentDescription = label
            if (accessibilityState != null) stateDescription = accessibilityState
        }.padding(horizontal = if (caption == null) 4.dp else 7.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Box(Modifier.size(if (playback) 26.dp else 34.dp)
            .background(if (selected) HubPalette.Soft else androidx.compose.ui.graphics.Color.Transparent,
                RoundedCornerShape(if (playback) 8.dp else 10.dp)), contentAlignment = Alignment.Center) {
            Glyph(glyph, tint, if (playback) 14.dp else 18.dp)
        }
        if (caption != null) Text(caption, color = tint, fontSize = 11.sp, lineHeight = 14.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium)
    }
}

@Composable
internal fun BoxScope.CompactVideoBadge(reel: Boolean, duration: String?) {
    MediaCornerBadge("video", if (reel) "Reels" else "Видео", duration,
        duration?.let { "Продолжительность: $it" },
        Modifier.align(Alignment.BottomEnd).padding(5.dp), compact = true)
}

@Composable
internal fun VideoModeButton(expanded: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val label = if (expanded) "Вернуть обычный вид" else "Развернуть видео"
    Box(modifier.size(48.dp).testTag("video-screen-mode").clip(CircleShape)
        .clickable(role = Role.Button, onClick = onClick)
        .semantics { contentDescription = label },
        contentAlignment = Alignment.Center) {
        Box(Modifier.size(30.dp).background(Color(0xB31B2432), CircleShape),
            contentAlignment = Alignment.Center) {
            Glyph(if (expanded) "fullscreen-exit" else "fullscreen", Color.White, 19.dp)
        }
    }
}

@Composable
internal fun VideoCoverPlay(onClick: () -> Unit) {
    Box(
        Modifier.size(56.dp).testTag("media-play-mark").clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "Запустить видео" },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(44.dp).background(Color(0xD01B2432), CircleShape),
            contentAlignment = Alignment.Center) {
            Glyph("play", Color.White, 20.dp)
        }
    }
}
