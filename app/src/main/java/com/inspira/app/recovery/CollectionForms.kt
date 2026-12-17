package com.inspira.app.recovery

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun CollectionForm(
    store: LibraryStore,
    entries: List<LibraryEntry>,
    collections: List<LibraryCollection>,
    parentId: String?,
    materialId: String?,
    editing: LibraryCollection?,
    selectedCollections: Set<String> = emptySet(),
    shownCollections: Set<String> = emptySet(),
    onClose: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val initial = editing?.settings?.rule ?: CollectionRule()
    var name by rememberSaveable { mutableStateOf(editing?.name.orEmpty()) }
    var smart by rememberSaveable { mutableStateOf(editing != null) }
    var topic by rememberSaveable { mutableStateOf(initial.topic) }
    var source by rememberSaveable { mutableStateOf(initial.source) }
    var format by rememberSaveable { mutableStateOf(initial.format) }
    var tag by rememberSaveable { mutableStateOf(initial.tag) }
    var favorites by rememberSaveable { mutableStateOf(initial.favoritesOnly) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val rule = CollectionRule(topic, source, format, tag.trim().trimStart('#'), favorites)
    val title = if (editing == null) "Новая коллекция" else "Правила коллекции"
    val byId = remember(collections) { collections.associateBy(LibraryCollection::id) }
    RecoverySheet(onDismiss = onClose, busy = busy) {
        Column(Modifier.fillMaxWidth().imePadding().padding(horizontal = HubDimensions.PagePadding),
            verticalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap)) {
            RecoverySheetHeader(title, "Закрыть форму коллекции", onClose, busy)
            Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap)) {
                if (editing == null) {
                    byId[parentId]?.let { Text("Внутри ${collectionPath(it, byId)}", color = HubPalette.Muted) }
                    OutlinedTextField(name, { name = it.take(120) }, label = { Text("Название") },
                        singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
                    if (materialId == null) CollectionCheck("Умная коллекция", smart, !busy) { smart = it }
                } else Text(editing.name, color = HubPalette.Muted)
                if (smart) {
                    Text("Материалы должны соответствовать всем выбранным условиям.", color = HubPalette.Muted)
                    val topics = remember(entries, initial.topic) { (entries.map { it.topic } + initial.topic).filter(String::isNotBlank).distinct().sorted() }
                    val sources = remember(entries, initial.source) {
                        (catalogSources(entries).map(CatalogSource::key) + initial.source)
                            .filter { it.isNotBlank() && it != ALL_CATALOG_SOURCES }.distinct()
                    }
                    val formats = remember(entries, initial.format) { (entries.map { it.format } + initial.format).filter(String::isNotBlank).distinct().sorted() }
                    CollectionRuleChoice("Тема", topic, topics, !busy) { topic = it }
                    CollectionRuleChoice("Источник", source, sources, !busy, ::catalogSourceLabel) { source = it }
                    CollectionRuleChoice("Формат", format, formats, !busy) { format = it }
                    OutlinedTextField(tag, { tag = it.take(120) }, label = { Text("Тег") },
                        singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
                    CollectionCheck("Только избранное", favorites, !busy) { favorites = it }
                }
                error?.let { Text(it, color = HubPalette.Danger) }
            }
            HubPrimaryButton(if (editing != null) "Сохранить правила" else if (materialId != null) "Создать и добавить" else "Создать",
                enabled = name.isNotBlank() && (!smart || rule.hasCriteria), busy = busy, onClick = {
                    busy = true
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                if (editing == null) store.createCollection(name, materialId, parentId, rule.takeIf { smart },
                                    selectedCollections, shownCollections)
                                else store.setCollectionRule(editing.id, rule)
                            }
                            onClose()
                        } catch (cancelled: CancellationException) { throw cancelled }
                        catch (failure: Exception) { error = failure.message ?: "Не удалось сохранить коллекцию" }
                        finally { busy = false }
                    }
                })
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
internal fun CollectionCheck(text: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    HubSelectionRow(text, checked, onClick = { onChange(!checked) }, multiple = true, enabled = enabled)
}

@Composable
private fun CollectionRuleChoice(label: String, value: String, options: List<String>, enabled: Boolean,
    caption: (String) -> String = { it }, onSelect: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(if (value.isBlank()) label else "$label · ${caption(value)}")
        }
        DropdownMenu(open, { open = false }, modifier = Modifier.heightIn(max = 320.dp)) {
            DropdownMenuItem(text = { Text("Любой вариант") }, onClick = { onSelect(""); open = false })
            options.forEach { item -> DropdownMenuItem(text = { Text(caption(item)) }, onClick = { onSelect(item); open = false }) }
        }
    }
}
