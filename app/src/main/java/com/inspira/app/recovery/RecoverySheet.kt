@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.inspira.app.recovery

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Composable
internal fun RecoverySheet(
    onDismiss: () -> Unit,
    busy: Boolean = false,
    allowPartial: Boolean = false,
    containerColor: Color = HubPalette.Surface,
    sheetMaxWidth: Dp = BottomSheetDefaults.SheetMaxWidth,
    nestedPage: Any? = null,
    scrimColor: Color = Color.Black.copy(alpha = .36f),
    content: @Composable ColumnScope.() -> Unit,
) {
    val locked = rememberUpdatedState(busy)
    val state = rememberModalBottomSheetState(
        skipPartiallyExpanded = !allowPartial,
        confirmValueChange = { it != SheetValue.Hidden || !locked.value },
    )
    LaunchedEffect(nestedPage) {
        if (nestedPage != null && state.currentValue == SheetValue.Hidden && state.hasExpandedState) state.show()
    }
    ModalBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        sheetState = state,
        sheetMaxWidth = sheetMaxWidth,
        sheetGesturesEnabled = !busy,
        properties = ModalBottomSheetProperties(
            shouldDismissOnBackPress = !busy,
            shouldDismissOnClickOutside = !busy,
        ),
        containerColor = containerColor,
        contentColor = HubPalette.Ink,
        shape = RoundedCornerShape(topStart = HubDimensions.SheetRadius, topEnd = HubDimensions.SheetRadius),
        scrimColor = scrimColor,
        dragHandle = { RecoverySheetHandle(busy) },
        content = content,
    )
}

@Composable
internal fun KnowledgeBottomSheet(
    onDismiss: () -> Unit,
    busy: Boolean,
    page: Any,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    RecoverySheet(onDismiss, busy, containerColor = HubPalette.Background,
        sheetMaxWidth = 640.dp, nestedPage = page) {
        Column(
            Modifier.fillMaxWidth().imePadding().then(modifier).padding(horizontal = HubDimensions.PagePadding),
            content = content,
        )
    }
}

@Composable
private fun RecoverySheetHandle(busy: Boolean) {
    Box(Modifier.fillMaxWidth().height(16.dp), contentAlignment = Alignment.Center) {
        if (!busy) {
            Box(
                Modifier.size(32.dp, 4.dp)
                    .background(HubPalette.Muted.copy(alpha = .55f), RoundedCornerShape(2.dp)),
            )
        }
    }
}

@Composable
internal fun RecoverySheetHeader(title: String, closeLabel: String, onClose: () -> Unit, busy: Boolean = false) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        RecoverySheetTitle(title, Modifier.weight(1f))
        HubIcon("close", closeLabel, onClose, enabled = !busy)
    }
}

@Composable
internal fun RecoverySheetTitle(title: String, modifier: Modifier = Modifier) {
    Text(
        text = title,
        modifier = modifier.semantics { heading() },
        color = HubPalette.Ink,
        style = HubType.SheetTitle,
    )
}
