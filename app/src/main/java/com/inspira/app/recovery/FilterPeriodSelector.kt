package com.inspira.app.recovery

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

private val periodLocale = Locale.forLanguageTag("ru-RU")
private val periodDateFormat = DateTimeFormatter.ofPattern("dd.MM.yyyy", periodLocale).withZone(ZoneOffset.UTC)
private val periodYears = 1900..2100

private fun filterRangeLabel(from: Long?, to: Long?): String {
    val first = from?.let { periodDateFormat.format(Instant.ofEpochMilli(it)) }
    val last = to?.let { periodDateFormat.format(Instant.ofEpochMilli(it)) }
    return when {
        first == null && last == null -> ""
        first == null -> "До $last"
        last == null -> "С $first"
        first == last -> first
        else -> "$first – $last"
    }
}

@Composable
internal fun FilterPeriodSelector(draft: MaterialFilters, onChange: (MaterialFilters) -> Unit, today: LocalDate) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var stagedFrom by rememberSaveable { mutableStateOf<Long?>(null) }
    var stagedTo by rememberSaveable { mutableStateOf<Long?>(null) }
    var awaitingEnd by rememberSaveable { mutableStateOf(false) }
    var shownMonth by rememberSaveable { mutableLongStateOf(today.withDayOfMonth(1).toPickerDate()) }
    var pendingReset by rememberSaveable { mutableStateOf(false) }
    val custom = draft.period == null && (draft.from != null || draft.to != null)
    val shape = RoundedCornerShape(HubDimensions.CardRadius)
    val selectionShape = RoundedCornerShape(HubDimensions.FieldRadius)

    fun openCalendar() {
        val preset = draft.period?.range(today)
        stagedFrom = preset?.first ?: draft.from
        stagedTo = preset?.second ?: draft.to
        val focusedDate = if (custom) stagedFrom ?: stagedTo else stagedTo ?: stagedFrom
        shownMonth = utcMonth(focusedDate ?: today.toPickerDate()).atDay(1).toPickerDate()
        awaitingEnd = false
        pendingReset = false
        expanded = true
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Дата сохранения", style = HubType.Section, color = HubPalette.Ink, modifier = Modifier.semantics { heading() })
        BoxWithConstraints(Modifier.fillMaxWidth().clip(shape).background(HubPalette.Surface)
            .selectableGroup().testTag("filter-period-rail").padding(3.dp)) {
            val columns = if (maxWidth >= 260.dp && LocalDensity.current.fontScale < 1.5f) 3 else 2
            val options = listOf<CalendarPreset?>(null) + CalendarPreset.entries
            Column {
                for (row in options.chunked(columns)) {
                    Row(Modifier.fillMaxWidth()) {
                        for (option in row) {
                            val selected = !expanded && !custom && draft.period == option
                            Box(Modifier.weight(1f).heightIn(min = HubDimensions.TouchTarget)
                                .clip(selectionShape).then(if (selected) Modifier.background(HubPalette.Selected) else Modifier)
                                .testTag("filter-period-preset-${option?.name ?: "All"}")
                                .selectable(selected, role = Role.RadioButton) {
                                    expanded = false
                                    onChange(draft.copy(period = option, from = null, to = null))
                                }.padding(horizontal = 6.dp, vertical = 5.dp), contentAlignment = Alignment.Center) {
                                Text(option?.label ?: "Всё время", style = HubType.Body,
                                    color = if (selected) HubPalette.Accent else HubPalette.Ink, textAlign = TextAlign.Center)
                            }
                        }
                    }
                }
            }
        }
        Column(Modifier.fillMaxWidth().clip(shape).background(HubPalette.Surface)) {
            Row(Modifier.fillMaxWidth().heightIn(min = HubDimensions.TouchTarget)
                .then(if (custom && !expanded) Modifier.background(HubPalette.Selected) else Modifier)
                .testTag("filter-period-toggle")
                .clickable(role = Role.Button) { if (expanded) expanded = false else openCalendar() }
                .semantics { stateDescription = if (expanded) "Календарь раскрыт" else "Календарь свёрнут" }
                .padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Glyph("calendar", HubPalette.Accent)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text("Выбрать даты", style = HubType.Body, color = HubPalette.Ink)
                    if (custom && !expanded) Text(filterRangeLabel(draft.from, draft.to), style = HubType.Metadata, color = HubPalette.Muted)
                }
                Spacer(Modifier.width(8.dp))
                Glyph(if (expanded) "up" else "down", HubPalette.Accent)
            }
            if (expanded) Column(Modifier.testTag("inline-filter-calendar")) {
                HorizontalDivider(color = HubPalette.Soft)
                val last = if (awaitingEnd) stagedFrom else stagedTo
                val selection = filterRangeLabel(stagedFrom, last)
                val summary = when {
                    selection.isBlank() -> if (pendingReset) "Даты сброшены" else "Выберите день или диапазон"
                    last == stagedFrom -> "Выбран день · $selection"
                    else -> "Выбран период · $selection"
                }
                Text(summary, Modifier.fillMaxWidth().padding(start = 12.dp, top = 10.dp, end = 12.dp)
                    .testTag("filter-calendar-selection").semantics { liveRegion = LiveRegionMode.Polite },
                    style = HubType.Body, color = if (selection.isBlank()) HubPalette.Muted else HubPalette.Accent)
                RangeCalendarMonth(utcMonth(shownMonth), periodLocale, stagedFrom, stagedTo, periodYears,
                    onMonth = { month -> shownMonth = month.atDay(1).toPickerDate() },
                    onDay = { date ->
                        val day = date.toPickerDate()
                        val first = stagedFrom
                        pendingReset = false
                        if (first == null || !awaitingEnd) {
                            stagedFrom = day
                            stagedTo = null
                            awaitingEnd = true
                        } else {
                            stagedFrom = minOf(first, day)
                            stagedTo = maxOf(first, day)
                            awaitingEnd = false
                        }
                    }, scrollable = false, today = today, dayHeight = HubDimensions.TouchTarget, dayWidth = HubDimensions.TouchTarget)
                PeriodCalendarActions(
                    hasSelection = stagedFrom != null || stagedTo != null,
                    canApply = stagedFrom != null || stagedTo != null || pendingReset && (custom || draft.period != null),
                    onReset = {
                        stagedFrom = null
                        stagedTo = null
                        awaitingEnd = false
                        pendingReset = true
                    },
                    onCancel = { expanded = false },
                    onApply = {
                        onChange(draft.copy(period = null, from = stagedFrom, to = if (awaitingEnd) stagedFrom else stagedTo))
                        expanded = false
                    },
                )
            }
        }
    }
}

@Composable
private fun PeriodCalendarActions(
    hasSelection: Boolean, canApply: Boolean, onReset: () -> Unit, onCancel: () -> Unit, onApply: () -> Unit,
) {
    val reset: @Composable (Modifier) -> Unit = { modifier ->
        TextButton(onReset, modifier.heightIn(min = HubDimensions.TouchTarget).testTag("filter-period-reset"),
            enabled = hasSelection, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 5.dp)) {
            Text("Сбросить даты", style = HubType.Metadata, textAlign = TextAlign.Center)
        }
    }
    val cancel: @Composable (Modifier) -> Unit = { modifier ->
        TextButton(onCancel, modifier.heightIn(min = HubDimensions.TouchTarget).testTag("filter-period-cancel"),
            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 5.dp)) {
            Text("Отмена", style = HubType.Metadata, textAlign = TextAlign.Center)
        }
    }
    val apply: @Composable (Modifier) -> Unit = { modifier ->
        HubPrimaryButton("Применить", onApply, modifier.testTag("filter-period-apply"), enabled = canApply)
    }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 12.dp)
        .testTag("filter-calendar-actions")) {
        if (maxWidth < 340.dp || LocalDensity.current.fontScale >= 1.5f) {
            Column {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    reset(Modifier.weight(1f))
                    cancel(Modifier.weight(1f))
                }
                apply(Modifier.fillMaxWidth())
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                reset(Modifier)
                cancel(Modifier)
                apply(Modifier.weight(1f))
            }
        }
    }
}
