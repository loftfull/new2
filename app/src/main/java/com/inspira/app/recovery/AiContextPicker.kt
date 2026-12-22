package com.inspira.app.recovery

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import org.json.JSONArray

private enum class AiContextGroup(val label: String) {
    Scope("Область"), Topics("Темы"), Collections("Коллекции"), Materials("Материалы")
}

@Composable
internal fun AiContextPicker(entries: List<LibraryEntry>, collections: List<LibraryCollection>, store: LibraryStore,
    selection: List<String>, onDismiss: () -> Unit, onPick: (String, List<String>) -> Unit,
) {
    var group by rememberSaveable { mutableStateOf(AiContextGroup.Scope) }
    var search by rememberSaveable { mutableStateOf("") }
    var chosen by rememberSaveable { mutableStateOf(selection) }
    val topics = remember(entries) { entries.groupBy(LibraryEntry::topic).toSortedMap(String.CASE_INSENSITIVE_ORDER) }
    val byId = remember(collections) { collections.associateBy(LibraryCollection::id) }
    val query = search.trim()
    PostActionSheet("Контекст для AI", onDismiss) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).testTag("ai-context-groups"),
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            AiContextGroup.entries.forEach { item -> CompactChip(item.label, group == item) { group = item; search = "" } }
        }
        if (group != AiContextGroup.Scope) OutlinedTextField(search, { search = it.take(160) },
            Modifier.fillMaxWidth().testTag("ai-context-search"), label = { Text("Поиск") }, singleLine = true)
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 300.dp)) {
            when (group) {
                AiContextGroup.Scope -> {
                    item { PostAction("folder", "Вся медиатека · ${entries.size}") { onPick("library", chosen) } }
                    item { PostAction("edit", "Заметки · ${entries.count(LibraryEntry::savedInNotes)}") { onPick("notes", chosen) } }
                }
                AiContextGroup.Topics -> {
                    val matches = topics.filter { (name, values) ->
                        name.contains(query, true) || values.any { it.topicSection.orEmpty().contains(query, true) }
                    }
                    matches.forEach { (name, values) ->
                        item { PostAction("folder", "$name · ${values.size}") { onPick("topic:$name", chosen) } }
                        val sections = values.mapNotNull(LibraryEntry::topicSection).groupingBy { it }.eachCount().toSortedMap()
                        sections.filterKeys { name.contains(query, true) || it.contains(query, true) }.forEach { (section, count) ->
                            item {
                                Box(Modifier.padding(start = 16.dp)) {
                                    PostAction("next", "$section · $count") { onPick("section:" + JSONArray(listOf(name, section)), chosen) }
                                }
                            }
                        }
                    }
                    if (matches.isEmpty()) item { Text("Темы не найдены", Modifier.padding(8.dp), style = HubType.Body) }
                }
                AiContextGroup.Collections -> {
                    val matches = collections.map { it to collectionPath(it, byId) }.filter { it.second.contains(query, true) }
                    items(matches, key = { it.first.id }) { (collection, path) ->
                        PostAction("folder", "$path · ${collection.count}") { onPick("collection:${collection.id}", chosen) }
                    }
                    if (matches.isEmpty()) item { Text("Коллекции не найдены", Modifier.padding(8.dp), style = HubType.Body) }
                }
                AiContextGroup.Materials -> {
                    val matches = entries.filter {
                        it.readerTitle.contains(query, true) || it.topic.contains(query, true) || it.sourceLabel().contains(query, true)
                    }
                    items(matches, key = LibraryEntry::id) { entry ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            entry.localCover(store)?.takeIf { it.text("mimeType").startsWith("image/") }?.let(store::localFile)
                                ?.let { LocalPicture(it, "", Modifier.size(36.dp), fit = false, target = 72) }
                            Box(Modifier.weight(1f)) {
                                CollectionCheck(entry.readerTitle, entry.id in chosen) { selected ->
                                    chosen = if (selected) chosen + entry.id else chosen - entry.id
                                }
                            }
                        }
                    }
                    if (matches.isEmpty()) item { Text("Материалы не найдены", Modifier.padding(8.dp), style = HubType.Body) }
                }
            }
        }
        if (group == AiContextGroup.Materials) HubPrimaryButton("Выбрать материалы (${chosen.size})",
            { onPick("selection", chosen) }, enabled = chosen.isNotEmpty())
    }
}

internal fun LibraryStore.chatResearchContext(question: String, scope: String, selectedIds: Set<String>,
    explicitSelection: Boolean, orderedSources: List<String> = emptyList(), checkCancelled: () -> Unit = {},
): Pair<RecoveryChatAttachment.Source, List<AiCenterSource>>? {
    if (selectedIds.isEmpty()) return null
    fun source(id: String): AiCenterSource? {
        checkCancelled()
        return find(id)?.defaultResearchSource()
    }
    val candidates = if (orderedSources.isNotEmpty()) {
        val center = orderedSources.first()
        if (center !in selectedIds) return null
        val first = source(center) ?: return null
        val neighbors = orderedSources.asSequence().drop(1).filter(selectedIds::contains).distinct()
            .filterNot { it == center }.mapNotNull(::source).take(3).toList()
        if (neighbors.isEmpty()) return null
        listOf(first) + neighbors
    } else {
        selectResearchSources(question, selectedIds, checkCancelled).take(4).ifEmpty {
            if (explicitSelection && selectedIds.size <= 4) selectedIds.mapNotNull(::source) else emptyList()
        }
    }
    if (candidates.isEmpty()) return null
    val sources = mutableListOf<AiCenterSource>()
    val quote = StringBuilder()
    for (candidate in candidates) {
        val header = "[${sources.size + 1}] ${candidate.title} · ${candidate.kind}\n"
        val separator = if (sources.isEmpty()) "" else "\n\n"
        if (quote.length + separator.length + header.length + candidate.excerpt.length <= AiSourceLimit) {
            quote.append(separator).append(header).append(candidate.excerpt)
            sources += candidate
        }
    }
    if (sources.isEmpty() || orderedSources.isNotEmpty() && (sources.size < 2 || sources.first().id != orderedSources.first())) return null
    return RecoveryChatAttachment.Source(RecoveryAiContext(scope, "", quote.toString())) to sources
}

internal fun LibraryStore.verifyChatResearchSources(sources: List<AiCenterSource>) {
    for (source in sources) {
        val current = find(source.id)
        if (current == null || currentAiReferenceExcerpt(source.reference(), current) != source.excerpt) {
            throw RecoveryAiServiceException("Состав источников изменился. Снова откройте отправку и проверьте материалы.")
        }
    }
}
