@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.inspira.app.recovery

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.Serializable
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

internal data class MaterialFilters(
    val formats: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val notes: List<String> = emptyList(),
    val sort: String = SortNewest,
    val from: Long? = null,
    val to: Long? = null,
    val section: String? = null,
) : Serializable {
    fun matching(entries: List<LibraryEntry>, aliases: TagAliases): List<LibraryEntry> {
        val (firstDay, afterLastDay) = savedDayBounds(from, to)
        val tagKeys = tags.mapTo(hashSetOf()) { tagKey(aliases.canonical(it)) }
        val activeFormats = formats.filter { it in materialFormats }.toSet()
        return entries.filter { entry ->
            matchesTopicSection(entry, section) &&
                (activeFormats.isEmpty() || entry.filterFormat() in activeFormats) &&
                (tagKeys.isEmpty() || entry.tags.any { tagKey(aliases.canonical(it)) in tagKeys }) &&
                (notes.isEmpty() || (if (entry.note.isBlank()) "Без заметки" else "С заметкой") in notes) &&
                (firstDay == null || entry.savedAt >= firstDay) &&
                (afterLastDay == null || entry.savedAt < afterLastDay)
        }
    }

    val oldestFirst: Boolean get() = sort == SortOldest

    fun ordered(entries: List<LibraryEntry>): List<LibraryEntry> =
        if (oldestFirst) entries.sortedBy(LibraryEntry::savedAt) else entries.sortedByDescending(LibraryEntry::savedAt)
}

internal val materialFormats = listOf("Фото", "Видео", "Reels", "Карусель", "Статья", "Документ", "Скан", "Ссылка")
internal fun LibraryEntry.filterFormat(): String = when {
    isReel() -> "Reels"
    youtubeVideoId(url) != null -> "Видео"
    else -> format
}
private val noteOptions = listOf("С заметкой", "Без заметки")
internal const val SortNewest = "Сначала новое"
internal const val SortOldest = "Сначала старое"

@Composable
internal fun MaterialFiltersSheet(
    draft: MaterialFilters,
    scopeLabel: String,
    count: Int?,
    scopedEntries: List<LibraryEntry>,
    aliases: TagAliases,
    tagsExpanded: Boolean,
    onToggleTags: () -> Unit,
    onRenameTag: (String, String) -> Unit,
    onResetCatalog: () -> Unit,
    hasSections: Boolean,
    onChange: (MaterialFilters) -> Unit,
    onOpen: (String) -> Unit,
    onApply: () -> Unit,
    onClose: () -> Unit,
    hiddenLegacyTags: Set<String> = emptySet(),
    tagCatalog: TagCatalogPreferences = TagCatalogPreferences(),
    onChangeCatalogTag: (String, Boolean) -> Unit = { _, _ -> },
    onHideAutoTag: (String) -> Unit = {},
) {
    var periodExpanded by rememberSaveable { mutableStateOf(false) }
    CompositionLocalProvider(LocalRippleConfiguration provides null) {
        RecoverySheet(onDismiss = onClose) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).imePadding().testTag("material-filters")) {
                RecoverySheetHeader("Фильтры материалов", "Закрыть фильтры", onClose)
                if (scopeLabel.isNotBlank()) {
                    Text(scopeLabel, Modifier.padding(bottom = 8.dp), fontSize = 13.sp, color = HubPalette.Muted)
                }
                val formatScope = remember(draft.from, draft.to, draft.tags, draft.notes, draft.section, scopedEntries, aliases) {
                    draft.copy(formats = emptyList()).matching(scopedEntries, aliases)
                }
                val totals = remember(formatScope) { formatScope.groupingBy { it.filterFormat() }.eachCount() }
                val noteScope = remember(draft.from, draft.to, draft.tags, draft.formats, draft.section, scopedEntries, aliases) {
                    draft.copy(notes = emptyList()).matching(scopedEntries, aliases)
                }
                val withNote = remember(noteScope) { noteScope.count { it.note.isNotBlank() } }
                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        FilterHeading("Формат", "grid2")
                        BoxWithConstraints(Modifier.fillMaxWidth()) {
                            val fontScale = LocalDensity.current.fontScale
                            val perRow = when {
                                fontScale > 1.35f -> 2
                                maxWidth >= 560.dp -> 8
                                else -> 4
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                materialFormats.chunked(perRow).forEach { group ->
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        group.forEach { format ->
                                            val marked = format in draft.formats
                                            val shape = RoundedCornerShape(12.dp)
                                            Column(Modifier.weight(1f).heightIn(min = 66.dp).clip(shape)
                                                .background(if (marked) HubPalette.Selected else HubPalette.Background)
                                                .border(1.dp, if (marked) HubPalette.Accent else HubPalette.Border, shape)
                                                .testTag("filter-format-$format")
                                                .clickable(role = Role.Button) {
                                                    val next = if (marked) draft.formats - format else draft.formats + format
                                                    onChange(draft.copy(formats = next))
                                                }.semantics { selected = marked }.padding(vertical = 5.dp, horizontal = 2.dp),
                                                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                                Glyph(filterChoiceIcons[format] ?: "video", HubPalette.Accent, 20.dp, active = marked)
                                                Text(format, fontSize = 11.sp, lineHeight = 13.sp, fontWeight = FontWeight.Medium,
                                                    textAlign = TextAlign.Center, color = HubPalette.Ink)
                                                Text((totals[format] ?: 0).toString(), Modifier.testTag("filter-count-$format"), fontSize = 10.sp, lineHeight = 12.sp,
                                                    color = HubPalette.Muted)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if ((totals["Текст"] ?: 0) > 0) Text("Текстовые материалы доступны в поиске",
                        Modifier.padding(horizontal = 4.dp), color = HubPalette.Muted, fontSize = 11.sp)
                    FacetBand("Период", "calendar", horizontal = true, trailing = {
                        CatalogBareIcon(if (periodExpanded) "up" else "down",
                            if (periodExpanded) "Свернуть календарь" else "Раскрыть календарь",
                            tag = "filter-period-toggle") { periodExpanded = !periodExpanded }
                    }) {
                        FilterOption("Все время", active = draft.from == null && draft.to == null) {
                            onChange(draft.copy(from = null, to = null))
                        }
                        val today = java.time.LocalDate.now()
                        CalendarPreset.entries.forEach { preset ->
                            val (from, to) = preset.range(today)
                            FilterOption(preset.label, active = draft.from == from && draft.to == to) {
                                onChange(draft.copy(from = from, to = to))
                            }
                        }
                        val custom = draft.from != null && CalendarPreset.entries.none { it.range(today) == (draft.from to draft.to) }
                        FilterOption(if (custom) filterPeriod(draft.from, draft.to) else "Диапазон", active = custom) {
                            periodExpanded = !periodExpanded
                        }
                    }
                    if (periodExpanded) InlinePeriodCalendar(draft, onChange)
                    FacetBand("Заметки", "document") {
                        FilterOption("Все (${noteScope.size})", active = draft.notes.isEmpty()) { onChange(draft.copy(notes = emptyList())) }
                        noteOptions.forEachIndexed { index, value ->
                            val total = if (index == 0) withNote else noteScope.size - withNote
                            FilterOption("$value ($total)", active = draft.notes == listOf(value)) {
                                onChange(draft.copy(notes = if (draft.notes == listOf(value)) emptyList() else listOf(value)))
                            }
                        }
                    }
                    MaterialSortControl(draft.oldestFirst) { onChange(draft.copy(sort = it)) }
                    val selectedTags = aliases.display(draft.tags)
                    InlineTagFilters(scopedEntries, aliases, selectedTags,
                        onSelect = { onChange(draft.copy(tags = it)) }, onRename = onRenameTag,
                        onManage = { onOpen("Управление тегами") }, hiddenLegacyTags = hiddenLegacyTags,
                        automaticExpanded = tagsExpanded, onToggleAutomatic = onToggleTags,
                        tagCatalog = tagCatalog, onChangeCatalogTag = onChangeCatalogTag, onHideAutoTag = onHideAutoTag)
                    if (scopeLabel.isNotBlank()) TextButton(onClick = onResetCatalog) { Text("Сбросить область каталога") }
                    if (hasSections) FilterSummaryRow("Разделы", "folder", draft.section?.ifBlank { "Без раздела" } ?: "Все разделы") { onOpen("Разделы") }
                }
                HorizontalDivider(color = HubPalette.Border)
                val fontLarge = LocalDensity.current.fontScale >= 1.3f
                val applyLabel = if (count == null) "Показать" else "Показать $count"
                if (fontLarge) {
                    TextButton(onClick = { onChange(MaterialFilters()) }, enabled = draft != MaterialFilters(),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Сбросить") }
                    HubPrimaryButton(applyLabel, onApply, Modifier.fillMaxWidth().filterApplySemantics())
                } else {
                    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { onChange(MaterialFilters()) }, enabled = draft != MaterialFilters(),
                            modifier = Modifier.heightIn(min = 48.dp)) { Text("Сбросить") }
                        HubPrimaryButton(applyLabel, onApply, Modifier.weight(1f).filterApplySemantics())
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
        }
    }
}

private fun Modifier.filterApplySemantics() = testTag("apply-material-filters")
    .semantics { liveRegion = LiveRegionMode.Polite }

@Composable
private fun FilterHeading(title: String, icon: String) {
    Row(Modifier.padding(start = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Glyph(icon, HubPalette.Accent, 15.dp)
        Text(title, Modifier.semantics { heading() }, color = HubPalette.Ink,
            fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun FacetBand(
    title: String,
    icon: String,
    horizontal: Boolean = false,
    trailing: @Composable (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        if (trailing == null) FilterHeading(title, icon)
        else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { FilterHeading(title, icon) }
            trailing()
        }
        if (horizontal) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup()
                .testTag("filter-period-rail"), horizontalArrangement = Arrangement.spacedBy(6.dp)) { content() }
        } else {
            FlowRow(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) { content() }
        }
    }
}

@Composable
internal fun FilterOption(label: String, active: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    Box(modifier.defaultMinSize(minWidth = HubDimensions.TouchTarget, minHeight = HubDimensions.TouchTarget)
        .selectable(active, role = Role.RadioButton, onClick = onClick), contentAlignment = Alignment.Center) {
        Text(label, Modifier.padding(vertical = 3.dp)
            .background(if (active) HubPalette.Selected else HubPalette.Surface, shape)
            .border(1.dp, if (active) HubPalette.Accent else HubPalette.Border, shape)
            .padding(horizontal = 11.dp, vertical = 7.dp),
            color = if (active) HubPalette.Accent else HubPalette.Ink,
            style = HubType.Metadata.copy(fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium),
            textAlign = TextAlign.Center)
    }
}

@Composable
private fun MaterialSortControl(oldestFirst: Boolean, onSelect: (String) -> Unit) {
    FacetBand("Сортировка", "sort") {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterOption("Новое", !oldestFirst, Modifier.weight(1f)) { onSelect(SortNewest) }
            FilterOption("Старое", oldestFirst, Modifier.weight(1f)) { onSelect(SortOldest) }
        }
    }
}

@Composable
private fun FilterSummaryRow(label: String, icon: String, value: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.Button, onClick = onClick)
        .padding(horizontal = 12.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Glyph(icon, HubPalette.Accent, 19.dp)
        Column(Modifier.weight(1f)) {
            Text(label, fontSize = 14.sp, color = HubPalette.Ink, fontWeight = FontWeight.Medium)
            Text(value, color = HubPalette.Muted, fontSize = 12.sp, maxLines = 2,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        Glyph("next", HubPalette.Muted, 15.dp)
    }
}

private fun filterPeriod(from: Long?, to: Long?): String {
    val dateFormat = DateTimeFormatter.ofPattern("dd.MM.yyyy").withZone(ZoneOffset.UTC)
    return listOfNotNull(from, to?.takeUnless { it == from })
        .joinToString(" – ") { dateFormat.format(Instant.ofEpochMilli(it)) }
        .ifEmpty { "За всё время" }
}
