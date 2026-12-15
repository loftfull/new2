package com.inspira.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** Production and Roborazzi ACTUAL entry point with explicit reference typography applied. */
@Composable
fun InspiraRoot(modifier: Modifier = Modifier) {
    Box(modifier = modifier) {
        InspiraTypographyScope {
            InspiraApp()
        }
    }
}
