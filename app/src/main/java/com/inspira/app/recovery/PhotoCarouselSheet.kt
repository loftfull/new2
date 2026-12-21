@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.inspira.app.recovery

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

internal data class CarouselImportOrganization(
    val cover: CarouselPhotoSelection? = null,
    val tags: List<String> = emptyList(),
    val collections: Set<String> = emptySet(),
)

private enum class CarouselScope { Library, Topic, Section }
private enum class CarouselSettings { Topic, Collections, Tags }

@Composable
internal fun PhotoCarouselSheet(
    entries: List<LibraryEntry>,
    store: LibraryStore,
    initialTopic: String?,
    initialSection: String?,
    busy: Boolean,
    error: String?,
    collections: List<LibraryCollection>,
    availableTopics: List<String>,
    tagAliases: TagAliases,
    initialCollection: String? = null,
    onClose: () -> Unit,
    onSave: (List<CarouselPhotoSelection>, String, String?, String?, CarouselImportOrganization) -> Unit,
) {
    var reviewing by rememberSaveable { mutableStateOf(false) }
    var showingSettings by rememberSaveable { mutableStateOf(false) }
    var expandedSettings by rememberSaveable { mutableStateOf<CarouselSettings?>(null) }
    var selected by rememberSaveable { mutableStateOf(emptyList<CarouselPhotoSelection>()) }
    var cover by rememberSaveable { mutableStateOf<CarouselPhotoSelection?>(null) }
    var title by rememberSaveable { mutableStateOf("") }
    var destinationTopic by rememberSaveable(initialTopic) { mutableStateOf(initialTopic?.takeUnless { it == "Без темы" }) }
    var destinationSection by rememberSaveable(initialTopic, initialSection) { mutableStateOf(initialSection) }
    var selectedTags by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var tagInput by rememberSaveable { mutableStateOf("") }
    var chosenCollections by rememberSaveable(initialCollection) { mutableStateOf(listOfNotNull(initialCollection)) }
    var collectionQuery by rememberSaveable { mutableStateOf("") }
    var creatingCollection by rememberSaveable { mutableStateOf(false) }
    var savingCollection by remember { mutableStateOf(false) }
    var collectionError by remember { mutableStateOf<String?>(null) }
    val allTags = remember(entries, tagAliases) { alphabeticalTags(tagAliases.display(entries.flatMap(LibraryEntry::tags))) }
    val entriesById = remember(entries) { entries.associateBy(LibraryEntry::id) }
    val destinations = remember(collections) { collections.filter { it.settings.rule == null } }
    val collectionById = remember(collections) { collections.associateBy(LibraryCollection::id) }
    val topics = remember(availableTopics) { availableTopics.sorted() }
    val matchingCollections = remember(destinations, collectionById, collectionQuery) {
        destinations.map { it to collectionPath(it, collectionById) }
            .filter { (_, path) -> path.contains(collectionQuery.trim(), ignoreCase = true) }
    }
    val candidates by produceState<List<CarouselPhotoCandidate>?>(null, store, entries) {
        value = withContext(Dispatchers.IO) {
            carouselPhotoCandidates(entries.sortedByDescending { it.savedAt }, store)
        }
    }
    val candidatesBySelection = remember(candidates) { candidates.orEmpty().associateBy(CarouselPhotoCandidate::selection) }
    val orderedSelection = remember(selected) { selected.withIndex().associate { it.value to it.index + 1 } }
    val focusManager = LocalFocusManager.current
    val coroutineScope = rememberCoroutineScope()
    val enabled = !busy && !savingCollection
    val missingSlides = candidates != null && !candidatesBySelection.keys.containsAll(selected)
    val canContinue = selected.size >= 2 && !missingSlides
    val validTags = tagInputCanSave(tagInput)
    val destination = destinationTopic
    val pickerState = rememberLazyGridState()
    val panelStateHolder = rememberSaveableStateHolder()
    val panelsEnabled = if (enabled) Modifier else Modifier.semantics { disabled() }
    fun remove(selection: CarouselPhotoSelection) {
        selected = selected - selection
        if (cover == selection) cover = null
    }
    fun move(selection: CarouselPhotoSelection, targetIndex: Int) {
        val from = selected.indexOf(selection)
        if (from != -1 && targetIndex in selected.indices && from != targetIndex) {
            selected = selected.toMutableList().apply { add(targetIndex, removeAt(from)) }
        }
    }
    fun goToPicker() {
        focusManager.clearFocus()
        reviewing = false
    }

    RecoverySheet(onDismiss = { if (reviewing) goToPicker() else onClose() }, busy = !enabled,
        containerColor = HubPalette.Background, nestedPage = reviewing) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().imePadding()
                .padding(horizontal = HubDimensions.PagePadding).padding(bottom = HubDimensions.ItemGap),
            verticalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap),
        ) {
            if (reviewing) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    HubIcon("back", "К выбору фотографий", ::goToPicker, enabled = enabled)
                    RecoverySheetTitle("Оформление карусели", Modifier.weight(1f))
                    HubIcon("close", "Закрыть создание карусели", onClose, enabled = enabled)
                }
                PrimaryTabRow(
                    selectedTabIndex = if (showingSettings) 1 else 0,
                    containerColor = HubPalette.Background,
                    contentColor = HubPalette.Accent,
                ) {
                    Tab(selected = !showingSettings, onClick = {
                        focusManager.clearFocus()
                        showingSettings = false
                    }, enabled = enabled, text = { Text("Слайды", style = HubType.Body) })
                    Tab(selected = showingSettings, onClick = { showingSettings = true }, enabled = enabled,
                        text = { Text("Параметры", style = HubType.Body) })
                }
                if (showingSettings) {
                    Column(
                        Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())
                            .padding(vertical = HubDimensions.ItemGap),
                        verticalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap),
                    ) {
                        OutlinedTextField(
                            title, { title = it.take(140) }, Modifier.fillMaxWidth(), enabled = enabled,
                            label = { Text("Название карусели") }, singleLine = true,
                            shape = RoundedCornerShape(HubDimensions.FieldRadius),
                        )
                        ImportActionRow(
                            "folder", "Тема и раздел",
                            listOfNotNull(destination, destinationSection.takeIf { destination != null }).joinToString(" · ")
                                .ifBlank { "Входящие" },
                            modifier = panelsEnabled,
                        ) {
                            if (enabled) expandedSettings = CarouselSettings.Topic.takeUnless { expandedSettings == it }
                        }
                        if (expandedSettings == CarouselSettings.Topic) {
                            TopicChoices(topics, destination ?: "Без темы", enabled, showAutomatic = false) { topic ->
                                val choice = topic?.takeUnless { it == "Без темы" }
                                if (choice != destinationTopic) {
                                    destinationTopic = choice
                                    destinationSection = initialSection.takeIf { choice == initialTopic }
                                }
                            }
                            if (destination != null) {
                                TopicSectionChoices(entries, destination, destinationSection, enabled) { destinationSection = it }
                            }
                        }
                        ImportActionRow(
                            "stack", "Коллекции",
                            if (chosenCollections.isEmpty()) "Не выбраны" else "Выбрано ${chosenCollections.size}",
                            modifier = panelsEnabled,
                        ) {
                            if (enabled) expandedSettings = CarouselSettings.Collections.takeUnless { expandedSettings == it }
                        }
                        if (expandedSettings == CarouselSettings.Collections) {
                            HubSearchField(collectionQuery, { collectionQuery = it.take(100) }, "Поиск коллекции", enabled = enabled)
                            TextButton(onClick = { creatingCollection = true }, enabled = enabled) {
                                Glyph("add", HubPalette.Accent, 20.dp)
                                Spacer(Modifier.width(HubDimensions.ItemGap))
                                Text("Создать коллекцию")
                            }
                            if (matchingCollections.isEmpty()) Text(
                                if (collectionQuery.isBlank()) "У вас пока нет коллекций" else "Коллекции не найдены",
                                style = HubType.Metadata, color = HubPalette.Muted,
                            )
                            for ((collection, path) in matchingCollections) {
                                val checked = collection.id in chosenCollections
                                HubCollectionRow(
                                    collection, path, entriesById, store, checked, enabled = enabled,
                                    onClick = {
                                        chosenCollections = if (checked) chosenCollections - collection.id else chosenCollections + collection.id
                                    },
                                )
                            }
                        }
                        ImportActionRow(
                            "tag", "Теги",
                            if (selectedTags.isEmpty()) "Добавить теги" else selectedTags.joinToString(", "),
                            modifier = panelsEnabled,
                        ) {
                            if (enabled) expandedSettings = CarouselSettings.Tags.takeUnless { expandedSettings == it }
                        }
                        if (expandedSettings == CarouselSettings.Tags) {
                            TagPicker(selectedTags, { selectedTags = it }, tagInput, { tagInput = it.take(400) }, allTags, tagAliases, enabled)
                        }
                    }
                } else {
                    CarouselSlides(
                        selected, candidatesBySelection, cover, enabled,
                        onMove = ::move, onRemove = ::remove, onCover = { cover = it },
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
            } else {
                RecoverySheetHeader("Выбор фотографий", "Закрыть создание карусели", onClose, busy)
                val pickerModifier = Modifier.weight(1f, fill = false)
                panelStateHolder.SaveableStateProvider("picker") {
                    CarouselPicker(
                        candidates, initialTopic, initialSection, orderedSelection, pickerState, modifier = pickerModifier,
                    ) { selection ->
                        if (selection in orderedSelection) remove(selection)
                        else if (selected.size < MaxCarouselPhotos) selected = selected + selection
                    }
                }
            }

            val feedback = when {
                reviewing && !validTags -> "Проверьте название тега в параметрах"
                missingSlides -> "Некоторые фото стали недоступны. Уберите их на вкладке «Слайды»."
                collectionError != null -> collectionError
                else -> error
            }
            if (feedback != null) Text(feedback, style = HubType.Metadata, color = HubPalette.Danger)
            if (reviewing) {
                HubPrimaryButton(
                    "Создать карусель", enabled = canContinue && validTags, busy = !enabled,
                    onClick = {
                        onSave(selected, title, destination, destinationSection.takeIf { destination != null }, CarouselImportOrganization(
                            cover?.takeIf { it in selected },
                            applyTagInput(selectedTags, tagInput, suggestions = allTags, aliases = tagAliases),
                            chosenCollections.toSet(),
                        ))
                    },
                )
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Выбрано ${selected.size} из $MaxCarouselPhotos", Modifier.weight(1f), style = HubType.Body, color = HubPalette.Muted)
                    if (selected.isNotEmpty()) TextButton(onClick = { selected = emptyList(); cover = null }) { Text("Сбросить") }
                }
                HubPrimaryButton("Далее", enabled = selected.size >= 2, onClick = {
                    focusManager.clearFocus()
                    showingSettings = false
                    reviewing = true
                })
            }
        }
    }
    if (creatingCollection) {
        var name by rememberSaveable { mutableStateOf("") }
        val trimmed = name.trim()
        val exists = collections.any { it.settings.parentId == null && it.name.equals(trimmed, ignoreCase = true) }
        AlertDialog(
            onDismissRequest = { creatingCollection = false },
            title = { Text("Создать коллекцию") },
            text = {
                OutlinedTextField(
                    name, { name = it.take(120) }, label = { Text("Название") }, singleLine = true,
                    isError = exists, supportingText = if (exists) ({ Text("Такое название уже есть") }) else null,
                    shape = RoundedCornerShape(HubDimensions.FieldRadius),
                )
            },
            confirmButton = {
                TextButton(enabled = enabled && trimmed.isNotBlank() && !exists, onClick = {
                    creatingCollection = false
                    collectionError = null
                    savingCollection = true
                    coroutineScope.launch {
                        try {
                            val id = withContext(Dispatchers.IO) { store.createCollection(trimmed) }
                            chosenCollections = chosenCollections + id
                            collectionQuery = ""
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            collectionError = "Не удалось создать коллекцию"
                        } finally {
                            savingCollection = false
                        }
                    }
                }) { Text("Создать") }
            },
            dismissButton = { TextButton(onClick = { creatingCollection = false }) { Text("Отмена") } },
        )
    }
}

@Composable
private fun CarouselPicker(
    candidates: List<CarouselPhotoCandidate>?,
    initialTopic: String?,
    initialSection: String?,
    orderedSelection: Map<CarouselPhotoSelection, Int>,
    gridState: LazyGridState,
    modifier: Modifier = Modifier,
    onToggle: (CarouselPhotoSelection) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val initialScope = when {
        initialSection != null -> CarouselScope.Section
        initialTopic != null -> CarouselScope.Topic
        else -> CarouselScope.Library
    }
    var scope by rememberSaveable(initialTopic, initialSection) { mutableStateOf(initialScope) }
    var source by rememberSaveable { mutableStateOf<CarouselPhotoSource?>(null) }
    val rows = remember(candidates, query, scope, source, initialTopic, initialSection) {
        val term = query.trim()
        candidates.orEmpty().filter {
            (scope == CarouselScope.Library || it.entry.topic == initialTopic) &&
                (scope != CarouselScope.Section || matchesTopicSection(it.entry, initialSection)) &&
                (source == null || it.source == source) &&
                (term.isEmpty() || it.entry.readerTitle.contains(term, ignoreCase = true) ||
                    it.asset.text("displayName").contains(term, ignoreCase = true))
        }
    }
    val focusManager = LocalFocusManager.current
    LazyVerticalGrid(
        GridCells.Adaptive(126.dp), modifier.fillMaxWidth().heightIn(max = 540.dp).testTag("carousel-photo-picker"),
        state = gridState,
        contentPadding = PaddingValues(bottom = HubDimensions.ItemGap),
        horizontalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap),
        verticalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            HubSearchField(query, { query = it.take(200) }, "Найти фотографии", onSearch = { focusManager.clearFocus() })
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                CompactChip("Все", source == null) { source = null }
                for (option in CarouselPhotoSource.entries) CompactChip(option.label, source == option) { source = option }
            }
        }
        if (initialTopic != null) item(span = { GridItemSpan(maxLineSpan) }) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (initialSection != null) CompactChip("Из раздела", scope == CarouselScope.Section) { scope = CarouselScope.Section }
                CompactChip("Из темы", scope == CarouselScope.Topic) { scope = CarouselScope.Topic }
                CompactChip("Вся библиотека", scope == CarouselScope.Library) { scope = CarouselScope.Library }
            }
        }
        when {
            candidates == null -> item(span = { GridItemSpan(maxLineSpan) }) { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            rows.isEmpty() -> item(span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    if (source == CarouselPhotoSource.VideoFrame) "Нет подходящих сохранённых кадров видео."
                    else "Нет подходящих сохранённых фотографий.",
                    Modifier.padding(vertical = HubDimensions.ItemGap), style = HubType.Body, color = HubPalette.Muted,
                )
            }
            else -> items(rows, key = { it.selection }) { item ->
                val position = orderedSelection[item.selection]
                CarouselCandidateTile(item, position, position != null || orderedSelection.size < MaxCarouselPhotos) {
                    onToggle(item.selection)
                }
            }
        }
    }
}

@Composable
private fun CarouselSlides(
    selection: List<CarouselPhotoSelection>,
    candidates: Map<CarouselPhotoSelection, CarouselPhotoCandidate>,
    cover: CarouselPhotoSelection?,
    enabled: Boolean,
    onMove: (CarouselPhotoSelection, Int) -> Unit,
    onRemove: (CarouselPhotoSelection) -> Unit,
    onCover: (CarouselPhotoSelection) -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val move by rememberUpdatedState(onMove)
    var dragged by remember { mutableStateOf<CarouselPhotoSelection?>(null) }
    var displacement by remember { mutableFloatStateOf(0f) }
    val visibleCover = cover ?: selection.firstOrNull()
    LazyColumn(
        modifier.fillMaxWidth().testTag("carousel-photo-order"), state = listState,
        contentPadding = PaddingValues(bottom = HubDimensions.ItemGap),
        verticalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap),
    ) {
        if (selection.isNotEmpty()) item(key = "preview") { CarouselPreview(selection, candidates, visibleCover) }
        item(key = "hint") {
            Text("Удерживайте слайд и перетащите для изменения порядка.",
                style = HubType.Metadata, color = HubPalette.Muted)
        }
        itemsIndexed(selection, key = { _, selected -> selected }) { index, selected ->
            val drag = if (!enabled) Modifier else Modifier.pointerInput(selected, index, listState) {
                detectDragGesturesAfterLongPress(
                    onDragStart = {
                        dragged = selected
                        displacement = 0f
                    },
                    onDragCancel = { dragged = null },
                    onDragEnd = {
                        val visible = listState.layoutInfo.visibleItemsInfo.filter { it.key is CarouselPhotoSelection }
                        val current = visible.firstOrNull { it.key == selected }
                        if (current != null) {
                            val center = current.offset + current.size / 2f + displacement
                            val target = visible.minByOrNull { abs(it.offset + it.size / 2f - center) }
                            if (target != null) move(selected, index + target.index - current.index)
                        }
                        dragged = null
                    },
                ) { change, amount ->
                    change.consume()
                    displacement += amount.y
                }
            }
            CarouselSlideRow(
                candidates[selected], index + 1, selection.size, selected == visibleCover, selected == cover, enabled,
                onMove = { move(selected, index + it) }, onRemove = { onRemove(selected) }, onCover = { onCover(selected) },
                modifier = Modifier.animateItem().zIndex(if (dragged == selected) 1f else 0f)
                    .graphicsLayer { translationY = if (dragged == selected) displacement else 0f }.then(drag),
            )
        }
    }
}

@Composable
private fun CarouselPreview(
    selection: List<CarouselPhotoSelection>,
    candidates: Map<CarouselPhotoSelection, CarouselPhotoCandidate>,
    cover: CarouselPhotoSelection?,
) {
    val pagerState = rememberPagerState(pageCount = { selection.size })
    val shape = RoundedCornerShape(HubDimensions.CardRadius)
    Box(Modifier.fillMaxWidth().height(136.dp).clip(shape).background(HubPalette.Soft).testTag("carousel-preview")) {
        HorizontalPager(pagerState, Modifier.fillMaxSize(), key = { selection[it] }) { page ->
            val candidate = selection.getOrNull(page)?.let(candidates::get)
            LocalPicture(candidate?.file, "Предпросмотр слайда ${page + 1}", Modifier.fillMaxSize(), fit = true, target = 640)
        }
        val index = pagerState.currentPage.coerceIn(selection.indices)
        Row(Modifier.align(Alignment.BottomEnd).padding(HubDimensions.ItemGap).background(HubPalette.Surface, CircleShape)
            .padding(horizontal = HubDimensions.ItemGap, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap)) {
            if (selection[index] == cover) Text("Обложка", color = HubPalette.Accent, style = HubType.Metadata)
            Text("${index + 1} / ${selection.size}", color = HubPalette.Ink, style = HubType.Metadata)
        }
    }
}

@Composable
private fun CarouselSlideRow(
    item: CarouselPhotoCandidate?,
    number: Int,
    count: Int,
    cover: Boolean,
    fixedCover: Boolean,
    enabled: Boolean,
    onMove: (Int) -> Unit,
    onRemove: () -> Unit,
    onCover: () -> Unit,
    modifier: Modifier,
) {
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(HubDimensions.CardRadius)).background(HubPalette.Surface)
        .padding(horizontal = HubDimensions.ItemGap)) {
        Row(
            Modifier.heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap),
        ) {
            Text(number.toString(), color = HubPalette.Muted, style = HubType.Metadata)
            LocalPicture(item?.file, "", Modifier.size(36.dp).clip(RoundedCornerShape(6.dp)), target = 96)
            Text(item?.entry?.readerTitle ?: "Фото недоступно", Modifier.weight(1f), maxLines = 2,
                overflow = TextOverflow.Ellipsis, color = HubPalette.Ink, style = HubType.Body)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            HubIcon("up", "Переместить слайд $number выше", { onMove(-1) }, enabled = enabled && number > 1)
            HubIcon("down", "Переместить слайд $number ниже", { onMove(1) }, enabled = enabled && number < count)
            HubIcon(
                if (cover) "check" else "image",
                when {
                    fixedCover -> "Обложка слайда $number"
                    cover -> "Закрепить слайд $number как обложку"
                    else -> "Сделать обложкой слайд $number"
                },
                onCover, enabled = enabled && !fixedCover && item != null, selected = cover,
            )
            HubIcon("close", "Убрать слайд $number", onRemove, enabled = enabled)
        }
    }
}

@Composable
private fun CarouselCandidateTile(item: CarouselPhotoCandidate, position: Int?, enabled: Boolean, onToggle: () -> Unit) {
    val shape = RoundedCornerShape(HubDimensions.CardRadius)
    val meta = item.source.itemLabel + item.sourcePosition?.let { " · слайд $it" }.orEmpty()
    val title = item.entry.readerTitle
    Column(
        Modifier.fillMaxWidth().clip(shape).background(if (position == null) HubPalette.Surface else HubPalette.Selected)
            .border(1.dp, if (position == null) HubPalette.Border else HubPalette.Accent, shape)
            .semantics {
                contentDescription = "Фото из «$title»"
                stateDescription = if (position == null) meta else "$meta, выбрано $position"
            }
            .toggleable(position != null, enabled = enabled, role = Role.Checkbox, onValueChange = { onToggle() }),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(1.35f)) {
            LocalPicture(item.file, "Миниатюра", Modifier.fillMaxSize(), target = 256)
            Box(
                Modifier.align(Alignment.TopEnd).padding(6.dp).sizeIn(minWidth = 28.dp, minHeight = 28.dp)
                    .border(1.dp, HubPalette.Accent, CircleShape)
                    .background(if (position == null) HubPalette.Surface else HubPalette.Accent, CircleShape)
                    .clearAndSetSemantics {},
                contentAlignment = Alignment.Center,
            ) {
                if (position != null) Text(position.toString(), modifier = Modifier.padding(horizontal = 4.dp),
                    color = HubPalette.Surface, style = HubType.Metadata, maxLines = 1)
            }
        }
        Column(Modifier.fillMaxWidth().clearAndSetSemantics {}.padding(HubDimensions.ItemGap)) {
            Text(title, style = HubType.Body, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(meta, style = HubType.Metadata, color = HubPalette.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
