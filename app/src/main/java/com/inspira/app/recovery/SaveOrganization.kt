package com.inspira.app.recovery

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal enum class SaveDestination(val label: String) { Topics("Темы"), Collections("Коллекции") }

internal fun generalCollectionTarget(collections: List<LibraryCollection>): Pair<String, LibraryCollection?> {
    val byName = collections.associateBy(LibraryCollection::name)
    for (index in 1..(collections.size + 1)) {
        val name = if (index == 1) GENERAL_COLLECTION_NAME else "$GENERAL_COLLECTION_NAME $index"
        val match = byName[name]
        if (match == null || (match.settings.rule == null && match.settings.parentId == null)) return name to match
    }
    error("Не удалось открыть общую коллекцию")
}

@Composable
internal fun SaveDestinationSelector(destination: SaveDestination, enabled: Boolean, onSelect: (SaveDestination) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).testTag("save-destinations"),
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SaveDestination.entries.forEach { option ->
            CompactChip(option.label, option == destination) { if (enabled) onSelect(option) }
        }
    }
}

internal data class SaveOrganization(
    val destination: SaveDestination,
    val topic: String?,
    val tags: List<String>,
    val collections: Set<String>,
    val newCollection: String?,
) {
    val generalCollection get() = destination == SaveDestination.Collections && collections.isEmpty() && newCollection == null
}

@Composable
internal fun OrganizationRail(
    icon: String,
    label: String,
    summary: String,
    expanded: Boolean,
    enabled: Boolean,
    onToggle: () -> Unit,
    content: @Composable () -> Unit = {},
) {
    OutlinedButton(onClick = onToggle, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = enabled,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
        Glyph(icon, HubPalette.Accent, 18.dp)
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(label)
            Text(summary, color = HubPalette.Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Glyph(if (expanded) "up" else "down", HubPalette.Accent, 16.dp)
    }
    if (expanded) content()
}

@Composable
internal fun TopicChoices(
    topics: List<String>,
    selected: String?,
    enabled: Boolean,
    showAutomatic: Boolean = true,
    onSelect: (String?) -> Unit,
) {
    var adding by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().testTag("organization-topics"),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        HubSearchField(query, { query = it.take(100) }, "Поиск темы", enabled = enabled)
        TextButton(onClick = { adding = !adding }, enabled = enabled) { Text("Новая тема") }
        if (adding) {
            val clean = name.trim()
            val existing = clean.equals("Входящие", true) || clean.equals("Без темы", true) ||
                topics.any { it.equals(clean, true) }
            OutlinedTextField(name, { name = it.take(100) }, Modifier.fillMaxWidth(), label = { Text("Название темы") },
                enabled = enabled, singleLine = true, isError = existing,
                supportingText = if (existing) ({ Text("Такое название уже есть") }) else null)
            TextButton(enabled = enabled && clean.isNotBlank() && !existing, onClick = {
                onSelect(clean)
                name = ""
                adding = false
            }) { Text("Добавить тему") }
        }
        if (query.isBlank()) {
            if (showAutomatic) HubSelectionRow("Автоматически", selected == null, onClick = { onSelect(null) },
                supporting = "Использовать локальные правила", enabled = enabled,
                leading = { Glyph("star", HubPalette.Accent, 24.dp) })
            HubTopicRow("Без темы", selected == "Без темы", onClick = { onSelect("Без темы") }, enabled = enabled)
        }
        val visible = (listOfNotNull(selected) + topics)
            .filter { it.isNotBlank() && it != "Без темы" && it != "Входящие" && it.contains(query.trim(), true) }
            .distinct()
        visible.forEach { option ->
            HubTopicRow(option, selected == option, onClick = { onSelect(option) }, enabled = enabled)
        }
        if (query.isNotBlank() && visible.isEmpty()) Text("Темы не найдены", style = HubType.Body)
    }
}

@Composable
internal fun TopicSectionChoices(
    entries: List<LibraryEntry>,
    topic: String,
    selected: String?,
    enabled: Boolean,
    onSelect: (String?) -> Unit,
) {
    val sections = remember(entries, topic) { topicSections(entries, topic).map(TopicSection::name) }
    val selectedKey = selected?.let(::topicSectionKey)
    val options = remember(sections, selected) {
        (listOfNotNull(selected) + sections).distinctBy(::topicSectionKey)
    }
    var adding by rememberSaveable(topic) { mutableStateOf(false) }
    var name by rememberSaveable(topic) { mutableStateOf("") }
    Text("Раздел", color = HubPalette.Muted, fontSize = 13.sp)
    LazyRow(Modifier.fillMaxWidth().testTag("organization-sections"), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        item { CompactChip("Новый раздел", adding) { if (enabled) adding = !adding } }
        item { CompactChip("Без раздела", selected == null) { if (enabled) { adding = false; onSelect(null) } } }
        items(options, key = ::topicSectionKey) { option ->
            CompactChip(option, selectedKey == topicSectionKey(option)) { if (enabled) { adding = false; onSelect(option) } }
        }
    }
    if (adding) {
        Column(Modifier.fillMaxWidth()) {
            OutlinedTextField(name, { name = it.take(80) }, Modifier.fillMaxWidth(), label = { Text("Название раздела") },
                enabled = enabled, singleLine = true)
            TextButton(enabled = enabled && name.isNotBlank(), onClick = {
                val title = cleanTopicSectionName(name)
                onSelect(sections.firstOrNull { topicSectionKey(it) == topicSectionKey(title) } ?: title)
                name = ""
                adding = false
            }) { Text("Выбрать этот раздел") }
        }
    }
}

internal data class MaterialOrganizationEdit(val topic: String?, val section: String?)

@Composable
internal fun MaterialTopicSheet(
    entry: LibraryEntry,
    entries: List<LibraryEntry>,
    busy: Boolean,
    onClose: () -> Unit,
    savedTopics: List<String> = emptyList(),
    editTitle: Boolean = false,
    error: String? = null,
    onSave: (String?, MaterialOrganizationEdit?) -> Unit,
) {
    val raw = entry.json.text("topic")
    val manual = entry.topic.takeIf {
        entry.json.optBoolean("recoveryTopicEdited") ||
            (raw.isNotBlank() && raw != "Без темы" && !raw.startsWith("Из "))
    }
    val initialTitle = rememberSaveable(entry.id) { entry.readerTitle }
    var title by rememberSaveable(entry.id) { mutableStateOf(initialTitle) }
    var selected by rememberSaveable(entry.id) { mutableStateOf(manual) }
    var section by rememberSaveable(entry.id) { mutableStateOf(entry.topicSection) }
    val availableTopics = remember(entries, entry.topic, savedTopics) {
        (entries.map(LibraryEntry::topic) + entry.topic + savedTopics).distinct().sorted()
    }
    val effectiveTopic = (selected ?: entry.topic.takeIf { selected == manual })?.takeUnless { it == "Без темы" }
    val changedTitle = title.trim().takeIf { editTitle && it != initialTitle }
    val organizationChanged = selected != manual || section != entry.topicSection
    PostActionSheet(if (editTitle) "Редактировать материал" else "Тема материала", onClose, busy = busy) {
        Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (editTitle) {
                OutlinedTextField(title, { title = it.take(500) }, Modifier.fillMaxWidth().testTag("quick-material-title"),
                    label = { Text("Название") }, minLines = 1, maxLines = 3, enabled = !busy)
                Text("Тема", color = HubPalette.Muted, fontSize = 13.sp)
            } else Text(entry.readerTitle, color = HubPalette.Muted, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(selected ?: effectiveTopic, section).joinToString(" · ").ifBlank { "Автоматически" },
                color = HubPalette.Muted, fontSize = 13.sp)
            TopicChoices(availableTopics, selected, !busy) { choice ->
                if (choice != selected) {
                    selected = choice
                    section = entry.topicSection.takeIf { choice == entry.topic }
                }
            }
            if (effectiveTopic != null) TopicSectionChoices(entries, effectiveTopic, section, !busy) { section = it }
        }
        error?.let { Text(it, color = HubPalette.Danger, style = HubType.Metadata) }
        HubPrimaryButton(if (editTitle) "Сохранить" else "Сохранить тему",
            enabled = changedTitle?.isBlank() != true && (changedTitle != null || organizationChanged),
            busy = busy, modifier = Modifier.testTag("material-topic-save"), onClick = {
                val organization = if (organizationChanged) MaterialOrganizationEdit(
                    if (section != null) effectiveTopic else selected, section.takeIf { effectiveTopic != null },
                ) else null
                onSave(changedTitle, organization)
            })
    }
}
