@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.inspira.app.recovery

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

private const val FilterTagBatchSize = 12

internal fun LazyListScope.filterTagsPanel(
    draft: MaterialFilters,
    availableTags: List<FilterTagOption>?,
    aliases: TagAliases,
    onChange: (MaterialFilters) -> Unit,
    query: String,
    onQueryChange: (String) -> Unit,
) {
    val selected = aliases.display(draft.tags)
    if (availableTags != null && availableTags.isEmpty() && selected.isEmpty()) {
        item(key = "filter-tag-empty-catalog") {
            Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Нет тегов", Modifier.semantics { heading() }, style = HubType.CardTitle, color = HubPalette.Ink)
                Text("У материалов в этом разделе пока нет тегов.", style = HubType.Body, color = HubPalette.Muted)
            }
        }
        return
    }
    val selectedKeys = selected.mapTo(hashSetOf(), ::tagKey)
    val search = tagKey(query)
    val counts = availableTags.orEmpty().associate { tagKey(it.label) to it.count }
    val unselected = availableTags.orEmpty().filter { tagKey(it.label) !in selectedKeys }
    val matches = if (search.isEmpty()) unselected else unselected.filter { aliases.matches(it.label, search) }
    val width = Modifier.fillMaxWidth()
    item(key = "filter-tag-search-field") {
        val focus = LocalFocusManager.current
        HubSearchField(query, { onQueryChange(it.take(128)) }, "Найти тег", width.testTag("filter-tag-search"),
            onSearch = { focus.clearFocus() })
    }
    if (selected.isNotEmpty()) {
        item(key = "filter-tag-selected-header") {
            Text("Выбранные теги", width.semantics { heading() }, style = HubType.CardTitle)
        }
        items(selected.chunked(FilterTagBatchSize), key = { "filter-tag-selected:${tagKey(it.first())}" }) { batch ->
            FlowRow(width, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                batch.forEach { label ->
                    TagChip(label, Modifier.testTag("filter-tag-$label"), picked = true, fitLabel = true,
                        count = availableTags?.let { counts[tagKey(label)] ?: 0 },
                        onClick = { onChange(draft.copy(tags = selected.filterNot { tagKey(it) == tagKey(label) })) })
                }
            }
        }
    }
    if (selected.size > 1) {
        item(key = "filter-tag-match-mode") {
            FlowRow(width.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterOption("Любой из выбранных", draft.tagMatch == FilterTagMatch.Any,
                    Modifier.testTag("filter-tag-match-Any")) { onChange(draft.copy(tagMatch = FilterTagMatch.Any)) }
                FilterOption("Все выбранные", draft.tagMatch == FilterTagMatch.All,
                    Modifier.testTag("filter-tag-match-All")) { onChange(draft.copy(tagMatch = FilterTagMatch.All)) }
            }
        }
    }
    if (matches.isEmpty()) {
        item(key = "filter-tag-empty") {
            val hint = when {
                availableTags == null -> "Обновляем результаты"
                search.isNotEmpty() -> "Теги не найдены"
                selected.isNotEmpty() && !availableTags.isNullOrEmpty() -> "Все доступные теги выбраны"
                else -> "Нет других тегов"
            }
            Text(hint, width, style = HubType.Body, color = HubPalette.Muted)
        }
    } else {
        item(key = "filter-tag-available-header") {
            Text("Доступные теги", width.semantics { heading() }, style = HubType.CardTitle)
        }
        items(matches.chunked(FilterTagBatchSize), key = { "filter-tag-available:${tagKey(it.first().label)}" }) { batch ->
            FlowRow(width, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                batch.forEach { option ->
                    TagChip(option.label, Modifier.testTag("filter-tag-${option.label}"), count = option.count,
                        onClick = { onChange(draft.copy(tags = selected + option.label)) })
                }
            }
        }
    }
}
