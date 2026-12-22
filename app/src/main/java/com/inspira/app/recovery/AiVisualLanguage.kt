package com.inspira.app.recovery

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal enum class AiTone(val ink: Color, val wash: Color) {
    Blue(HubPalette.Accent, HubPalette.Soft),
    Violet(Color(0xFF6246A0), Color(0xFFF0EBFA)),
    Teal(Color(0xFF17685F), Color(0xFFE7F4EF)),
    Amber(Color(0xFF805413), Color(0xFFF9F1E2)),
}

internal fun aiToolTone(icon: String): AiTone = when (icon) {
    "scan", "document", "text", "copy" -> AiTone.Teal
    "play", "image", "compare", "video" -> AiTone.Violet
    "folder", "link", "tag", "search" -> AiTone.Amber
    else -> AiTone.Blue
}

@Composable
internal fun AiToolMark(icon: String, tone: AiTone = aiToolTone(icon), size: Dp = 36.dp) {
    Box(Modifier.size(size).background(tone.wash, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
        Glyph(icon, tone.ink, size * .52f)
    }
}

@Composable
internal fun AiActionTile(title: String, icon: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    detail: String? = null, enabled: Boolean = true, selected: Boolean = false,
) {
    Surface(onClick = onClick, enabled = enabled, shape = RoundedCornerShape(HubDimensions.CardRadius),
        color = if (selected) HubPalette.Selected else HubPalette.Surface,
        modifier = modifier.heightIn(min = HubDimensions.TouchTarget)) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AiToolMark(icon, size = 32.dp)
            Column(Modifier.weight(1f)) {
                Text(title, style = HubType.Navigation, color = if (enabled) HubPalette.Ink else HubPalette.Muted)
                if (detail != null) Text(detail, style = HubType.Metadata, color = HubPalette.Muted)
            }
        }
    }
}

@Composable
internal fun AiMediaThumb(file: java.io.File?, icon: String, size: Dp = 46.dp, video: java.io.File? = null) {
    if (file == null && video == null) AiToolMark(icon, size = size)
    else LocalPicture(file, "", Modifier.size(size).clip(RoundedCornerShape(9.dp)), target = 120,
        videoFile = video, preferVideoFrame = video != null && file == null)
}

@Composable
internal fun AiSourceCard(title: String, detail: String?, icon: String, file: java.io.File?, video: java.io.File? = null,
    modifier: Modifier = Modifier, remove: (() -> Unit)? = null, enabled: Boolean = true,
) {
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), color = HubPalette.Soft) {
        Row(Modifier.padding(start = 8.dp, end = if (remove == null) 8.dp else 0.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AiMediaThumb(file, icon, 40.dp, video)
            Column(Modifier.weight(1f)) {
                Text(title, style = HubType.CardTitle, color = HubPalette.Ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (detail != null) Text(detail, style = HubType.Metadata, color = HubPalette.Muted)
            }
            if (remove != null) HubIcon("close", "Удалить вложение", remove, enabled = enabled, glyphSize = 15.dp)
        }
    }
}
