package com.inspira.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.inspira.app.domain.SavedMaterial

/**
 * Reference-faithful media renderer prepared for exact Home/Saved derivatives.
 *
 * Geometry comes only from [CanonicalMediaBinding.aspectRatio]. When an exact
 * drawable eventually passes the byte/SHA-256/Git-blob integrity gate it is
 * rendered losslessly into a box with the same ratio; until then the existing
 * deterministic fallback color remains visible. Synthetic badge pixels are
 * drawn only when the binding says the canonical drawable does not own them.
 *
 * The workspace frames on Home and Saved additionally expose geometry-neutral
 * semantics tags. The locked media-slice rectangles prove visible photographic
 * pixels, but Issue #27 holds that they do not yet prove the full tagged Box
 * layout bounds while card-border ownership is unresolved. These tags therefore
 * remain diagnostic hooks until independent layout-box evidence or a real
 * runtime UI tree establishes coordinate ownership; they add no padding, sizing
 * or placement of their own.
 */
@Composable
fun CanonicalMediaFrame(
    material: SavedMaterial,
    binding: CanonicalMediaBinding,
    modifier: Modifier = Modifier,
) {
    val mediaEvidenceModifier = when (binding.resourceName) {
        "home_workspace" -> Modifier.testTag("home-media-workspace")
        "saved_workspace" -> Modifier.testTag("saved-media-workspace")
        else -> Modifier
    }

    Box(
        modifier = modifier
            .then(mediaEvidenceModifier)
            .fillMaxWidth()
            .canonicalMediaGeometry(binding)
            .background(canonicalMediaFallbackColor(material.id.value)),
        contentAlignment = Alignment.TopEnd,
    ) {
        binding.drawableResId?.let { drawableResId ->
            Image(
                painter = painterResource(drawableResId),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.FillBounds,
            )
        }

        if (binding.drawSyntheticMediaTypeBadge) {
            Box(
                modifier = Modifier
                    .padding(6.dp)
                    .size(22.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(0xA8555860)),
                contentAlignment = Alignment.Center,
            ) {
                MediaTypeCanvasGlyph(
                    kind = material.kind,
                    modifier = Modifier.size(10.dp),
                )
            }
        }
    }
}

internal fun canonicalMediaFallbackColor(materialId: String): Color =
    when (materialId) {
        "workspace" -> Color(0xFFD8D4C9)
        "good-design" -> Color(0xFFECE5DA)
        "morning", "morning-coffee" -> Color(0xFFAC8A58)
        "mountains" -> Color(0xFF91B3C3)
        "sketches" -> Color(0xFFC9BDAA)
        "pasta" -> Color(0xFFD78D55)
        else -> Color(0xFFE7E9E8)
    }
