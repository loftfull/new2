package com.inspira.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.inspira.app.domain.SavedMaterial

/**
 * Production navigation wrapper for Material Detail.
 *
 * The protected workspace fixture keeps the exact canonical implementation.
 * Other deterministic Phase-1 materials use the product-driven detail surface.
 * The transparent back target adds interaction without changing the canonical
 * workspace pixels at rest.
 */
@Composable
fun CanonicalMaterialDetailProductionContent(
    material: SavedMaterial,
    onBack: () -> Unit,
) {
    var materialStack by remember(material.id.value) {
        mutableStateOf(listOf(material))
    }
    val displayedMaterial = materialStack.last()

    BackHandler(enabled = materialStack.size > 1) {
        materialStack = materialStack.dropLast(1)
    }

    val handleBack = {
        if (materialStack.size > 1) {
            materialStack = materialStack.dropLast(1)
        } else {
            onBack()
        }
    }

    Box(Modifier.fillMaxSize()) {
        if (displayedMaterial.id.value == "workspace") {
            CanonicalMaterialDetailScreenContent()
        } else {
            MaterialDrivenDetailContent(
                material = displayedMaterial,
                onOpenMaterial = { next ->
                    if (materialStack.none { it.id == next.id }) {
                        materialStack = materialStack + next
                    }
                },
            )
        }
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .size(48.dp)
                .clickable(onClick = handleBack)
                .semantics { contentDescription = "Назад" },
        ) {}
    }
}
