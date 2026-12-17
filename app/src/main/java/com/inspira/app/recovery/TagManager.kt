package com.inspira.app.recovery

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun TagManager(entries: List<LibraryEntry>, store: LibraryStore, onClose: () -> Unit) {
    val aliases by store.tagAliases.collectAsState()
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    var chosen by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var target by rememberSaveable { mutableStateOf("") }
    var editing by rememberSaveable { mutableStateOf(false) }
    var page by rememberSaveable { mutableStateOf(0) }
    val showGroups = page == 2
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val (manual, automatic) = remember(entries, aliases) { catalogTagsByOrigin(entries, aliases) }
    val names = if (page == 1) automatic else manual
    val suggestions = remember(names) { suggestedTagMerges(names) }
    val groups = remember(aliases) { aliases.rules.entries.groupBy({ it.value }, { it.key }) }
    val visible = remember(names, query, aliases) {
        val key = tagKey(query)
        names.filter { aliases.matches(it, key) }
    }
    val visibleGroups = remember(groups, query, aliases) {
        val key = tagKey(query)
        alphabeticalTags(groups.keys.filter { aliases.matches(it, key) })
    }
    fun save(action: () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) { action() }
                chosen = emptyList()
                editing = false
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { error = e.message ?: "Не удалось применить изменение" }
            finally { busy = false }
        }
    }
    RecoverySheet(onDismiss = onClose, busy = busy) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).imePadding().testTag("tag-manager")) {
            RecoverySheetHeader("Управление тегами", "Закрыть управление тегами", onClose, busy)
            HubSearchField(query, { query = it.take(128) }, "Найти тег или вариант", enabled = !busy)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                listOf("Мои теги", "Авто теги", "Объединения").forEachIndexed { index, label ->
                    FilterOption(label, page == index, Modifier.weight(1f)) {
                        page = index
                        chosen = emptyList()
                        editing = false
                    }
                }
            }
            LazyColumn(Modifier.weight(1f, fill = false).heightIn(max = 330.dp)) {
                if (showGroups) {
                    if (groups.isEmpty()) item { Text("Объединений пока нет", Modifier.padding(vertical = 10.dp)) }
                    else if (visibleGroups.isEmpty()) item { Text("Объединения не найдены", Modifier.padding(vertical = 10.dp)) }
                    items(visibleGroups, key = ::tagKey) { label ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(label, fontWeight = FontWeight.SemiBold)
                                Text(groups[label].orEmpty().joinToString(", "), color = HubPalette.Muted, fontSize = 12.sp)
                            }
                            HubIcon("undo", "Разъединить $label", { save { store.removeTagAliases(label) } }, enabled = !busy)
                        }
                    }
                } else {
                    if (query.isBlank() && suggestions.isNotEmpty()) {
                        item { Text("Возможные синонимы", Modifier.padding(top = 8.dp), fontWeight = FontWeight.SemiBold) }
                        items(suggestions, key = { "merge:${it.first}" }) { (label, variants) ->
                            PostAction("stack", "$label · ${variants.joinToString(", ")}") {
                                chosen = variants
                                target = label
                                editing = true
                            }
                        }
                        item { HorizontalDivider(Modifier.padding(vertical = 4.dp), color = HubPalette.Border) }
                    }
                    items(visible, key = { "tag:${tagKey(it)}" }) { name ->
                        val checked = name in chosen
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .toggleable(checked, enabled = !busy && !editing, role = androidx.compose.ui.semantics.Role.Checkbox) {
                                chosen = if (it) chosen + name else chosen - name
                            }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked, null, modifier = Modifier.padding(horizontal = 10.dp), enabled = !busy && !editing)
                            Text(name, Modifier.weight(1f), fontSize = 14.sp)
                        }
                    }
                    if (visible.isEmpty()) item { Text("Теги не найдены", Modifier.padding(vertical = 10.dp)) }
                }
            }
            if (!showGroups && chosen.isNotEmpty()) {
                Text("Выбрано · ${chosen.size}", style = HubType.CardTitle)
                SelectedTagChips(chosen, onRemove = { name -> chosen = chosen - name },
                    enabled = !busy && !editing, removeLabel = "Снять выбор")
                if (editing) {
                    OutlinedTextField(target, { target = it.take(80) }, Modifier.fillMaxWidth(), singleLine = true,
                        enabled = !busy, label = { Text("Итоговое название") })
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(enabled = !busy && target.isNotBlank(), onClick = {
                            val name = target
                            val variants = chosen
                            save { store.mergeTagsAsAliases(variants, name) }
                        }) { Text("Применить") }
                        TextButton(onClick = { editing = false }, enabled = !busy) { Text("Отмена") }
                    }
                } else Button(enabled = !busy, onClick = { target = chosen.first(); editing = true }) {
                    Text(if (chosen.size == 1) "Переименовать" else "Объединить")
                }
            }
            error?.let { Text(it, color = HubPalette.Danger) }
            Spacer(Modifier.height(10.dp))
        }
    }
}
