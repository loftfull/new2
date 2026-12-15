package com.inspira.app.recovery

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun TopicSectionsSheet(
    topic: String,
    sections: List<TopicSection>,
    selected: String?,
    onClose: () -> Unit,
    onFilter: (String?) -> Unit,
    onEdit: (String?) -> Unit,
) {
    RecoverySheet(onDismiss = onClose) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp)) {
            RecoverySheetHeader("Разделы", "Закрыть разделы", onClose)
            Text(topic, color = HubPalette.Muted, fontSize = 14.sp)
            PostAction("add", "Создать раздел") { onEdit(null) }
            LazyColumn(Modifier.heightIn(max = 460.dp).fillMaxWidth()) {
                item {
                    SectionFilterRow("Все разделы", selected == null) { onFilter(null) }
                    SectionFilterRow("Без раздела", selected == UnassignedSection) { onFilter(UnassignedSection) }
                }
                items(sections, key = { topicSectionKey(it.name) }) { item ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        SectionFilterRow(item.name, selected?.let(::topicSectionKey) == topicSectionKey(item.name),
                            Modifier.weight(1f), detail = materialCount(item.count)) { onFilter(item.name) }
                        HubIcon("edit", "Изменить раздел «${item.name}»", { onEdit(item.name) })
                    }
                }
            }
        }
    }
}

@Composable private fun SectionFilterRow(name: String, selected: Boolean, modifier: Modifier = Modifier, detail: String? = null, onClick: () -> Unit) {
    Row(modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp)
        .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Glyph(if (selected) "check" else "folder", HubPalette.Accent, 18.dp)
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(name, color = HubPalette.Ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (detail != null) Text(detail, color = HubPalette.Muted, fontSize = 12.sp)
        }
    }
}

@Composable
internal fun TopicSectionEditor(
    topic: String,
    initialName: String?,
    entries: List<LibraryEntry>,
    busy: Boolean,
    error: String?,
    onClose: () -> Unit,
    onSave: (String, Set<String>) -> Unit,
) {
    var name by rememberSaveable(topic, initialName) { mutableStateOf(initialName.orEmpty()) }
    var selected by rememberSaveable(topic, initialName) {
        mutableStateOf<List<String>>(if (initialName == null) emptyList() else entries.filter { matchesTopicSection(it, initialName) }.map { it.id })
    }
    var query by rememberSaveable(topic, initialName) { mutableStateOf("") }
    val rows = remember(entries, query) {
        entries.filter { query.isBlank() || it.readerTitle.contains(query.trim(), ignoreCase = true) }
    }
    RecoverySheet(onDismiss = onClose, busy = busy) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            RecoverySheetHeader(if (initialName == null) "Создать раздел" else "Изменить раздел", "Закрыть редактор раздела", onClose, busy)
            Text(topic, color = HubPalette.Muted, fontSize = 13.sp)
            OutlinedTextField(name, { name = it.take(80) }, Modifier.fillMaxWidth(), enabled = !busy,
                label = { Text("Название раздела") }, singleLine = true)
            if (entries.size >= 8) OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(),
                label = { Text("Найти материал") }, singleLine = true)
            Text("Выбрано · ${selected.size}", color = HubPalette.Muted, fontSize = 13.sp)
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 400.dp).weight(1f, fill = false).testTag("topic-section-materials")) {
                items(rows, key = LibraryEntry::id) { entry ->
                    val checked = entry.id in selected
                    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp)
                        .toggleable(checked, enabled = !busy, role = Role.Checkbox) {
                            selected = if (it) selected + entry.id else selected - entry.id
                        }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked, onCheckedChange = null, enabled = !busy, modifier = Modifier.padding(horizontal = 12.dp))
                        Column(Modifier.weight(1f).padding(vertical = 4.dp, horizontal = 4.dp)) {
                            Text(entry.readerTitle, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            entry.topicSection?.let { Text(it, fontSize = 12.sp, color = HubPalette.Muted) }
                        }
                    }
                }
                if (rows.isEmpty()) item { Text("Материалы не найдены", color = HubPalette.Muted) }
            }
            error?.let { Text(it, color = HubPalette.Danger, fontSize = 13.sp) }
            Button(onClick = { onSave(name, selected.toSet()) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                enabled = !busy && name.isNotBlank() && (selected.isNotEmpty() || initialName != null)) {
                Text(if (busy) "Сохраняется…" else "Сохранить раздел")
            }
        }
    }
}
