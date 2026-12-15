package com.inspira.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.inspira.app.data.RelatedMaterialIndex
import com.inspira.app.domain.SavedMaterial

@Composable
internal fun MaterialDrivenRelatedSection(
    material: SavedMaterial,
    onOpenMaterial: (SavedMaterial) -> Unit,
) {
    val related = remember(material.id.value) { RelatedMaterialIndex.forMaterial(material) }
    if (related.isEmpty()) return

    Spacer(Modifier.height(14.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = "Связанные материалы",
            color = InspiraColors.TextPrimary,
            fontSize = InspiraType.SectionTitle,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f),
        )
    }
    Spacer(Modifier.height(6.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        related.forEach { relatedMaterial ->
            MaterialDrivenRelatedCard(
                material = relatedMaterial,
                onOpen = { onOpenMaterial(relatedMaterial) },
                modifier = Modifier.weight(1f),
            )
        }
    }
    Spacer(Modifier.height(4.dp))
}

@Composable
private fun MaterialDrivenRelatedCard(
    material: SavedMaterial,
    onOpen: () -> Unit,
    modifier: Modifier,
) {
    val context = LocalContext.current
    val binding = remember(material.id.value, context) {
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
    val shape = RoundedCornerShape(7.dp)

    Column(
        modifier = modifier
            .semantics { contentDescription = "Связанный материал: ${material.title}" }
            .clickable(onClick = onOpen)
            .clip(shape)
            .background(Color.White)
            .border(0.5.dp, InspiraColors.Border, shape),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(58.dp)
                .clip(
                    RoundedCornerShape(
                        topStart = 7.dp,
                        topEnd = 7.dp,
                        bottomEnd = 0.dp,
                        bottomStart = 0.dp,
                    ),
                ),
        ) {
            CanonicalMediaFrame(
                material = material,
                binding = binding,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Column(Modifier.padding(7.dp)) {
            Text(
                text = material.title,
                color = InspiraColors.TextPrimary,
                fontSize = 10.5.sp,
                lineHeight = 12.sp,
                maxLines = 2,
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
                            .background(Color(0xFFF1F4FC), RoundedCornerShape(8.dp))
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                SavedHeartCanvasGlyph(modifier = Modifier.size(9.dp))
                Spacer(Modifier.size(3.dp))
                Text(
                    text = "Сохранено",
                    color = InspiraColors.Teal,
                    fontSize = 9.sp,
                )
                Spacer(Modifier.weight(1f))
                OverflowCanvasGlyph(modifier = Modifier.size(9.dp))
            }
        }
    }
}
