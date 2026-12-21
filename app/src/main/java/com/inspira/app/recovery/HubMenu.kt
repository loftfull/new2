package com.inspira.app.recovery

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp

@Composable
internal fun HubMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = HubPalette.Surface,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!expanded) return
    val density = LocalDensity.current
    val windowHeight = LocalWindowInfo.current.containerSize.height
    val systemTop = WindowInsets.safeDrawing.getTop(density)
    val systemBottom = maxOf(WindowInsets.safeDrawing.getBottom(density), WindowInsets.ime.getBottom(density))
    val freeHeight = with(density) { (windowHeight - systemTop - systemBottom).toDp() }
    val maxHeight = (freeHeight - 96.dp).coerceIn(HubDimensions.TouchTarget, 420.dp)
    DropdownMenu(expanded, onDismissRequest,
        modifier = modifier.widthIn(max = 320.dp).heightIn(max = maxHeight),
        containerColor = containerColor.copy(alpha = 1f),
        shape = RoundedCornerShape(HubDimensions.CardRadius),
        tonalElevation = 0.dp, shadowElevation = 6.dp,
        border = BorderStroke(1.dp, HubPalette.Border),
    ) {
        CompositionLocalProvider(LocalDensity provides density) { content() }
    }
}

@Composable
internal fun HubMenuAction(
    label: String,
    enabled: Boolean = true,
    destructive: Boolean = false,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = { Text(label, style = HubType.Body) },
        onClick = onClick, enabled = enabled,
        colors = MenuDefaults.itemColors(
            textColor = if (destructive) HubPalette.Danger else HubPalette.Ink,
            disabledTextColor = HubPalette.Muted,
        ),
    )
}
