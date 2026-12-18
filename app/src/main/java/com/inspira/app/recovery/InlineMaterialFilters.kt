@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.inspira.app.recovery

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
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
    hiddenLegacyTags: Set<String>,
    automaticExpanded: Boolean,
    onToggleAutomatic: () -> Unit,
    tagCatalog: TagCatalogPreferences,
    onChangeCatalogTag: (String, Boolean) -> Unit,
    onHideAutoTag: (String) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var editing by rememberSaveable { mutableStateOf(false) }
    var tagToEdit by rememberSaveable { mutableStateOf<String?>(null) }
    var newLabel by rememberSaveable { mutableStateOf("") }
    var autoToHide by rememberSaveable { mutableStateOf<String?>(null) }
    var visibleAutoRows by rememberSaveable(query) { mutableIntStateOf(3) }
    val (manual, auto) = remember(entries, aliases, hiddenLegacyTags) { catalogTagsByOrigin(entries, aliases, hiddenLegacyTags) }
    val ownTags = remember(manual, aliases, tagCatalog, query) {
        tagCatalog.ownTags(manual, aliases).filter { aliases.matches(it, tagKey(query)) }
    }
    val autoRows = remember(auto, aliases, tagCatalog.added, query) {
        val addedKeys = aliases.display(tagCatalog.added.toList()).mapTo(hashSetOf(), ::tagKey)
        auto.filter { tagKey(it) !in addedKeys && aliases.matches(it, tagKey(query)) }.chunked(20)
    }
    val selectedKeys = selected.mapTo(hashSetOf()) { tagKey(aliases.canonical(it)) }
    fun toggle(label: String) {
        val key = tagKey(label)
        onSelect(if (key in selectedKeys) selected.filterNot { tagKey(aliases.canonical(it)) == key } else selected + label)
    }

    Column(Modifier.fillMaxWidth().background(HubPalette.Background, RoundedCornerShape(14.dp))
        .padding(horizontal = 8.dp, vertical = 6.dp).testTag("tag-filter-sheet")) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Мои теги", Modifier.weight(1f), color = HubPalette.Ink, style = HubType.Metadata)
            CatalogBareIcon("add", "Добавить тег", tag = "filter-create-tag") {
                tagToEdit = ""
                newLabel = query
            }
            CatalogBareIcon(if (editing) "check" else "edit", if (editing) "Завершить редактирование" else "Редактировать теги",
                active = editing) { editing = !editing }
            CatalogBareIcon("tune", "Управление тегами", onClick = onManage)
        }
        HubSearchField(query, { query = it.take(128) }, "Найти тег")
        LazyRow(Modifier.fillMaxWidth().testTag("filter-own-tag-rail"),
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            item {
                FilterOption("Все теги", selected.isEmpty()) { onSelect(emptyList()) }
            }
            items(ownTags, key = ::tagKey) { label ->
                TagChip(label, picked = tagKey(label) in selectedKeys,
                    modifier = Modifier.testTag("inline-tag-$label"), onClick = {
                        if (editing) { tagToEdit = label; newLabel = label } else toggle(label)
                    })
            }
        }
        SelectedTagChips(aliases.display(selected), onRemove = ::toggle, removeLabel = "Снять тег")
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Авто теги", Modifier.weight(1f), color = HubPalette.Muted, style = HubType.Metadata)
            CatalogBareIcon(if (automaticExpanded) "up" else "down",
                if (automaticExpanded) "Свернуть автоматические теги" else "Раскрыть автоматические теги",
                active = automaticExpanded, tag = "filter-more-tags", onClick = onToggleAutomatic)
        }
        if (automaticExpanded) {
            if (autoRows.isEmpty()) Text(if (query.isBlank()) "Автоматических тегов пока нет" else "Теги не найдены",
                Modifier.padding(6.dp), color = HubPalette.Muted, style = HubType.Metadata)
            for (row in autoRows.take(visibleAutoRows)) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).semantics {
                    stateDescription = "${row.size} тегов"
                }, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (label in row) {
                        TagChip(label, picked = tagKey(label) in selectedKeys,
                            modifier = Modifier.testTag("inline-tag-$label"), onClick = {
                                if (editing) autoToHide = label else toggle(label)
                            })
                    }
                }
            }
            if (autoRows.size > visibleAutoRows) TextButton(onClick = { visibleAutoRows += 3 }) { Text("Показать ещё") }
        }
    }

    tagToEdit?.let { old ->
        val title = if (old.isBlank()) "Добавить тег" else "Изменить тег"
        AlertDialog(onDismissRequest = { tagToEdit = null }, title = { Text(title) }, text = {
            Column {
                OutlinedTextField(newLabel, { newLabel = it.take(80) }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Название тега") })
                if (old.isNotBlank()) TextButton(onClick = {
                    onChangeCatalogTag(old, false)
                    if (tagKey(old) in selectedKeys) toggle(old)
                    tagToEdit = null
                }) { Text("Убрать из списка") }
            }
        }, confirmButton = {
            TextButton(onClick = {
                if (old.isBlank()) onChangeCatalogTag(newLabel, true) else onRename(old, newLabel)
                tagToEdit = null
            }, enabled = cleanTags(listOf(newLabel)).isNotEmpty() && tagKey(old) != tagKey(newLabel)) { Text("Сохранить тег") }
        }, dismissButton = { TextButton(onClick = { tagToEdit = null }) { Text("Отмена") } })
    }
    autoToHide?.let { label ->
        AlertDialog(onDismissRequest = { autoToHide = null }, title = { Text("Скрыть тег «$label»?") },
            confirmButton = { TextButton(onClick = {
                onHideAutoTag(label)
                if (tagKey(label) in selectedKeys) toggle(label)
                autoToHide = null
            }) { Text("Скрыть") } },
            dismissButton = { TextButton(onClick = { autoToHide = null }) { Text("Отмена") } })
    }
}
