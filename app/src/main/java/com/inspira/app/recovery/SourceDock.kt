package com.inspira.app.recovery

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import kotlinx.coroutines.delay

internal class SourceDockState {
    var expanded by mutableStateOf(false)
        private set
    var managing by mutableStateOf(false)
    var bounds = Rect.Zero

    fun toggle() {
        if (expanded) close() else expanded = true
    }

    fun close() {
        expanded = false
        managing = false
    }
}

internal fun Modifier.dismissSourceDockOutside(state: SourceDockState): Modifier {
    var origin = Offset.Zero
    return onGloballyPositioned { origin = it.positionInRoot() }
        .pointerInput(state) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                if (!state.expanded || state.bounds.contains(origin + down.position)) return@awaitEachGesture
                var tap = true
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val pointer = event.changes.firstOrNull { it.id == down.id } ?: break
                    tap = tap && (pointer.position - down.position).getDistance() <= viewConfiguration.touchSlop
                    if (!pointer.pressed && tap) state.close()
                } while (event.changes.any { it.pressed })
            }
        }
}

@Composable
internal fun SourceDock(
    sources: List<CatalogSource>,
    selected: String?,
    mode: SourceDisplayMode,
    shape: SourceIconShape,
    pinned: List<String>,
    onPinned: (List<String>) -> Unit,
    onSource: (String) -> Unit,
    onAppearance: () -> Unit,
    modifier: Modifier = Modifier,
    state: SourceDockState = remember { SourceDockState() },
) {
    val items = remember(sources, pinned, selected) { orbitDockSources(sources, pinned, selected) }
    val activeIndex = items.indexOfFirst { it.key == selected }
    val rail = rememberLazyListState()
    val haptic = LocalHapticFeedback.current
    val fontScale = LocalDensity.current.fontScale
    var viewportWidth by remember { mutableIntStateOf(0) }
    LaunchedEffect(activeIndex, selected, mode, viewportWidth, fontScale) {
        if (activeIndex >= 0 && viewportWidth > 0) {
            val layout = rail.layoutInfo
            val active = layout.visibleItemsInfo.firstOrNull { it.index == activeIndex }
            if (active == null || active.offset < layout.viewportStartOffset ||
                active.offset + active.size > layout.viewportEndOffset) rail.animateScrollToItem(activeIndex)
        }
    }
    fun choose(source: String) {
        haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
        state.close()
        onSource(source)
    }
    val dockShape = RoundedCornerShape(24.dp)
    Column(modifier.fillMaxWidth().padding(vertical = 1.dp).testTag("catalog-source-dock")
        .onGloballyPositioned { state.bounds = it.boundsInRoot() }) {
        BoxWithConstraints(Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(dockShape).background(HubPalette.Surface)
            .border(1.dp, HubPalette.Soft, dockShape).testTag("catalog-source-surface")) {
            val slotWidth = ((maxWidth - HubDimensions.TouchTarget - 4.dp) / defaultCatalogPins.size)
                .coerceIn(HubDimensions.TouchTarget, 72.dp)
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                LazyRow(Modifier.weight(1f).onSizeChanged { viewportWidth = it.width }
                    .selectableGroup().testTag("catalog-source-rail"),
                    state = rail, contentPadding = PaddingValues(start = 4.dp)) {
                    items(items, key = CatalogSource::key) { source ->
                        val target = if (mode == SourceDisplayMode.ICONS) Modifier.width(slotWidth) else Modifier
                        DockSource(source, source.key == selected, mode, shape, target.animateItem()) { choose(source.key) }
                    }
                }
                Box(Modifier.size(HubDimensions.TouchTarget).clip(RoundedCornerShape(16.dp))
                    .clickable(role = Role.Button, onClick = state::toggle)
                    .semantics {
                        contentDescription = if (state.expanded) "Свернуть источники" else "Дополнительные источники"
                        stateDescription = if (state.expanded) "Развёрнуто" else "Свёрнуто"
                    }.testTag("catalog-source-more"), contentAlignment = Alignment.Center) {
                    AnimatedContent(state.expanded, transitionSpec = {
                        fadeIn(tween(150)) togetherWith fadeOut(tween(120))
                    }, label = "Source expansion action") { open ->
                        Glyph(if (open) "up" else "more", HubPalette.Ink, 20.dp)
                    }
                }
            }
        }
        AnimatedVisibility(state.expanded,
            enter = expandVertically(tween(200)) + fadeIn(tween(180)),
            exit = shrinkVertically(tween(200)) + fadeOut(tween(150)),
        ) {
            Box(Modifier.padding(top = 4.dp)) {
                SourceExpansionPanel(sources, pinned, selected, shape, state.managing,
                    onManage = { state.managing = it }, onSelect = ::choose, onPinned = onPinned,
                    onAppearance = { state.close(); onAppearance() })
            }
        }
    }
}

@Composable
private fun DockSource(
    source: CatalogSource, active: Boolean, mode: SourceDisplayMode, shape: SourceIconShape,
    modifier: Modifier, onClick: () -> Unit,
) {
    val key = source.key
    val label = catalogSourceLabel(key)
    var tooltip by remember { mutableStateOf(false) }
    val gap = with(LocalDensity.current) { 6.dp.roundToPx() }
    val popupPosition = remember(gap) {
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: androidx.compose.ui.unit.IntRect,
                windowSize: androidx.compose.ui.unit.IntSize,
                layoutDirection: androidx.compose.ui.unit.LayoutDirection,
                popupContentSize: androidx.compose.ui.unit.IntSize,
            ): androidx.compose.ui.unit.IntOffset =
                sourceTooltipPosition(anchorBounds, windowSize, popupContentSize, gap)
        }
    }
    LaunchedEffect(tooltip) {
        if (tooltip) {
            delay(2200)
            tooltip = false
        }
    }
    Box(modifier.sizeIn(minWidth = HubDimensions.TouchTarget, minHeight = HubDimensions.TouchTarget, maxWidth = 164.dp)
        .clip(RoundedCornerShape(16.dp))
        .combinedClickable(role = Role.Tab, onClick = onClick,
            onLongClickLabel = "Показать название источника", onLongClick = { tooltip = true })
        .semantics {
            selected = active
            contentDescription = label
            stateDescription = "В профиле: ${materialCount(source.count)}"
        }.testTag("catalog-source-$key"),
        contentAlignment = Alignment.Center) {
        Row(Modifier.padding(horizontal = if (mode == SourceDisplayMode.ICONS) 0.dp else 6.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            if (mode != SourceDisplayMode.NAMES) OrbitSourceBadge(key, active, shape, Modifier.size(38.dp))
            if (mode != SourceDisplayMode.ICONS) {
                Text(label, Modifier.then(if (active && mode == SourceDisplayMode.NAMES)
                    Modifier.background(HubPalette.Selected, RoundedCornerShape(12.dp)).padding(horizontal = 8.dp, vertical = 4.dp)
                else Modifier),
                    style = HubType.Metadata, color = if (active) HubPalette.Accent else HubPalette.Ink,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (tooltip) Popup(popupPosition, onDismissRequest = { tooltip = false }) {
            Surface(shape = RoundedCornerShape(8.dp), color = HubPalette.Ink,
                modifier = Modifier.testTag("source-tooltip-$key")) {
                Text(label, Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                    color = HubPalette.Surface, style = HubType.Metadata)
            }
        }
    }
}
