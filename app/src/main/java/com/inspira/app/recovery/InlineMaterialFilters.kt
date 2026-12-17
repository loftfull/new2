@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.inspira.app.recovery

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.YearMonth
import java.util.Locale

@Composable
internal fun InlinePeriodCalendar(draft: MaterialFilters, onChange: (MaterialFilters) -> Unit) {
    var anchor by rememberSaveable { mutableStateOf<Long?>(null) }
    val choosingEnd = anchor != null && draft.from == anchor && draft.to == anchor
    LaunchedEffect(draft.from, draft.to) {
        if (draft.from != anchor || draft.to != anchor) anchor = null
    }
    var displayedMonth by rememberSaveable { mutableStateOf((draft.from?.let(::utcMonth) ?: YearMonth.now()).toString()) }
    val month = YearMonth.parse(displayedMonth)
    Column(Modifier.fillMaxWidth().background(HubPalette.Background, RoundedCornerShape(14.dp))
        .testTag("inline-filter-calendar").padding(4.dp)) {
        Text(if (choosingEnd) "Выберите конец периода" else "Выберите день или начало периода",
            Modifier.padding(start = 8.dp, top = 6.dp), color = HubPalette.Muted, style = HubType.Metadata)
        RangeCalendarMonth(month, Locale.forLanguageTag("ru-RU"), draft.from, draft.to, 1900..2100,
            onMonth = { displayedMonth = it.toString() },
            onDay = { date ->
                val day = date.toPickerDate()
                val start = draft.from
                if (choosingEnd && start != null) {
                    anchor = null
                    onChange(draft.copy(from = minOf(start, day), to = maxOf(start, day)))
                } else {
                    anchor = day
                    onChange(draft.copy(from = day, to = day))
                }
            }, scrollable = false)
    }
}

@Composable
internal fun InlineTagFilters(
    entries: List<LibraryEntry>,
    aliases: TagAliases,
    selected: List<String>,
    onSelect: (List<String>) -> Unit,
    onRename: (String, String) -> Unit,
    onManage: () -> Unit,
    hiddenLegacyTags: Set<String> = emptySet(),
) {
    var query by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable { mutableStateOf("А–Я") }
    var sortOpen by remember { mutableStateOf(false) }
    var automatic by rememberSaveable { mutableStateOf(false) }
    var limit by rememberSaveable(query, sort, automatic) { mutableIntStateOf(30) }
    var renameFrom by rememberSaveable { mutableStateOf<String?>(null) }
    var renameTo by rememberSaveable { mutableStateOf("") }
    val (manual, auto) = remember(entries, aliases, hiddenLegacyTags) { catalogTagsByOrigin(entries, aliases, hiddenLegacyTags) }
    val counts = remember(entries, aliases) { tagUsageCounts(entries, aliases) }
    val options = remember(manual, auto, counts, automatic, query, sort, selected, aliases) {
        val visible = if (automatic) auto else manual
        val autoKeys = (auto.mapTo(hashSetOf(), ::tagKey) + hiddenLegacyTags) - manual.mapTo(hashSetOf(), ::tagKey)
        val canonical = alphabeticalTags(visible + aliases.display(selected).filter { (tagKey(it) in autoKeys) == automatic })
        val wanted = canonical.filter { aliases.matches(it, tagKey(query)) }
        when (sort) {
            "Я–А" -> wanted.asReversed()
            "По частоте" -> wanted.sortedByDescending { counts[tagKey(it)] ?: 0 }
            else -> wanted
        }
    }
    Column(Modifier.fillMaxWidth().background(HubPalette.Background, RoundedCornerShape(14.dp)).padding(horizontal = 9.dp, vertical = 6.dp)
        .testTag("tag-filter-sheet")) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            FilterOption("Мои теги", !automatic, Modifier.weight(1f)) {
                automatic = false
                renameFrom = null
            }
            FilterOption("Авто теги", automatic, Modifier.weight(1f)) {
                automatic = true
                renameFrom = null
            }
        }
        HubSearchField(query, { query = it.take(128) }, "Найти тег")
        SelectedTagChips(aliases.display(selected), onRemove = { tag ->
            onSelect(selected.filterNot { tagKey(aliases.canonical(it)) == tagKey(tag) })
        }, removeLabel = "Снять тег")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Box {
                CatalogPill(sort, "sort", description = "Сортировка тегов") { sortOpen = true }
                DropdownMenu(sortOpen, { sortOpen = false }) {
                    listOf("А–Я", "Я–А", "По частоте").forEach { style ->
                        DropdownMenuItem(text = { Text(style) }, onClick = { sort = style; sortOpen = false })
                    }
                }
            }
            CatalogPill("Изменить", "edit", description = "Редактировать теги") {
                renameFrom = if (renameFrom == null) "" else null
                renameTo = ""
            }
            CatalogPill("Управление", "tune", description = "Управление тегами", onClick = onManage)
            if (selected.isNotEmpty()) CatalogPill("Очистить", "close", description = "Снять выбор тегов") { onSelect(emptyList()) }
        }
        val editing = renameFrom != null
        if (editing) Text("Выберите тег для переименования", fontSize = 12.sp, color = HubPalette.Muted)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalArrangement = Arrangement.spacedBy(0.dp)) {
            options.take(limit).forEach { label ->
                val chosen = selected.any { tagKey(aliases.canonical(it)) == tagKey(label) }
                TagChip(label, picked = if (editing) renameFrom == label else chosen,
                    modifier = Modifier.testTag("inline-tag-$label"), onClick = {
                        if (editing) { renameFrom = label; renameTo = label }
                        else onSelect(if (chosen) selected.filterNot { tagKey(aliases.canonical(it)) == tagKey(label) } else selected + label)
                    })
            }
        }
        if (options.isEmpty()) Text(if (query.isNotBlank()) "Теги не найдены"
            else if (automatic) "Автоматических тегов пока нет" else "Своих тегов пока нет",
            Modifier.padding(6.dp), color = HubPalette.Muted)
        if (options.size > limit) TextButton(onClick = { limit += 30 }) { Text("Показать ещё") }
        renameFrom?.takeIf(String::isNotBlank)?.let { old ->
            OutlinedTextField(renameTo, { renameTo = it.take(80) }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("Новое название тега") })
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { renameFrom = null }) { Text("Отмена") }
                TextButton(onClick = {
                    onRename(old, renameTo)
                    renameFrom = null
                }, enabled = cleanTags(listOf(renameTo)).isNotEmpty() && tagKey(old) != tagKey(renameTo)) { Text("Сохранить тег") }
            }
        }
    }
}
