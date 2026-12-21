package com.inspira.app.recovery

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

private const val SourceSearchThreshold = 16

@Composable
internal fun SourceExpansionPanel(
    sources: List<CatalogSource>,
    pinned: List<String>,
    selected: String?,
    shape: SourceIconShape,
    managing: Boolean,
    onManage: (Boolean) -> Unit,
    onSelect: (String) -> Unit,
    onPinned: (List<String>) -> Unit,
    onAppearance: () -> Unit,
) {
    val unpinned = remember(sources, pinned) {
        sources.distinctBy(CatalogSource::key)
            .filter { it.key != ALL_CATALOG_SOURCES && it.key !in pinned }
    }
    val panelShape = RoundedCornerShape(18.dp)
    Column(Modifier.fillMaxWidth().clip(panelShape).background(HubPalette.Surface)
        .testTag("source-expansion-panel").padding(horizontal = 8.dp, vertical = 4.dp)) {
        if (managing) {
            SourceManagement(unpinned, pinned, shape, onDone = { onManage(false) }, onPinned = onPinned, onAppearance = onAppearance)
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Другие источники", Modifier.weight(1f).padding(start = 4.dp).semantics { heading() },
                    style = HubType.CardTitle, color = HubPalette.Ink)
                TextButton(onClick = { onManage(true) },
                    modifier = Modifier.heightIn(min = HubDimensions.TouchTarget).testTag("source-manage-open")) {
                    Text("Настроить", style = HubType.Metadata)
                }
            }
            SourceExpansionGrid(unpinned, selected, shape, onSelect)
        }
    }
}

@Composable
private fun SourceExpansionGrid(
    sources: List<CatalogSource>, selected: String?, shape: SourceIconShape, onSelect: (String) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val searchable = sources.size >= SourceSearchThreshold
    if (searchable) HubSearchField(query, { query = it.take(128) }, "Найти источник",
        Modifier.testTag("source-expansion-search"))
    val visible = remember(sources, query, searchable) {
        if (searchable) filterSourceChoices(sources, query) else sources
    }
    if (visible.isEmpty()) {
        val message = if (sources.isEmpty()) "Других источников пока нет" else "Источники не найдены"
        Text(message, Modifier.padding(horizontal = 4.dp, vertical = 10.dp), style = HubType.Body, color = HubPalette.Muted)
        return
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val fontScale = LocalDensity.current.fontScale
        val columns = when {
            fontScale >= 1.9f && maxWidth < 336.dp -> 2
            fontScale >= 1.65f || maxWidth < 256.dp -> 3
            maxWidth >= 360.dp && fontScale <= 1.25f -> 5
            else -> 4
        }
        LazyVerticalGrid(columns = GridCells.Fixed(columns),
            modifier = Modifier.fillMaxWidth().heightIn(max = 230.dp).selectableGroup().testTag("source-expansion-grid"),
            verticalArrangement = Arrangement.spacedBy(2.dp)) {
            items(visible, key = CatalogSource::key) { source ->
                val label = catalogSourceName(source.key)
                val active = selected == source.key
                val itemShape = RoundedCornerShape(HubDimensions.FieldRadius)
                Column(Modifier.fillMaxWidth().heightIn(min = HubDimensions.TouchTarget).clip(itemShape)
                    .selectable(active, role = Role.RadioButton) { onSelect(source.key) }
                    .testTag("source-expansion-${source.key}").semantics {
                        contentDescription = label
                        stateDescription = "В профиле: ${materialCount(source.count)}"
                    }.padding(horizontal = 3.dp, vertical = 5.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)) {
                    OrbitSourceBadge(source.key, active = active, shape = shape, modifier = Modifier.size(36.dp))
                    Text(label, style = HubType.Metadata, color = if (active) HubPalette.Accent else HubPalette.Ink,
                        maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                        modifier = Modifier.clearAndSetSemantics { })
                }
            }
        }
    }
}

@Composable
private fun SourceManagement(
    sources: List<CatalogSource>,
    pinned: List<String>,
    shape: SourceIconShape,
    onDone: () -> Unit,
    onPinned: (List<String>) -> Unit,
    onAppearance: () -> Unit,
) {
    var replacement by rememberSaveable { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    val replacing = replacement
    Column(Modifier.fillMaxWidth().testTag("source-management")) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(if (replacing == null) "Управление источниками" else "Заменить закреплённый",
                Modifier.weight(1f).padding(start = 4.dp).semantics { heading() },
                style = HubType.CardTitle, color = HubPalette.Ink)
            TextButton(onClick = if (replacing == null) onDone else { { replacement = null } },
                modifier = Modifier.heightIn(min = HubDimensions.TouchTarget)
                    .testTag(if (replacing == null) "source-manage-done" else "source-replace-cancel")) {
                Text(if (replacing == null) "Готово" else "Отмена", style = HubType.Metadata)
            }
        }
        if (replacing != null) {
            Text("Выберите, какое закрепление заменить на «${catalogSourceName(replacing)}».",
                Modifier.padding(start = 4.dp, end = 4.dp, bottom = 6.dp), style = HubType.Body, color = HubPalette.Muted)
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 264.dp).testTag("source-replacement-options")) {
                items(pinned, key = { it }) { key ->
                    SourceManagementRow(key, shape) {
                        SourceManagementAction("next", "Заменить ${catalogSourceName(key)}", "source-replace-$key") {
                            if (pinned.size >= CatalogPinLimit && replacing !in pinned) {
                                onPinned(pinned.map { if (it == key) replacing else it })
                            }
                            replacement = null
                        }
                    }
                }
            }
            return
        }

        val searchable = sources.size >= SourceSearchThreshold
        if (searchable) HubSearchField(query, { query = it.take(128) }, "Найти источник",
            Modifier.testTag("source-management-search"))
        val visible = remember(sources, query, searchable) {
            if (searchable) filterSourceChoices(sources, query) else sources
        }
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 264.dp).testTag("source-management-list")) {
            item(key = "pinned-heading") {
                Text("Закреплены · ${pinned.size} из $CatalogPinLimit", Modifier.padding(horizontal = 4.dp, vertical = 6.dp)
                    .semantics { heading() }, style = HubType.Metadata, color = HubPalette.Muted)
            }
            items(pinned, key = { "pinned:$it" }) { key ->
                val position = pinned.indexOf(key)
                val label = catalogSourceName(key)
                SourceManagementRow(key, shape, Modifier.animateItem()) {
                    SourceManagementAction("up", "Поднять $label", "source-move-up-$key", enabled = position > 0) {
                        onPinned(moveSourcePin(pinned, position, position - 1))
                    }
                    SourceManagementAction("down", "Опустить $label", "source-move-down-$key", enabled = position < pinned.lastIndex) {
                        onPinned(moveSourcePin(pinned, position, position + 1))
                    }
                    SourceManagementAction("close", "Открепить $label", "source-unpin-$key") { onPinned(pinned - key) }
                }
            }
            if (visible.isNotEmpty()) item(key = "more-heading") {
                Text("Доступные источники", Modifier.padding(horizontal = 4.dp, vertical = 6.dp)
                    .semantics { heading() }, style = HubType.Metadata, color = HubPalette.Muted)
            }
            items(visible, key = { "other:${it.key}" }) { source ->
                val key = source.key
                SourceManagementRow(key, shape) {
                    val label = catalogSourceName(key)
                    SourceManagementAction("pin", "Закрепить $label", "source-pin-$key") {
                        if (pinned.size < CatalogPinLimit) onPinned(pinned + key) else replacement = key
                    }
                }
            }
            if (visible.isEmpty() && searchable && query.isNotBlank()) item(key = "empty-search") {
                Text("Источники не найдены", Modifier.padding(8.dp), style = HubType.Body, color = HubPalette.Muted)
            }
        }
        HorizontalDivider(color = HubPalette.Soft)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onAppearance,
                modifier = Modifier.weight(1f).heightIn(min = HubDimensions.TouchTarget).testTag("source-appearance")) {
                Text("Внешний вид", style = HubType.Metadata, textAlign = TextAlign.Center)
            }
            TextButton(onClick = { onPinned(defaultCatalogPins) }, enabled = pinned != defaultCatalogPins,
                modifier = Modifier.weight(1f).heightIn(min = HubDimensions.TouchTarget).testTag("source-pins-reset")) {
                Text("Стандартный порядок", style = HubType.Metadata, textAlign = TextAlign.Center)
            }
        }
    }
}

private fun filterSourceChoices(sources: List<CatalogSource>, query: String): List<CatalogSource> {
    val term = query.trim()
    return sources.filter { catalogSourceName(it.key).contains(term, ignoreCase = true) || it.key.contains(term, ignoreCase = true) }
}

private fun moveSourcePin(pinned: List<String>, from: Int, to: Int): List<String> =
    pinned.toMutableList().apply { add(to, removeAt(from)) }

@Composable
private fun SourceManagementRow(key: String, shape: SourceIconShape, modifier: Modifier = Modifier, actions: @Composable () -> Unit) {
    val label = catalogSourceName(key)
    BoxWithConstraints(modifier.fillMaxWidth().padding(start = 4.dp)) {
        val large = LocalDensity.current.fontScale >= 1.65f && maxWidth < 360.dp
        val identity: @Composable (Modifier) -> Unit = { modifier ->
            Row(modifier.heightIn(min = HubDimensions.TouchTarget), horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                OrbitSourceBadge(key, active = false, shape = shape, modifier = Modifier.size(36.dp))
                Text(label, Modifier.weight(1f), style = HubType.Body, color = HubPalette.Ink,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        if (large) Column {
            identity(Modifier.fillMaxWidth())
            Row(Modifier.align(Alignment.End), verticalAlignment = Alignment.CenterVertically) { actions() }
        } else Row(verticalAlignment = Alignment.CenterVertically) {
            identity(Modifier.weight(1f))
            Row(verticalAlignment = Alignment.CenterVertically) { actions() }
        }
    }
}

@Composable
private fun SourceManagementAction(glyph: String, label: String, tag: String, enabled: Boolean = true, onClick: () -> Unit) {
    Box(Modifier.size(HubDimensions.TouchTarget).clip(RoundedCornerShape(HubDimensions.FieldRadius))
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .semantics { contentDescription = label }.testTag(tag), contentAlignment = Alignment.Center) {
        Glyph(glyph, if (enabled) HubPalette.Accent else HubPalette.Border, 18.dp)
    }
}
