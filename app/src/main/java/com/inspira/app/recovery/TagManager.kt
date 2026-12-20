package com.inspira.app.recovery

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class TagCatalogPage(val title: String) {
    Confirmed("Мои теги"), Legacy("Ранее добавленные"), Aliases("Объединения"),
}

@Composable
internal fun TagManager(entries: List<LibraryEntry>, store: LibraryStore, onClose: () -> Unit) {
    val aliases by store.tagAliases.collectAsState()
    val hiddenLegacy by store.hiddenLegacyTagKeys.collectAsState()
    val tagCatalog by store.tagCatalog.collectAsState()
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    var chosen by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var target by rememberSaveable { mutableStateOf("") }
    var preview by rememberSaveable { mutableStateOf<String?>(null) }
    var pageName by rememberSaveable { mutableStateOf(TagCatalogPage.Confirmed.name) }
    var newTag by rememberSaveable { mutableStateOf<String?>(null) }
    var onlyUnused by rememberSaveable { mutableStateOf(false) }
    var cleanupOpen by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var lastMerge by remember { mutableStateOf<Pair<TagAliases, TagAliases>?>(null) }
    val page = TagCatalogPage.valueOf(pageName)
    val (manual, automatic) = remember(entries, aliases, hiddenLegacy) { catalogTagsByOrigin(entries, aliases, hiddenLegacy) }
    val counts = remember(entries, aliases) { tagUsageCounts(entries, aliases) }
    val groups = remember(aliases) { aliases.rules.entries.groupBy({ it.value }, { it.key }) }
    val names = when (page) {
        TagCatalogPage.Confirmed -> tagCatalog.ownTags(manual, aliases)
        TagCatalogPage.Legacy -> automatic
        TagCatalogPage.Aliases -> alphabeticalTags(groups.keys.toList())
    }
    val visible = remember(names, counts, query, aliases, onlyUnused) {
        val key = tagKey(query)
        names.filter { aliases.matches(it, key) && (!onlyUnused || tagKey(it) !in counts) }
    }
    val suggestions = remember(names, page) {
        if (page == TagCatalogPage.Aliases) emptyList() else suggestedTagMerges(names)
    }
    val cleanup = remember(entries, aliases, hiddenLegacy, cleanupOpen) {
        if (cleanupOpen) legacyTagCleanupCandidates(entries, aliases, hiddenLegacy) else emptyList()
    }
    fun resetSelection() {
        chosen = emptyList()
        preview = null
        error = null
    }
    fun <T> save(action: () -> T, onSaved: (T) -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                onSaved(withContext(Dispatchers.IO) { action() })
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e.message ?: "Не удалось применить изменение" }
            finally { busy = false }
        }
    }
    val close = {
        when {
            newTag != null -> { newTag = null; error = null }
            cleanupOpen -> { cleanupOpen = false; error = null }
            preview != null -> { preview = null; error = null }
            else -> onClose()
        }
    }
    RecoverySheet(onDismiss = close, busy = busy) {
        Column(Modifier.fillMaxWidth().padding(horizontal = HubDimensions.PagePadding).imePadding().testTag("tag-manager")) {
            RecoverySheetHeader(when {
                newTag != null -> "Добавить тег"
                cleanupOpen -> "Очистка каталога"
                preview == "split" -> "Разъединить теги"
                preview != null -> if (chosen.size == 1) "Переименовать тег" else "Объединить теги"
                else -> "Управление тегами"
            }, if (newTag != null || cleanupOpen || preview != null) "Назад к тегам" else "Закрыть управление тегами", close, busy)
            if (newTag != null) {
                val label = cleanTags(listOfNotNull(newTag)).singleOrNull().orEmpty()
                HubSearchField(newTag.orEmpty(), { newTag = it.take(80) }, "Название тега", enabled = !busy)
                HubPrimaryButton("Сохранить тег", onClick = {
                    save({ store.setCatalogTag(label, true) }) { query = label; newTag = null }
                }, enabled = label.isNotBlank(), busy = busy)
            } else if (cleanupOpen) {
                Text("Служебные теги прежних импортов можно скрыть в каталоге. Восстановление доступно здесь же.", style = HubType.Body)
                LazyColumn(Modifier.weight(1f, fill = false).testTag("tag-cleanup-preview")) {
                    if (cleanup.isEmpty()) item { Text("Нет служебных тегов для скрытия", Modifier.padding(vertical = 8.dp)) }
                    items(cleanup, key = ::tagKey) { name -> TagManagerLabel(name, counts[tagKey(name)] ?: 0) }
                }
                if (cleanup.isNotEmpty()) {
                    HubPrimaryButton("Скрыть теги · ${cleanup.size}", onClick = {
                        val keys = cleanup.mapTo(hashSetOf(), ::tagKey)
                        save({ store.setLegacyTagVisibility(keys, hidden = true) }) { }
                    }, busy = busy)
                }
                if (hiddenLegacy.isNotEmpty()) TextButton(onClick = {
                    val keys = hiddenLegacy
                    save({ store.setLegacyTagVisibility(keys, hidden = false) }) { }
                }, enabled = !busy) { Text("Восстановить скрытые · ${hiddenLegacy.size}") }
            } else if (preview != null) {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    chosen.forEach { TagManagerLabel(it, counts[tagKey(it)] ?: 0) }
                    if (preview == "split") {
                        Text(groups[chosen.singleOrNull()].orEmpty().joinToString(", "), style = HubType.Body,
                            color = HubPalette.Muted, modifier = Modifier.padding(vertical = 8.dp))
                    } else {
                        HubSearchField(target, { target = it.take(80) }, "Итоговое название", enabled = !busy)
                        val name = cleanTags(listOf(target)).singleOrNull().orEmpty()
                        if (chosen.none { tagKey(it) == tagKey(name) } && names.any { tagKey(it) == tagKey(name) }) {
                            Text("Тег «$name» уже существует. Выбранные теги войдут в его группу.",
                                style = HubType.Metadata, color = HubPalette.Muted, modifier = Modifier.padding(vertical = 6.dp))
                        }
                    }
                }
                HubPrimaryButton(if (preview == "split") "Разъединить" else "Применить", onClick = {
                    if (preview == "split") save({ store.removeTagAliases(chosen.single()) }) { lastMerge = null; resetSelection() }
                    else {
                        val variants = chosen
                        val label = target.trim().replace(Regex("\\s+"), " ")
                        save({ store.mergeTagsAsAliases(variants, label) }) { previous ->
                            lastMerge = previous.takeIf { it.first.rules != it.second.rules }
                            resetSelection()
                        }
                    }
                }, enabled = preview == "split" || cleanTags(listOf(target)).isNotEmpty(), busy = busy)
            } else {
                HubSearchField(query, { query = it.take(128) }, "Найти тег или вариант", enabled = !busy)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    TagCatalogPage.entries.forEach { item ->
                        FilterOption(item.title, page == item, Modifier.weight(1f)) {
                            pageName = item.name
                            onlyUnused = false
                            resetSelection()
                        }
                    }
                }
                if (page == TagCatalogPage.Confirmed) {
                    TextButton(onClick = { error = null; newTag = query.take(80) }, enabled = !busy) {
                        Text("Добавить тег")
                    }
                }
                if (page == TagCatalogPage.Aliases) {
                    FilterOption("Без материалов", onlyUnused) { onlyUnused = !onlyUnused }
                }
                if (page == TagCatalogPage.Legacy) {
                    TextButton(onClick = { cleanupOpen = true; resetSelection() }, enabled = !busy) { Text("Очистка каталога") }
                }
                LazyColumn(Modifier.weight(1f, fill = false).testTag("tag-manager-list")) {
                    if (query.isBlank() && suggestions.isNotEmpty()) {
                        item { Text("Возможные синонимы", Modifier.padding(top = 8.dp), style = HubType.CardTitle) }
                        items(suggestions, key = { "merge:${it.first}" }) { (label, variants) ->
                            PostAction("stack", "$label · ${variants.joinToString(", ")}") {
                                chosen = variants
                                target = label
                                preview = "merge"
                            }
                        }
                        item { HorizontalDivider(Modifier.padding(vertical = 4.dp), color = HubPalette.Border) }
                    }
                    items(visible, key = { "tag:${tagKey(it)}" }) { name ->
                        if (page == TagCatalogPage.Aliases) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.weight(1f)) { TagManagerLabel(name, counts[tagKey(name)] ?: 0) }
                                HubIcon("undo", "Разъединить $name", {
                                    chosen = listOf(name)
                                    preview = "split"
                                }, enabled = !busy)
                            }
                        } else {
                            val checked = name in chosen
                            Row(Modifier.fillMaxWidth().heightIn(min = HubDimensions.TouchTarget)
                                .toggleable(checked, enabled = !busy, role = Role.Checkbox) {
                                    chosen = if (it) chosen + name else chosen - name
                                }, verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked, onCheckedChange = null, modifier = Modifier.padding(horizontal = 10.dp), enabled = !busy)
                                TagManagerLabel(name, counts[tagKey(name)] ?: 0)
                            }
                        }
                    }
                    if (visible.isEmpty()) item {
                        Text(if (onlyUnused) "Нет объединений без материалов" else "Теги не найдены", Modifier.padding(vertical = 10.dp))
                    }
                }
                if (chosen.isNotEmpty()) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Выбрано · ${chosen.size}", Modifier.weight(1f), style = HubType.Metadata)
                    TextButton(onClick = ::resetSelection, enabled = !busy) { Text("Снять выбор") }
                    HubIcon("edit", if (chosen.size == 1) "Переименовать" else "Объединить", {
                        target = chosen.first()
                        preview = "merge"
                    }, enabled = !busy)
                    if (chosen.size == 1 && page != TagCatalogPage.Aliases) {
                        val tag = chosen.single()
                        HubIcon("trash", if (page == TagCatalogPage.Confirmed) "Убрать из списка" else "Скрыть тег", {
                            save({
                                if (page == TagCatalogPage.Confirmed) store.setCatalogTag(tag, false)
                                else store.setLegacyTagVisibility(setOf(tag), true)
                            }) { resetSelection() }
                        }, enabled = !busy)
                    }
                }
                val undo = lastMerge
                if (undo != null) TextButton(onClick = {
                    save({ store.restoreTagAliases(undo.second, undo.first) }) { restored ->
                        lastMerge = null
                        if (!restored) error = "Правила изменились. Последнее объединение не отменено."
                    }
                }, enabled = !busy) { Text("Отменить последнее изменение") }
            }
            error?.let { Text(it, color = HubPalette.Danger, style = HubType.Metadata) }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun TagManagerLabel(name: String, count: Int) {
    Row(Modifier.fillMaxWidth().heightIn(min = HubDimensions.TouchTarget), verticalAlignment = Alignment.CenterVertically) {
        Text(name, Modifier.weight(1f), style = HubType.Body, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(materialCount(count), Modifier.padding(horizontal = 8.dp), style = HubType.Metadata, color = HubPalette.Muted)
    }
}
