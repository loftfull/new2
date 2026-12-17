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
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal data class MediaSliderColors(
    val active: Color = HubPalette.Accent,
    val track: Color = HubPalette.Border,
    val thumb: Color = HubPalette.Surface,
)

internal fun playbackSpeedLabel(speed: Float): String = "${speed.toString().removeSuffix(".0")}×"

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
    colors: MediaSliderColors = MediaSliderColors(),
    playbackScrubber: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    val dragging by interaction.collectIsDraggedAsState()
    val pressed by interaction.collectIsPressedAsState()
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val range = valueRange.endInclusive - valueRange.start
    fun fraction(current: Float) = ((current - valueRange.start) / range).coerceIn(0f, 1f).let { if (rtl) 1f - it else it }
    val neutralFraction = fraction(neutral)
    val active = if (enabled) colors.active else colors.track
    val handle = if (playbackScrubber) 26.dp else 14.dp
    val trackWidth = if (playbackScrubber) 5.dp else 3.dp
    Slider(value = value, onValueChange = onValueChange, modifier = modifier.heightIn(min = if (playbackScrubber) 56.dp else 48.dp),
        enabled = enabled, valueRange = valueRange, onValueChangeFinished = onValueChangeFinished,
        interactionSource = interaction,
        thumb = {
            Box(Modifier.size(handle), contentAlignment = Alignment.Center) {
                if (playbackScrubber && (dragging || pressed)) {
                    Box(Modifier.size(handle).background(active.copy(alpha = .17f), CircleShape))
                }
                val diameter = if (playbackScrubber) 20.dp else if (dragging || pressed) 14.dp else 10.dp
                Box(Modifier.size(diameter).background(colors.thumb, CircleShape)
                    .border(if (playbackScrubber) 3.dp else 2.dp, active, CircleShape))
            }
        },
        track = { state ->
            Canvas(Modifier.fillMaxWidth().height(12.dp)) {
                val y = center.y
                val pivot = size.width * neutralFraction
                val knob = size.width * fraction(state.value)
                drawLine(colors.track, Offset(0f, y), Offset(size.width, y), trackWidth.toPx(), StrokeCap.Round)
                if (pivot != knob) drawLine(active, Offset(pivot, y), Offset(knob, y), trackWidth.toPx(), StrokeCap.Round)
                if (neutralFraction in .01f.. .99f) {
                    drawLine(HubPalette.Muted, Offset(pivot, y - 3.dp.toPx()), Offset(pivot, y + 3.dp.toPx()), 1.dp.toPx())
                }
            }
        },
    )
}

@Composable
internal fun VideoAction(
    icon: String?,
    label: String,
    tint: Color,
    accent: Color,
    active: Boolean = false,
    primary: Boolean = false,
    enabled: Boolean = true,
    value: String? = null,
    tag: String? = null,
    seekSeconds: Int? = null,
    onClick: () -> Unit,
) {
    val color = (if (active || primary) accent else tint).let { if (enabled) it else it.copy(alpha = .42f) }
    Box(Modifier
        .then(if (tag != null) Modifier.testTag(tag) else Modifier)
        .widthIn(min = 48.dp).heightIn(min = 48.dp)
        .clip(CircleShape)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .semantics {
            contentDescription = label
            if (value != null) stateDescription = value
            if (active) selected = true
        }, contentAlignment = Alignment.Center) {
        Box(Modifier.widthIn(min = if (primary) 40.dp else 32.dp).height(34.dp)
            .background(if (active || primary) accent.copy(alpha = .15f) else Color.Transparent, CircleShape)
            .padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
            if (icon != null) {
                Glyph(icon, color, if (primary) 25.dp else 22.dp)
                if (seekSeconds != null) Text(seekSeconds.toString(), Modifier.align(Alignment.BottomCenter),
                    color = color, fontSize = 10.sp, lineHeight = 12.sp, fontWeight = FontWeight.SemiBold)
            }
            else if (value != null) Text(value, color = color, style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

@Composable
internal fun VideoChoice(label: String, active: Boolean, tint: Color, accent: Color,
    swatch: Color? = null, onClick: () -> Unit) {
    Row(Modifier.heightIn(min = 48.dp).clip(CircleShape)
        .clickable(role = Role.Button, onClick = onClick)
        .semantics { selected = active }
        .padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.background(if (active) accent.copy(alpha = .17f) else tint.copy(alpha = .07f), CircleShape)
            .padding(horizontal = 10.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (swatch != null) Box(Modifier.size(12.dp).background(swatch, CircleShape)
                .border(1.dp, tint.copy(alpha = .45f), CircleShape))
            Text(label, fontSize = 12.sp, color = if (active) accent else tint, maxLines = 1)
        }
    }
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
    val shape = RoundedCornerShape(10.dp)
    Box(modifier.size(HubDimensions.TouchTarget).testTag("video-screen-mode").clip(shape)
        .clickable(role = Role.Button, onClick = onClick)
        .semantics { contentDescription = if (expanded) "Вернуть обычный вид" else "Развернуть видео" },
        contentAlignment = Alignment.Center) {
        Box(Modifier.size(34.dp).background(HubPalette.Surface.copy(alpha = .96f), shape),
            contentAlignment = Alignment.Center) {
            Glyph(if (expanded) "fullscreen-exit" else "fullscreen", HubPalette.Accent, 21.dp)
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
