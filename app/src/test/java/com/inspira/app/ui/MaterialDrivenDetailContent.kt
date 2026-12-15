package com.inspira.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.inspira.app.domain.MaterialKind
import com.inspira.app.domain.SavedMaterial

private enum class MaterialDrivenMetadataIcon {
    TOPIC,
    INSTAGRAM,
    IMAGE,
    VIDEO,
}

/**
 * Product-driven Phase-1 detail for deterministic materials that are not the
 * protected workspace canonical fixture.
 *
 * This intentionally stays small: it proves the real selected-material flow
 * without creating a second design system or changing the canonical workspace
 * surface used by visual acceptance.
 */
@Composable
fun MaterialDrivenDetailContent(
    material: SavedMaterial,
    onOpenMaterial: (SavedMaterial) -> Unit,
) {
    val context = LocalContext.current
    val mediaBinding = remember(material.id.value, context) {
        val lookup: (String) -> Int = { resourceName ->
            context.resources.getIdentifier(resourceName, "drawable", context.packageName)
        }
        val saved = CanonicalMediaBinder.resolve(
            CanonicalMediaSurface.SAVED,
            material.id.value,
            lookup,
        )
        if (saved.exactResourceAvailable) {
            saved
        } else {
            CanonicalMediaBinder.resolve(
                CanonicalMediaSurface.HOME,
                material.id.value,
                lookup,
            )
        }
    }
    val format = if (material.kind == MaterialKind.VIDEO) "Видео" else "Фото"
    val formatIcon = if (material.kind == MaterialKind.VIDEO) {
        MaterialDrivenMetadataIcon.VIDEO
    } else {
        MaterialDrivenMetadataIcon.IMAGE
    }
    val topic = material.tags.firstOrNull()?.value
        ?.removePrefix("#")
        ?.replaceFirstChar { char -> if (char.isLowerCase()) char.titlecase() else char.toString() }
        ?: "Без темы"

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 14.dp, end = 12.dp, top = 10.dp, bottom = 12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ProductBackGlyph(modifier = Modifier.size(20.dp))
            Spacer(Modifier.size(13.dp))
            Text(
                text = "Детали публикации",
                color = InspiraColors.TextPrimary,
                fontSize = InspiraType.ScreenTitle,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            ProductBookmarkGlyph(
                modifier = Modifier.size(18.dp),
                filled = true,
            )
            Spacer(Modifier.size(14.dp))
            OverflowCanvasGlyph(modifier = Modifier.size(22.dp))
        }

        Spacer(Modifier.height(8.dp))
        CanonicalMediaFrame(
            material = material,
            binding = mediaBinding,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(9.dp)),
        )

        Spacer(Modifier.height(10.dp))
        Text(
            text = material.title,
            color = InspiraColors.TextPrimary,
            fontSize = 20.sp,
            lineHeight = 23.sp,
            fontWeight = FontWeight.Bold,
        )

        Spacer(Modifier.height(7.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            DetailMetadataCell(MaterialDrivenMetadataIcon.TOPIC, "Тема:", topic, Modifier.weight(1f))
            DetailMetadataCell(MaterialDrivenMetadataIcon.INSTAGRAM, "Источник:", "Instagram", Modifier.weight(1f))
            DetailMetadataCell(formatIcon, "Формат:", format, Modifier.weight(1f))
        }

        Spacer(Modifier.height(7.dp))
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            material.tags.forEach { tag ->
                Text(
                    text = tag.value,
                    color = InspiraColors.TextSecondary,
                    fontSize = 10.5.sp,
                    modifier = Modifier
                        .background(Color(0xFFF1F4FC), RoundedCornerShape(12.dp))
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                )
            }
        }

        material.authorComment?.let { comment ->
            Spacer(Modifier.height(8.dp))
            MaterialDrivenAuthorComment(comment)
        }

        MaterialDrivenRelatedSection(
            material = material,
            onOpenMaterial = onOpenMaterial,
        )
    }
}

@Composable
private fun MaterialDrivenAuthorComment(comment: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFFF0F3FF), RoundedCornerShape(10.dp))
            .padding(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        AuthorCommentCanvasGlyph(modifier = Modifier.size(18.dp))
        Column(Modifier.padding(start = 9.dp).weight(1f)) {
            Text(
                text = "Комментарий автора",
                color = InspiraColors.TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = comment,
                color = InspiraColors.TextSecondary,
                fontSize = 11.5.sp,
                lineHeight = 14.sp,
            )
        }
        ChevronRightCanvasGlyph(
            color = InspiraColors.TextSecondary,
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
private fun DetailMetadataCell(
    icon: MaterialDrivenMetadataIcon,
    label: String,
    value: String,
    modifier: Modifier,
) {
    Row(
        modifier = modifier
            .height(40.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(Color.White)
            .border(0.6.dp, InspiraColors.Border, RoundedCornerShape(9.dp))
            .padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when (icon) {
            MaterialDrivenMetadataIcon.TOPIC -> TopicDotCanvasGlyph(
                color = InspiraColors.Accent,
                modifier = Modifier.size(19.dp),
            )
            MaterialDrivenMetadataIcon.INSTAGRAM -> InstagramCameraCanvasGlyph(
                color = Color(0xFFE73570),
                modifier = Modifier.size(19.dp),
            )
            MaterialDrivenMetadataIcon.IMAGE -> GenericImageCanvasGlyph(
                color = InspiraColors.Accent,
                modifier = Modifier.size(19.dp),
            )
            MaterialDrivenMetadataIcon.VIDEO -> MediaTypeCanvasGlyph(
                kind = MaterialKind.VIDEO,
                color = InspiraColors.Accent,
                modifier = Modifier.size(19.dp),
            )
        }
        Column(Modifier.padding(start = 8.dp)) {
            Text(
                text = label,
                color = InspiraColors.TextSecondary,
                fontSize = 9.5.sp,
            )
            Text(
                text = value,
                color = InspiraColors.TextPrimary,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
}
