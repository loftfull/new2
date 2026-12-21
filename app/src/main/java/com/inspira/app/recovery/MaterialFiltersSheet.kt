@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.inspira.app.recovery

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate

private enum class FilterPanel(val label: String, val icon: String) {
    Format("Формат", "play"),
    Period("Период", "calendar"),
    Tags("Теги", "tag"),
    Notes("Заметки", "edit"),
    Sort("Порядок", "sort"),
}

private const val FilterTransitionMillis = 180
private const val AllMaterials = "Все материалы"
private val FilterTabLabelStyle = HubType.Navigation.copy(fontSize = 11.sp)

@Composable
internal fun MaterialFiltersSheet(
    draft: MaterialFilters,
    evaluation: FilterEvaluation?,
    aliases: TagAliases,
    onChange: (MaterialFilters) -> Unit,
    onApply: () -> Unit,
    onClose: () -> Unit,
    sectionLabel: String? = null,
    onOpenSections: (() -> Unit)? = null,
    scopeLabel: String = "",
    today: LocalDate = LocalDate.now(),
    error: String? = null,
    manualOrderActive: Boolean = false,
    onChangeSort: (String) -> Unit = { onChange(draft.copy(sort = it)) },
    onResetFilters: () -> Unit = { onChange(MaterialFilters()) },
) {
    var panel by rememberSaveable { mutableStateOf(FilterPanel.Format) }
    var tagQuery by rememberSaveable { mutableStateOf("") }
    var periodReset by rememberSaveable { mutableIntStateOf(0) }
    var showZeroFormats by rememberSaveable { mutableStateOf(false) }
    val panels = rememberSaveableStateHolder()
    val focus = LocalFocusManager.current
    RecoverySheet(onDismiss = onClose, containerColor = HubPalette.Background, scrimColor = HubPalette.Ink.copy(alpha = .19f)) {
        Column(Modifier.fillMaxWidth().imePadding().testTag("material-filters")) {
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = 16.dp, end = 8.dp)
                .testTag("filter-panel-header"), verticalAlignment = Alignment.CenterVertically) {
                Text("Фильтры материалов", Modifier.weight(1f).semantics { heading() },
                    style = HubType.SheetTitle.copy(fontWeight = FontWeight.Bold), color = HubPalette.Ink)
                HubIcon("close", "Закрыть фильтры", onClose, glyphSize = 22.dp)
            }
            FilterTabBar(panel, draft, manualOrderActive) {
                if (it != panel) focus.clearFocus()
                panel = it
            }
            Box(Modifier.weight(1f, fill = false).fillMaxWidth()
                .animateContentSize(tween(FilterTransitionMillis), alignment = Alignment.TopCenter)) {
                panels.SaveableStateProvider(panel.name) {
                    val opacity = remember(panel) { androidx.compose.animation.core.Animatable(0f) }
                    LaunchedEffect(panel) { opacity.animateTo(1f, tween(FilterTransitionMillis)) }
                    FilterPanelContent(panel, draft, evaluation, tagQuery, { tagQuery = it }, aliases, periodReset,
                        sectionLabel, onOpenSections, scopeLabel, today, showZeroFormats,
                        { showZeroFormats = !showZeroFormats }, onChange,
                        Modifier.graphicsLayer { alpha = opacity.value }, manualOrderActive, onChangeSort)
                }
            }
            if (error != null) Text(error, Modifier.padding(horizontal = 16.dp), color = HubPalette.Danger, style = HubType.Metadata)
            FilterFooter(draft, evaluation?.entries?.size, onReset = {
                tagQuery = ""
                periodReset++
                showZeroFormats = false
                onResetFilters()
            }, onApply = onApply, manualOrderActive = manualOrderActive)
        }
    }
}

@Composable
private fun FilterPanelContent(
    panel: FilterPanel,
    draft: MaterialFilters,
    evaluation: FilterEvaluation?,
    tagQuery: String,
    onTagQuery: (String) -> Unit,
    aliases: TagAliases,
    periodReset: Int,
    sectionLabel: String?,
    onOpenSections: (() -> Unit)?,
    scopeLabel: String,
    today: LocalDate,
    showZeroFormats: Boolean,
    onToggleZeroFormats: () -> Unit,
    onChange: (MaterialFilters) -> Unit,
    modifier: Modifier = Modifier,
    manualOrderActive: Boolean,
    onChangeSort: (String) -> Unit,
) {
    val listState = rememberLazyListState()
    val mode = if (panel == FilterPanel.Notes || panel == FilterPanel.Sort) Modifier.selectableGroup() else Modifier
    val isFormat = panel == FilterPanel.Format
    var touchingFormats by remember { mutableStateOf(false) }
    val formatCounts = evaluation?.formats
    // Keep keys and their position through presses, scrolling and asynchronous evaluation.
    // Only the latest authoritative evaluation supplies numbers and enables Apply.
    var lastFormatOrder by remember { mutableStateOf<FormatFacetOrder?>(null) }
    val requestedOrder = if (isFormat && formatCounts != null) {
        remember(formatCounts, draft.formats) { formatFacetOrder(formatCounts, draft.formats) }
    } else null
    val holdOrder = touchingFormats || listState.isScrollInProgress
    val formatOrder = requestedOrder.takeUnless { holdOrder } ?: lastFormatOrder
    SideEffect {
        if (requestedOrder != null && (!holdOrder || lastFormatOrder == null)) lastFormatOrder = requestedOrder
    }
    val observeTouches = if (isFormat) Modifier.pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            touchingFormats = true
            try {
                // Do not consume events: each row keeps its own click and accessibility action.
                do {
                    val event = awaitPointerEvent(PointerEventPass.Final)
                } while (event.changes.any { it.pressed })
            } finally {
                touchingFormats = false
            }
        }
    } else Modifier
    LazyColumn(modifier.then(mode).then(observeTouches).fillMaxWidth().testTag("filter-panel-body"),
        state = listState, contentPadding = PaddingValues(start = 16.dp, top = 10.dp, end = 16.dp, bottom = 10.dp)) {
        when (panel) {
            FilterPanel.Format -> {
                val primary = formatOrder?.primary ?: draft.formats
                val hidden = formatOrder?.hidden.orEmpty()
                val renderFormat: @Composable (String) -> Unit = { format ->
                    val selected = format in draft.formats
                    FilterOptionRow(format, filterChoiceIcons.getValue(format), selected, multiple = true,
                        count = formatCounts?.getOrDefault(format, 0), modifier = Modifier.testTag("filter-format-$format")) {
                        onChange(draft.copy(formats = if (selected) draft.formats - format else draft.formats + format))
                    }
                }
                if (primary.isEmpty() && formatCounts != null) item(key = "format-empty") {
                    Column(Modifier.fillMaxWidth().testTag("filter-format-empty").padding(vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Нет доступных форматов", Modifier.semantics { heading() }, style = HubType.CardTitle,
                            color = HubPalette.Ink)
                        Text("Измените условия фильтрации", style = HubType.Body, color = HubPalette.Muted)
                    }
                }
                if (formatCounts == null) item(key = "format-loading") {
                    Text("Обновляем результаты", Modifier.testTag("filter-format-loading").padding(vertical = 8.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite }, style = HubType.Body, color = HubPalette.Muted)
                }
                filterOptionList(primary, animate = true, content = renderFormat)
                if (hidden.isNotEmpty()) item(key = "format-disclosure") {
                    Row(Modifier.animateItem().fillMaxWidth().heightIn(min = HubDimensions.TouchTarget)
                        .clip(RoundedCornerShape(HubDimensions.FieldRadius))
                        .clickable(enabled = formatCounts != null, role = Role.Button, onClick = onToggleZeroFormats)
                        .testTag("filter-other-formats")
                        .semantics { stateDescription = if (showZeroFormats) "Развёрнуто" else "Свёрнуто" }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val label = if (showZeroFormats) "Скрыть пустые форматы" else "Показать пустые форматы"
                        Text(if (formatCounts == null) label else "$label · ${hidden.size}",
                            Modifier.weight(1f), style = HubType.Metadata, color = HubPalette.Muted)
                        Glyph(if (showZeroFormats) "up" else "down", HubPalette.Muted, 18.dp)
                    }
                }
                if (showZeroFormats) filterOptionList(hidden, animate = true, content = renderFormat)
                if (onOpenSections != null) item(key = "topic-sections") {
                    TextButton(onClick = onOpenSections, modifier = Modifier.heightIn(min = HubDimensions.TouchTarget)
                        .testTag("filter-sections")) {
                        Text("Разделы · ${sectionLabel ?: "Все разделы"}")
                    }
                }
                if (scopeLabel.isNotBlank()) item(key = "scope") {
                    Text(scopeLabel, Modifier.testTag("filter-scope").padding(start = 3.dp, top = 4.dp),
                        style = HubType.Metadata, color = HubPalette.Muted)
                }
            }
            FilterPanel.Period -> item(key = "period") {
                key(periodReset) { FilterPeriodSelector(draft, onChange, today) }
            }
            FilterPanel.Tags -> filterTagsPanel(draft, evaluation?.tags, aliases, onChange, tagQuery, onTagQuery)
            FilterPanel.Notes -> {
                filterOptionList(listOf(AllMaterials, FilterWithNote, FilterWithoutNote)) { note ->
                    val selected = if (note == AllMaterials) draft.notes.isEmpty() else draft.notes == listOf(note)
                    val count = evaluation?.let { if (note == AllMaterials) it.notes.values.sum() else it.notes[note] ?: 0 }
                    val icon = when (note) {
                        FilterWithNote -> "edit"
                        FilterWithoutNote -> "document"
                        else -> "stack"
                    }
                    FilterOptionRow(note, icon, selected, count = count, modifier = Modifier.testTag("filter-note-$note")) {
                        onChange(draft.copy(notes = if (note == AllMaterials) emptyList() else listOf(note)))
                    }
                }
            }
            FilterPanel.Sort -> {
                if (manualOrderActive) item(key = "manual-order-active") {
                    Text("Действует ручной порядок коллекции", Modifier.padding(vertical = 6.dp),
                        style = HubType.Metadata, color = HubPalette.Muted)
                }
                filterOptionList(filterSortOptions) { order ->
                    val icon = when (order) {
                        SortNewest -> "calendar-down"
                        SortOldest -> "calendar-up"
                        SortTitleAscending -> "alphabet-down"
                        else -> "alphabet-up"
                    }
                    FilterOptionRow(order, icon, !manualOrderActive && order == draft.sort, modifier = Modifier.testTag("filter-sort-$order")) {
                        onChangeSort(order)
                    }
                }
            }
        }
    }
}

@Composable
private fun FilterTabBar(panel: FilterPanel, draft: MaterialFilters, manualOrderActive: Boolean, onSelect: (FilterPanel) -> Unit) {
    val scrollState = rememberScrollState()
    val haptics = LocalHapticFeedback.current
    val trackShape = RoundedCornerShape(16.dp)
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 3.dp)) {
        val equalWidth = (maxWidth - 6.dp) / FilterPanel.entries.size
        val density = LocalDensity.current
        val measurer = rememberTextMeasurer()
        val longestLabel = FilterPanel.entries.maxOf {
            measurer.measure(AnnotatedString(it.label), FilterTabLabelStyle).size.width
        }
        val minWidth = maxOf(HubDimensions.TouchTarget, with(density) { longestLabel.toDp() } + 8.dp)
        val scrolling = equalWidth < minWidth
        val tabWidth = if (scrolling) minWidth else equalWidth
        val slide by animateDpAsState(tabWidth * panel.ordinal, tween(200), label = "FilterTabPosition")
        Box(Modifier.clip(trackShape).background(HubPalette.Soft)
            .then(if (scrolling) Modifier.horizontalScroll(scrollState) else Modifier)
            .selectableGroup().testTag("filter-panel-tabs")) {
            Box(Modifier.matchParentSize().padding(3.dp)) {
                Box(Modifier.offset { IntOffset(slide.roundToPx(), 0) }
                    .width(tabWidth).fillMaxHeight().padding(horizontal = 1.dp)
                    .background(HubPalette.Accent, RoundedCornerShape(13.dp))
                    .testTag("filter-tab-indicator"))
            }
            Row(Modifier.padding(3.dp)) {
                for (tab in FilterPanel.entries) {
                    val total = when (tab) {
                        FilterPanel.Format -> draft.formats.distinct().size
                        FilterPanel.Period -> if (draft.hasPeriod) 1 else 0
                        FilterPanel.Tags -> draft.tags.distinct().size
                        FilterPanel.Notes -> if (draft.notes.isNotEmpty()) 1 else 0
                        FilterPanel.Sort -> 0
                    }
                    FilterTabItem(tab, panel == tab, total, tab == FilterPanel.Sort && (draft.sort != SortNewest || manualOrderActive),
                        scrolling, Modifier.width(tabWidth)) {
                        if (panel != tab) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        onSelect(tab)
                    }
                }
            }
        }
    }
}

@Composable
private fun FilterTabItem(
    tab: FilterPanel, active: Boolean, count: Int, customOrder: Boolean, scrolling: Boolean,
    modifier: Modifier, onClick: () -> Unit,
) {
    val ink by animateColorAsState(if (active) Color.White else HubPalette.Ink, tween(FilterTransitionMillis), label = "FilterTabInk")
    val requester = remember { BringIntoViewRequester() }
    LaunchedEffect(active, scrolling) { if (active && scrolling) requester.bringIntoView() }
    Box(modifier.bringIntoViewRequester(requester).heightIn(min = 52.dp)
        .clip(RoundedCornerShape(13.dp))
        .selectable(active, role = Role.Tab, onClick = onClick)
        .semantics {
            if (count > 0) stateDescription = "Выбрано: $count"
            else if (customOrder) stateDescription = "Порядок изменён"
        }.testTag("filter-tab-${tab.name}"), contentAlignment = Alignment.Center) {
        Column(Modifier.padding(horizontal = 2.dp, vertical = 5.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Glyph(tab.icon, ink, 21.dp)
            BasicText(tab.label, style = FilterTabLabelStyle.copy(color = ink, textAlign = TextAlign.Center), maxLines = 1)
        }
        if (count > 0 || customOrder) {
            Box(Modifier.align(Alignment.TopEnd).testTag("filter-tab-badge-${tab.name}").padding(top = 2.dp, end = 2.dp)
                .defaultMinSize(minWidth = 15.dp, minHeight = 15.dp)
                .background(if (active) Color.White else HubPalette.Selected, CircleShape).padding(horizontal = 2.dp)
                .clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
                if (customOrder) Glyph("check", HubPalette.Accent, 12.dp)
                else Text(count.toString(), color = HubPalette.Accent, style = HubType.Metadata)
            }
        }
    }
}

private fun LazyListScope.filterOptionList(
    labels: List<String>, animate: Boolean = false, content: @Composable (String) -> Unit,
) {
    itemsIndexed(labels, key = { _, label -> label }) { index, label ->
        val radius = HubDimensions.FieldRadius
        val top = if (index == 0) radius else 0.dp
        val bottom = if (index == labels.lastIndex) radius else 0.dp
        val animation = if (animate) Modifier.animateItem(
            fadeInSpec = tween(FilterTransitionMillis),
            placementSpec = tween(FilterTransitionMillis),
            fadeOutSpec = tween(FilterTransitionMillis),
        ) else Modifier
        Column(animation.fillMaxWidth()
            .clip(RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom))
            .background(HubPalette.Surface)) {
            content(label)
            if (index != labels.lastIndex) {
                HorizontalDivider(Modifier.padding(start = 44.dp, end = 12.dp), color = HubPalette.Border)
            }
        }
    }
}

@Composable
private fun FilterOptionRow(
    label: String, icon: String, selected: Boolean, modifier: Modifier = Modifier,
    multiple: Boolean = false, count: Int? = null, onClick: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val click = {
        if (multiple || !selected) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
        onClick()
    }
    val interaction = if (multiple) Modifier.toggleable(selected, role = Role.Checkbox) { click() }
        else Modifier.selectable(selected, role = Role.RadioButton, onClick = click)
    val fill by animateColorAsState(if (selected) HubPalette.Selected else HubPalette.Surface, tween(FilterTransitionMillis), label = "FilterRow")
    val ink = if (selected) HubPalette.Accent else if (count == 0) HubPalette.Muted else HubPalette.Ink
    Row(modifier.fillMaxWidth().heightIn(min = HubDimensions.TouchTarget)
        .background(fill).then(interaction).padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Glyph(icon, ink, 22.dp)
        Text(label, Modifier.weight(1f), color = ink, style = HubType.Body)
        if (count != null) Text(count.toString(), color = ink, style = HubType.Metadata,
            modifier = Modifier.semantics { contentDescription = materialCount(count) })
        val shape = if (multiple) RoundedCornerShape(5.dp) else CircleShape
        Box(Modifier.size(19.dp).background(if (selected) HubPalette.Accent else Color.Transparent, shape)
            .border(1.dp, if (selected) HubPalette.Accent else HubPalette.Muted.copy(alpha = .57f), shape),
            contentAlignment = Alignment.Center) {
            if (selected) Glyph("check", Color.White, 13.dp)
        }
    }
}

@Composable
private fun FilterFooter(draft: MaterialFilters, count: Int?, onReset: () -> Unit, onApply: () -> Unit, manualOrderActive: Boolean) {
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val amount = draft.conditionCount
    val conditionLabel = filterConditionLabel(amount)
    val applyLabel = count?.let { "Показать $it" } ?: "Показать"
    val resetWidth = with(density) {
        maxOf(64.dp, measurer.measure(AnnotatedString("Сбросить"), HubType.Body).size.width.toDp() + 14.dp)
    }
    val applyWidth = with(density) {
        maxOf(120.dp, measurer.measure(AnnotatedString(applyLabel), HubType.CardTitle).size.width.toDp() + 32.dp)
    }
    val conditionWidth = with(density) {
        measurer.measure(AnnotatedString(conditionLabel), HubType.Metadata).size.width.toDp() + 4.dp
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("filter-panel-footer")) {
        HorizontalDivider(color = HubPalette.Border)
        Spacer(Modifier.height(5.dp))
        val conditions: @Composable (Modifier) -> Unit = { modifier ->
            BasicText(conditionLabel,
                modifier.testTag("filter-condition-count").semantics {
                    stateDescription = "Выбрано: $amount"
                    liveRegion = LiveRegionMode.Polite
                },
                style = HubType.Metadata.copy(color = HubPalette.Muted, textAlign = TextAlign.Center))
        }
        val reset: @Composable () -> Unit = {
            TextButton(onClick = onReset, enabled = draft.hasOptions || manualOrderActive,
                modifier = Modifier.width(resetWidth).heightIn(min = HubDimensions.TouchTarget),
                contentPadding = PaddingValues(horizontal = 4.dp)) {
                BasicText("Сбросить", style = HubType.Body.copy(color = LocalContentColor.current))
            }
        }
        val apply: @Composable (Modifier) -> Unit = { modifier ->
            Button(onClick = onApply, modifier = modifier.heightIn(min = HubDimensions.ActionHeight)
                .testTag("apply-material-filters").semantics { liveRegion = LiveRegionMode.Polite },
                enabled = count != null, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                BasicText(applyLabel, style = HubType.CardTitle.copy(
                    color = LocalContentColor.current,
                    textAlign = TextAlign.Center,
                ))
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val gap = 8.dp
            val actionsWidth = resetWidth + applyWidth + gap
            val stackCount = amount > 0 && actionsWidth + conditionWidth + gap > maxWidth
            val stackActions = actionsWidth > maxWidth
            Column(Modifier.fillMaxWidth()) {
                if (stackCount) conditions(Modifier.fillMaxWidth().padding(vertical = 1.dp))
                if (stackActions) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { reset() }
                    apply(Modifier.fillMaxWidth())
                } else {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap),
                        verticalAlignment = Alignment.CenterVertically) {
                        reset()
                        if (amount > 0 && !stackCount) conditions(Modifier.weight(1f))
                        else Spacer(Modifier.weight(1f))
                        apply(Modifier.width(applyWidth))
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
    }
}

internal fun filterConditionLabel(amount: Int): String {
    val noun = when {
        amount % 100 in 11..14 -> "условий"
        amount % 10 == 1 -> "условие"
        amount % 10 in 2..4 -> "условия"
        else -> "условий"
    }
    return "$amount $noun"
}
