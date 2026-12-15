package com.inspira.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.inspira.app.data.TagLibraryIndex
import com.inspira.app.domain.SavedMaterial

/** Canonical Tags footer structure backed only by real local #дизайн materials. */
@Composable
internal fun TagsDesignPreview(
    onOpenAllDesign: () -> Unit,
    onOpenMaterial: (SavedMaterial) -> Unit,
) {
    val materials = remember { TagLibraryIndex.materialsFor("#дизайн").take(3) }

    Row {
        Text(
            text = "По тегу #дизайн",
            color = InspiraColors.TextPrimary,
            fontSize = InspiraType.SectionTitle,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = "Все по тегу  →",
            color = InspiraColors.TextSecondary,
            fontSize = 11.5.sp,
            modifier = Modifier
                .clickable(onClick = onOpenAllDesign)
                .semantics { contentDescription = "Все по тегу #дизайн" },
        )
    }
    Spacer(Modifier.height(7.dp))
    Row(
        modifier = Modifier
            .width(358.dp)
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        materials.forEach { material ->
            TagsDesignPreviewCard(
                material = material,
                onOpen = { onOpenMaterial(material) },
            )
        }
    }
}

@Composable
private fun TagsDesignPreviewCard(
    material: SavedMaterial,
    onOpen: () -> Unit,
) {
    val context = LocalContext.current
    val binding = remember(material.id.value, context) {
        val lookup: (String) -> Int = { name ->
            context.resources.getIdentifier(name, "drawable", context.packageName)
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

    Column(
        modifier = Modifier
            .semantics { contentDescription = "Открыть preview: ${material.title}" }
            .clickable(onClick = onOpen)
            .width(116.dp)
            .clip(RoundedCornerShape(7.dp))
            .background(androidx.compose.ui.graphics.Color.White)
            .border(0.5.dp, InspiraColors.Border, RoundedCornerShape(7.dp)),
    ) {
        CanonicalMediaFrame(
            material = material,
            binding = binding,
            modifier = Modifier.height(95.5f.dp),
        )
        Column(Modifier.padding(6.dp)) {
            Text(
                text = material.title,
                color = InspiraColors.TextPrimary,
                fontSize = 10.5.sp,
                lineHeight = 12.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                material.tags.take(3).forEach { tag ->
                    Text(
                        text = tag.value,
                        color = InspiraColors.TextSecondary,
                        fontSize = 8.5.sp,
                        maxLines = 1,
                        modifier = Modifier
                            .background(InspiraColors.TagSurface, RoundedCornerShape(8.dp))
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.semantics {
                        contentDescription = "Preview сохранено: ${material.title}"
                    },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SavedHeartCanvasGlyph(modifier = Modifier.size(9.dp))
                    Spacer(Modifier.size(3.dp))
                    Text(
                        text = "Сохранено",
                        color = InspiraColors.Teal,
                        fontSize = 9.sp,
                    )
                }
                Spacer(Modifier.weight(1f))
                OverflowCanvasGlyph(
                    modifier = Modifier
                        .size(9.dp)
                        .semantics { contentDescription = "Preview меню: ${material.title}" },
                )
            }
        }
    }
}
