@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.inspira.app.recovery

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale
import kotlin.math.ceil

@Composable internal fun DateRangeSheet(
    from: Long?,
    to: Long?,
    onDismiss: () -> Unit,
    onApply: (Long?, Long?) -> Unit,
    applyLabel: String = "Применить",
) {
    val state = rememberDateRangePickerState(
        initialSelectedStartDateMillis = from,
        initialSelectedEndDateMillis = to?.takeUnless { it == from },
        initialDisplayedMonthMillis = from,
    )
    val format = remember(state.locale) { DateTimeFormatter.ofPattern("d MMM yyyy", state.locale) }
    val start = state.selectedStartDateMillis
    val end = state.selectedEndDateMillis
    val inputMode = state.displayMode == DisplayMode.Input
    var month by rememberSaveable { mutableLongStateOf(state.displayedMonthMillis) }
    val selection = listOfNotNull(start, end).joinToString(" – ") { millis ->
        format.format(Instant.ofEpochMilli(millis).atOffset(ZoneOffset.UTC))
    }
    val today = LocalDate.now()

    RecoverySheet(onDismiss = onDismiss) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                    RecoverySheetTitle("Период сохранения")
                    Text(selection.ifEmpty { "Один день или диапазон" }, style = HubType.Metadata,
                        color = HubPalette.Muted)
                }
                HubIcon(if (inputMode) "calendar" else "edit",
                    if (inputMode) "Показать календарь" else "Ввести даты",
                    {
                        if (inputMode) start?.let { month = utcMonth(it).atDay(1).toPickerDate() }
                        state.displayMode = if (inputMode) DisplayMode.Picker else DisplayMode.Input
                    })
                HubIcon("close", "Закрыть календарь", onDismiss)
            }
            if (!inputMode) {
                LazyRow(
                    Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    CalendarPreset.entries.filterNot { it == CalendarPreset.Quarter }.forEach { preset ->
                        item(key = preset.name) {
                            val (first, last) = preset.range(today)
                            FilterOption(preset.label, start == first && (end ?: start) == last) {
                                state.setSelection(first, last.takeUnless { it == first })
                                month = utcMonth(last).atDay(1).toPickerDate()
                            }
                        }
                    }
                }
            }
            HorizontalDivider(color = HubPalette.Border)
            Box(Modifier.fillMaxWidth().heightIn(max = 390.dp).weight(1f, fill = false)) {
                if (inputMode) {
                    DateRangePicker(state = state, title = null, headline = null, showModeToggle = false,
                        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                        colors = DatePickerDefaults.colors(containerColor = HubPalette.Surface))
                } else {
                    val shownMonth = utcMonth(month)
                    RangeCalendarMonth(shownMonth, state.locale, start, end, state.yearRange,
                        onMonth = { month = it.atDay(1).toPickerDate() },
                        onDay = { date ->
                            val day = date.toPickerDate()
                            when {
                                start == null || end != null -> state.setSelection(day, null)
                                day < start -> state.setSelection(day, start)
                                day == start -> state.setSelection(day, null)
                                else -> state.setSelection(start, day)
                            }
                        })
                }
            }
            HorizontalDivider(color = HubPalette.Border)
            @Composable
            fun Reset(modifier: Modifier) {
                TextButton(onClick = { onApply(null, null) }, modifier = modifier.heightIn(min = HubDimensions.TouchTarget)) {
                    Text("Сбросить")
                }
            }
            @Composable
            fun Apply(modifier: Modifier) {
                HubPrimaryButton(applyLabel, { onApply(start, end ?: start) }, modifier, enabled = start != null)
            }
            val footer = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
            if (LocalDensity.current.fontScale >= 1.3f) Column(footer) {
                Reset(Modifier.fillMaxWidth())
                Apply(Modifier.fillMaxWidth())
            } else Row(footer, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Reset(Modifier.weight(1f))
                Apply(Modifier.weight(1f))
            }
        }
    }
}

internal fun utcMonth(millis: Long): YearMonth = YearMonth.from(Instant.ofEpochMilli(millis).atOffset(ZoneOffset.UTC))
internal fun LocalDate.toPickerDate() = atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
internal enum class CalendarPreset(val label: String, private val firstDaysAgo: Long, private val lastDaysAgo: Long = 0) {
    Today("Сегодня", 0),
    Yesterday("Вчера", 1, 1),
    Week("7 дней", 6),
    Month("30 дней", 29),
    Quarter("90 дней", 89);

    fun range(today: LocalDate): Pair<Long, Long> =
        today.minusDays(firstDaysAgo).toPickerDate() to today.minusDays(lastDaysAgo).toPickerDate()
}

@Composable internal fun RangeCalendarMonth(
    month: YearMonth,
    locale: Locale,
    start: Long?,
    end: Long?,
    years: IntRange,
    onMonth: (YearMonth) -> Unit,
    onDay: (LocalDate) -> Unit,
    scrollable: Boolean = true,
    today: LocalDate = LocalDate.now(),
    dayHeight: Dp = 44.dp,
    dayWidth: Dp? = null,
) {
    val weekday = WeekFields.of(locale).firstDayOfWeek
    val offset = (month.atDay(1).dayOfWeek.value - weekday.value + 7) % 7
    val weeks = (offset + month.lengthOfMonth() + 6) / 7
    val monthLabel = DateTimeFormatter.ofPattern("LLLL yyyy", locale).format(month)
        .replaceFirstChar { it.titlecase(locale) }
    val dayLabel = DateTimeFormatter.ofPattern("d MMMM yyyy", locale)
    val targetHeight = if (dayWidth == null) dayHeight else with(LocalDensity.current) { ceil(dayHeight.toPx()).toDp() }
    Column(Modifier.fillMaxWidth().then(if (scrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier)
        .padding(horizontal = 6.dp, vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val previous = month.minusMonths(1)
            val next = month.plusMonths(1)
            if (previous.year in years) HubIcon("back", "Предыдущий месяц", { onMonth(previous) })
            else Spacer(Modifier.size(48.dp))
            Text(monthLabel, Modifier.weight(1f), textAlign = TextAlign.Center,
                fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = HubPalette.Ink)
            if (next.year in years) HubIcon("next", "Следующий месяц", { onMonth(next) })
            else Spacer(Modifier.size(48.dp))
        }
        val wholeCellWidth = dayWidth?.let { with(LocalDensity.current) { ceil(it.toPx()).toDp() } }
        val minimumGridWidth = wholeCellWidth?.times(7)
        val emphasizedRange = minimumGridWidth != null
        val days: @Composable (Modifier, Boolean) -> Unit = { modifier, fixedCells ->
            Column(modifier) {
                Row(Modifier.fillMaxWidth()) {
                    for (index in 0..6) {
                        val label = weekday.plus(index.toLong()).getDisplayName(TextStyle.SHORT, locale)
                        val cell = if (fixedCells && wholeCellWidth != null) Modifier.width(wholeCellWidth) else Modifier.weight(1f)
                        Text(label, cell.clearAndSetSemantics {}, textAlign = TextAlign.Center,
                            fontSize = 12.sp, color = HubPalette.Muted, maxLines = 1)
                    }
                }
                for (week in 0 until weeks) {
                    Row(Modifier.fillMaxWidth()) {
                        for (column in 0..6) {
                            val day = week * 7 + column - offset + 1
                            val cell = if (fixedCells && wholeCellWidth != null) Modifier.width(wholeCellWidth) else Modifier.weight(1f)
                            if (day !in 1..month.lengthOfMonth()) {
                                Spacer(cell)
                            } else {
                                val date = month.atDay(day)
                                val millis = date.toPickerDate()
                                val isStart = millis == start
                                val isEnd = millis == end
                                val endpoint = isStart || isEnd
                                val isToday = date == today
                                val inRange = start != null && end != null && start < end && millis in start..end
                                val dayColors = when {
                                    endpoint -> HubPalette.Accent to HubPalette.Surface
                                    emphasizedRange && isToday -> Color.Transparent to HubPalette.Accent
                                    emphasizedRange -> Color.Transparent to HubPalette.Ink
                                    inRange -> HubPalette.Soft to HubPalette.Ink
                                    isToday -> Color.Transparent to HubPalette.Accent
                                    else -> Color.Transparent to HubPalette.Ink
                                }
                                Box(cell.heightIn(min = targetHeight)
                                    .then(if (!emphasizedRange) Modifier.clip(CircleShape) else Modifier)
                                    .drawBehind {
                                        if (emphasizedRange && inRange) {
                                            val rtl = layoutDirection == LayoutDirection.Rtl
                                            val trimLeft = if (rtl) isEnd else isStart
                                            val trimRight = if (rtl) isStart else isEnd
                                            val left = if (trimLeft) size.width / 2 else 0f
                                            val right = if (trimRight) size.width / 2 else size.width
                                            val height = 32.dp.toPx()
                                            drawRect(HubPalette.Selected, Offset(left, (size.height - height) / 2),
                                                Size(right - left, height))
                                        }
                                    }
                                    .clickable(role = Role.Button) { onDay(date) }
                                    .semantics {
                                        contentDescription = dayLabel.format(date)
                                        selected = endpoint || inRange
                                        if (emphasizedRange) {
                                            val selection = when {
                                                inRange && isStart -> "Начало диапазона"
                                                inRange && isEnd -> "Конец диапазона"
                                                inRange -> "В диапазоне"
                                                endpoint -> "Выбранная дата"
                                                else -> null
                                            }
                                            val description = listOfNotNull("Сегодня".takeIf { isToday }, selection)
                                            if (description.isNotEmpty()) stateDescription = description.joinToString(" · ")
                                        }
                                    },
                                    contentAlignment = Alignment.Center) {
                                    val mark = if (isToday && !endpoint) Modifier.border(1.dp, HubPalette.Accent, CircleShape)
                                        else Modifier
                                    Box(Modifier.padding(2.dp).sizeIn(minWidth = 34.dp, minHeight = 34.dp)
                                        .background(dayColors.first, CircleShape).then(mark).padding(horizontal = 2.dp),
                                        contentAlignment = Alignment.Center) {
                                        Text(day.toString(), Modifier.clearAndSetSemantics {}, fontSize = 13.sp,
                                            textAlign = TextAlign.Center, color = dayColors.second, maxLines = 1)
                                    }
                                    if (emphasizedRange && isToday && endpoint) {
                                        Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 2.dp).size(4.dp)
                                            .background(HubPalette.Accent, CircleShape))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (minimumGridWidth == null) days(Modifier.fillMaxWidth(), false)
        else BoxWithConstraints(Modifier.fillMaxWidth()) {
            val grid = Modifier.fillMaxWidth().testTag("filter-calendar-day-grid")
                .semantics { contentDescription = "Дни месяца" }
            if (maxWidth >= minimumGridWidth) days(grid, false)
            else {
                val horizontal = rememberScrollState()
                Box {
                    Box(grid.horizontalScroll(horizontal)) {
                        days(Modifier.width(minimumGridWidth), true)
                    }
                    val surface = HubPalette.Surface
                    Spacer(Modifier.matchParentSize().drawBehind {
                        val fade = minOf(8.dp.toPx(), size.width)
                        val rtl = layoutDirection == LayoutDirection.Rtl
                        val hiddenOnLeft = if (rtl) horizontal.canScrollForward else horizontal.canScrollBackward
                        val hiddenOnRight = if (rtl) horizontal.canScrollBackward else horizontal.canScrollForward
                        if (hiddenOnLeft) {
                            drawRect(Brush.horizontalGradient(listOf(surface, Color.Transparent), endX = fade),
                                size = Size(fade, size.height))
                        }
                        if (hiddenOnRight) {
                            val start = size.width - fade
                            drawRect(Brush.horizontalGradient(listOf(Color.Transparent, surface), startX = start, endX = size.width),
                                topLeft = Offset(start, 0f), size = Size(fade, size.height))
                        }
                    })
                }
            }
        }
    }
}
