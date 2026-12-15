package com.inspira.app.recovery

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun PhotoCarouselSheet(
    entries: List<LibraryEntry>,
    store: LibraryStore,
    initialTopic: String?,
    initialSection: String?,
    busy: Boolean,
    error: String?,
    onClose: () -> Unit,
    onSave: (List<CarouselPhotoSelection>, String, String?, String?) -> Unit,
) {
    var title by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    val defaultScope = if (initialSection != null) 2 else if (initialTopic != null) 1 else 0
    var sourceScope by rememberSaveable(initialTopic, initialSection) { mutableIntStateOf(defaultScope) }
    var destinationTopic by rememberSaveable(initialTopic) { mutableStateOf(initialTopic) }
    var destinationSection by rememberSaveable(initialTopic, initialSection) { mutableStateOf(initialSection) }
    var destinationOpen by rememberSaveable { mutableStateOf(false) }
    var selected by rememberSaveable { mutableStateOf(emptyList<CarouselPhotoSelection>()) }
    var sorting by rememberSaveable { mutableStateOf(false) }
    val topics = remember(entries) { entries.filterNot(LibraryEntry::collectionOnly).map(LibraryEntry::topic).distinct().sorted() }
    val candidates by produceState<List<CarouselPhotoCandidate>?>(null, store, entries) {
        value = withContext(Dispatchers.IO) {
            carouselPhotoCandidates(entries.sortedByDescending { it.savedAt }, store)
        }
    }
    val candidatesBySelection = remember(candidates) { candidates.orEmpty().associateBy(CarouselPhotoCandidate::selection) }
    val orderedSelection = remember(selected) { selected.withIndex().associate { it.value to it.index + 1 } }
    val rows = remember(candidates, query, sourceScope, initialTopic, initialSection) {
        candidates.orEmpty().filter {
            (sourceScope == 0 || it.entry.topic == initialTopic) &&
                (sourceScope != 2 || matchesTopicSection(it.entry, initialSection)) &&
                (query.isBlank() || it.entry.readerTitle.contains(query.trim(), ignoreCase = true))
        }
    }
    RecoverySheet(onDismiss = onClose, busy = busy) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            RecoverySheetHeader("Собрать карусель", "Закрыть создание карусели", onClose, busy)
            OutlinedTextField(title, { title = it.take(140) }, Modifier.fillMaxWidth(), enabled = !busy,
                label = { Text("Название поста") }, singleLine = true)
            val destination = destinationTopic
            OrganizationRail("folder", "Куда сохранить", listOfNotNull(destination, destinationSection).joinToString(" · ").ifBlank { "Без темы" },
                destinationOpen, !busy, { destinationOpen = !destinationOpen })
            if (destinationOpen) {
                Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    TopicChoices(topics, destination ?: "Без темы", !busy, showAutomatic = false) { topic ->
                        val choice = topic?.takeUnless { it == "Без темы" }
                        if (choice != destinationTopic) {
                            destinationTopic = choice
                            destinationSection = initialSection.takeIf { choice == initialTopic }
                        }
                    }
                    if (destination != null) TopicSectionChoices(entries, destination, destinationSection, !busy) { destinationSection = it }
                }
            } else {
                if (!sorting && initialTopic != null) {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (initialSection != null) CompactChip("Из раздела", sourceScope == 2) { if (!busy) sourceScope = 2 }
                        CompactChip("Из темы", sourceScope == 1) { if (!busy) sourceScope = 1 }
                        CompactChip("Вся библиотека", sourceScope == 0) { if (!busy) sourceScope = 0 }
                    }
                }
                if (!sorting && candidates.orEmpty().size >= 9) {
                    OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), enabled = !busy,
                        label = { Text("Найти по названию поста") }, singleLine = true)
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Выбрано · ${selected.size} / $MaxCarouselPhotos", Modifier.weight(1f), color = HubPalette.Muted, fontSize = 13.sp)
                    if (selected.size >= 2) TextButton(enabled = !busy, onClick = { sorting = !sorting }) {
                        Text(if (sorting) "Выбрать фото" else "Порядок слайдов")
                    }
                    if (!sorting && selected.isNotEmpty()) TextButton(enabled = !busy, onClick = { selected = emptyList() }) { Text("Сбросить") }
                }
                when {
                    candidates == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    sorting -> LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp).weight(1f, fill = false)
                        .testTag("carousel-photo-order"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(selected, key = { it }) { selection ->
                            val index = orderedSelection.getValue(selection) - 1
                            ReorderCarouselRow(candidatesBySelection[selection], index + 1, selected.size, !busy, Modifier.animateItem()) { offset ->
                                selected = selected.toMutableList().apply {
                                    val slide = removeAt(index)
                                    add(index + offset, slide)
                                }
                            }
                        }
                    }
                    rows.isEmpty() -> Text("Подходящих сохранённых фото нет", color = HubPalette.Muted, modifier = Modifier.padding(vertical = 20.dp))
                    else -> LazyVerticalGrid(GridCells.Adaptive(100.dp), Modifier.fillMaxWidth().heightIn(max = 420.dp)
                        .weight(1f, fill = false).testTag("carousel-photo-picker"),
                        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        gridItems(rows, key = { it.selection }) { item ->
                            val position = orderedSelection[item.selection]
                            CarouselCandidateTile(item, position, !busy && (position != null || selected.size < MaxCarouselPhotos)) {
                                selected = if (position == null) selected + item.selection else selected - item.selection
                            }
                        }
                    }
                }
            }
            error?.let { Text(it, color = HubPalette.Danger, fontSize = 13.sp) }
            Button(onClick = { onSave(selected, title, destination, destinationSection) }, enabled = !busy && selected.size >= 2,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(if (busy) "Сохраняется…" else "Создать пост")
            }
        }
    }
}

@Composable
private fun ReorderCarouselRow(
    item: CarouselPhotoCandidate?,
    number: Int,
    count: Int,
    enabled: Boolean,
    modifier: Modifier,
    move: (Int) -> Unit,
) {
    Row(modifier.fillMaxWidth().heightIn(min = 52.dp).background(HubPalette.Background, RoundedCornerShape(10.dp))
        .padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(number.toString(), color = HubPalette.Muted, fontSize = 13.sp)
        val thumbnail = Modifier.size(40.dp).clip(RoundedCornerShape(6.dp))
        if (item != null) LocalPicture(item.file, "", thumbnail, target = 96)
        Text(item?.entry?.readerTitle ?: "Фото недоступно", Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
            color = HubPalette.Ink, fontSize = 13.sp)
        HubIcon("up", "Переместить слайд $number выше", { move(-1) }, enabled = enabled && number > 1)
        HubIcon("down", "Переместить слайд $number ниже", { move(1) }, enabled = enabled && number < count)
    }
}

@Composable
private fun CarouselCandidateTile(item: CarouselPhotoCandidate, position: Int?, enabled: Boolean, onToggle: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(HubPalette.Background)
        .border(1.dp, if (position == null) HubPalette.Border else HubPalette.Accent, shape)
        .semantics {
            contentDescription = "Фото из «${item.entry.readerTitle}»"
            if (position != null) stateDescription = "Слайд $position"
        }
        .toggleable(position != null, enabled = enabled, role = Role.Checkbox, onValueChange = { onToggle() })) {
        Box(Modifier.fillMaxWidth().aspectRatio(1.2f)) {
            LocalPicture(item.file, "", Modifier.fillMaxSize(), target = 256)
            if (position != null) Box(Modifier.align(Alignment.TopEnd).padding(5.dp).size(26.dp)
                .background(HubPalette.Accent, RoundedCornerShape(13.dp)), contentAlignment = Alignment.Center) {
                Text(position.toString(), color = HubPalette.Surface, fontSize = 12.sp)
            }
        }
        Text(item.entry.readerTitle, Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
            fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
