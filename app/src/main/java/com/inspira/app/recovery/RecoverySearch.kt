@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.inspira.app.recovery

import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

@Composable
internal fun HubSearchField(
    value: String,
    onValueChanged: (String) -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    invalid: Boolean = false,
    imeAction: ImeAction = ImeAction.Search,
    trailingAction: (@Composable () -> Unit)? = null,
    onSearch: () -> Unit = {},
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(HubDimensions.FieldRadius)
    BasicTextField(
        value = value,
        onValueChange = onValueChanged,
        enabled = enabled,
        modifier = modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }
            .semantics { contentDescription = hint },
        textStyle = TextStyle(color = HubPalette.Ink, fontSize = 15.sp, lineHeight = 20.sp),
        cursorBrush = SolidColor(HubPalette.Accent),
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = imeAction),
        keyboardActions = KeyboardActions(onSearch = { onSearch() }, onDone = { onSearch() }),
        decorationBox = { input ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = HubDimensions.TouchTarget)
                    .background(HubPalette.Surface, shape)
                    .border(if (focused) 2.dp else 1.dp, when {
                        invalid -> HubPalette.Danger
                        focused -> HubPalette.Accent
                        else -> HubPalette.Border
                    }, shape)
                    .padding(start = 12.dp, end = if (value.isBlank() && trailingAction == null) 12.dp else 0.dp),
                horizontalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Glyph("search", HubPalette.Muted, 18.dp)
                Box(Modifier.weight(1f).padding(vertical = 6.dp), contentAlignment = Alignment.CenterStart) {
                    if (value.isBlank()) Text(hint, color = HubPalette.Muted, fontSize = 14.sp, lineHeight = 18.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    input()
                }
                if (trailingAction != null) trailingAction()
                else if (value.isNotEmpty()) HubIcon("close", "Очистить запрос", { onValueChanged("") }, enabled = enabled)
            }
        },
    )
}

internal data class SearchScope(val label: String, val materialIds: Set<String>)

internal enum class SearchCategory(val title: String, val kind: SearchDestinationKind? = null) {
    All("Все"), Topics("Темы", SearchDestinationKind.Topic), Tags("Теги", SearchDestinationKind.Tag), Materials("Материалы"),
}

private data class SearchResults(val hits: List<LibrarySearchHit>, val complete: Boolean = false, val failed: Boolean = false)

internal fun searchNavigationWindow(materials: List<LibraryEntry>, selected: LibraryEntry): List<String> {
    val index = materials.indexOfFirst { it.id == selected.id }
    if (index < 0) return listOf(selected.id)
    val start = (index - 100).coerceIn(0, (materials.size - 201).coerceAtLeast(0))
    return materials.subList(start, (start + 201).coerceAtMost(materials.size)).map(LibraryEntry::id)
}

internal class SearchHistory(private val preferences: SharedPreferences) {
    private val key = "librarySearchHistory"

    fun read(): List<String> = runCatching {
        val array = JSONArray(preferences.getString(key, "[]"))
        (0 until minOf(12, array.length())).mapNotNull {
            array.optString(it).trim().take(256).takeIf(String::isNotBlank)
        }
    }.getOrDefault(emptyList())

    fun record(query: String): List<String> {
        val cleaned = query.trim().replace(Regex("\\s+"), " ").take(256)
        if (cleaned.isBlank()) return read()
        val history = (listOf(cleaned) + read().filterNot { it.equals(cleaned, ignoreCase = true) }).take(12)
        preferences.edit().putString(key, JSONArray(history).toString()).apply()
        return history
    }

    fun clear() { preferences.edit().remove(key).apply() }
}

@Composable
internal fun LibrarySearchSheet(
    initialQuery: String,
    resumeResults: Boolean,
    entries: List<LibraryEntry>,
    store: LibraryStore,
    onClose: () -> Unit,
    onApply: (String) -> Unit,
    onOpen: (LibraryEntry, List<LibraryEntry>) -> Unit,
    onImportUrl: ((String) -> Unit)? = null,
    currentScope: SearchScope? = null,
    history: SearchHistory? = null,
    savedTopics: List<String> = emptyList(),
    topicLabels: Map<String, String> = emptyMap(),
    onOpenDestination: ((SearchDestination) -> Unit)? = null,
    initialCategory: SearchCategory = SearchCategory.All,
    catalogEntries: List<LibraryEntry> = entries.filterNot { it.collectionOnly || it.savedInNotes || it.catalogProjectReason() != null },
) {
    var draft by rememberSaveable { mutableStateOf(initialQuery) }
    var restricted by rememberSaveable { mutableStateOf(false) }
    var format by rememberSaveable { mutableStateOf<String?>(null) }
    var categoryName by rememberSaveable { mutableStateOf(initialCategory.name) }
    val category = SearchCategory.valueOf(categoryName)
    var formatMenu by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    var recent by remember(history) { mutableStateOf(history?.read().orEmpty()) }
    val query = draft.trim()
    val aliases by store.tagAliases.collectAsState()
    val hiddenLegacyTags by store.hiddenLegacyTagKeys.collectAsState()
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val list = rememberLazyListState()
    val searchKey = listOf(query, format.orEmpty(), restricted.toString(), categoryName).joinToString("\n")
    var settledSearch by rememberSaveable { mutableStateOf(searchKey) }
    val restoredKey = remember {
        searchKey.takeIf { resumeResults && (list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 0) }
    }
    val restoringScroll = restoredKey == searchKey
    val scope = currentScope?.materialIds?.takeIf { restricted }
    val selectedFormat = format
    val allowedIds = if (selectedFormat == null) scope else key(entries, scope, selectedFormat) {
        produceState<Set<String>?>(null) {
            value = withContext(Dispatchers.Default) {
                val inScope = if (scope == null) entries else entries.filter { it.id in scope }
                MaterialFilters(formats = listOf(selectedFormat)).matching(inScope, TagAliases())
                    .mapTo(hashSetOf(), LibraryEntry::id)
            }
        }.value
    }
    val computingFormat = selectedFormat != null && allowedIds == null
    val showsMaterials = category == SearchCategory.All || category == SearchCategory.Materials
    val showsDestinations = category.kind != null || category == SearchCategory.All && query.isNotBlank()
    val catalogIds = remember(catalogEntries) { catalogEntries.mapTo(hashSetOf(), LibraryEntry::id) }
    val destinations = key(catalogEntries, savedTopics, topicLabels, aliases, hiddenLegacyTags, onOpenDestination != null) {
        produceState<SearchDestinations?>(null) {
            if (onOpenDestination != null) value = withContext(Dispatchers.Default) {
                SearchDestinations(catalogEntries, savedTopics, topicLabels, aliases, hiddenLegacyTags)
            }
        }.value
    }
    val foundDestinations = key(destinations, query, showsDestinations) {
        produceState<Map<SearchDestinationKind, List<SearchDestinationMatch>>?>(null) {
            if (destinations != null && showsDestinations) value = withContext(Dispatchers.Default) { destinations.find(query) }
        }.value
    }
    val result = key(query, allowedIds, computingFormat, retry, aliases, showsMaterials) {
        produceState<SearchResults?>(null, query, entries, allowedIds) {
            if (query.isBlank() || computingFormat || !showsMaterials) return@produceState
            delay(120)
            try {
                if (!restoringScroll) {
                    val titles = try {
                        withContext(Dispatchers.IO) { store.rankedTitlePreview(query, allowedIds, limit = 24) { ensureActive() } }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        emptyList()
                    }
                    if (titles.isNotEmpty()) value = SearchResults(titles)
                }
                val allMatches = withContext(Dispatchers.IO) { store.rankedSearch(query, allowedIds) { ensureActive() } }
                value = SearchResults(allMatches, complete = true)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                value = SearchResults(value?.hits.orEmpty(), failed = true)
            }
        }.value
    }
    val hits = result?.hits
    val newItems = remember(entries, allowedIds, computingFormat) {
        if (computingFormat) emptyList()
        else entries.asSequence().filter { allowedIds == null || it.id in allowedIds }.take(6).toList()
    }
    val materials = remember(query, hits, newItems) {
        if (query.isBlank()) newItems else hits.orEmpty().map(LibrarySearchHit::entry)
    }
    val matched = remember(hits) { hits.orEmpty().associateBy { it.entry.id } }
    fun rememberQuery(value: String = query) {
        if (value.isNotBlank()) history?.let { recent = it.record(value) }
    }
    fun changeScope(update: () -> Unit) {
        focusManager.clearFocus()
        update()
    }
    // A late insertion before a keyed material preserves its position, hiding the new sections.
    val waitingForDestinations = onOpenDestination != null && showsDestinations && foundDestinations == null
    LaunchedEffect(searchKey, result, computingFormat, waitingForDestinations) {
        if (!waitingForDestinations && (!computingFormat || !showsMaterials) && (query.isEmpty() || !showsMaterials || result != null) && settledSearch != searchKey) {
            list.requestScrollToItem(0)
            settledSearch = searchKey
        }
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false,
        decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(HubPalette.Background).safeDrawingPadding()
            .imePadding().padding(horizontal = 16.dp).testTag("library-search-screen")) {
            HubPageHeader("Поиск") { HubIcon("close", "Закрыть поиск", onClose) }
            val hint = when (category) {
                SearchCategory.Topics -> "Найти тему"
                SearchCategory.Tags -> "Найти тег"
                else -> "Название, текст, заметка, теги"
            }
            HubSearchField(draft, { draft = it.take(256) }, hint,
                modifier = Modifier.focusRequester(focus).testTag("library-search"),
                onSearch = { rememberQuery(); focusManager.clearFocus() })
            LaunchedEffect(Unit) { if (!resumeResults && initialCategory == SearchCategory.All) focus.requestFocus() }

            if (onOpenDestination != null) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 4.dp)
                    .testTag("search-categories"), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SearchCategory.entries.forEach { option ->
                        CompactChip(option.title, selected = category == option) {
                            changeScope { categoryName = option.name }
                        }
                    }
                }
            }
            if (showsMaterials) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (currentScope != null) {
                    CompactChip("Вся библиотека", !restricted, "library") { changeScope { restricted = false } }
                    CompactChip(currentScope.label, restricted, "folder") { changeScope { restricted = true } }
                }
                Box {
                    CompactChip(format ?: "Формат", format != null, filterChoiceIcons[format] ?: "stack") {
                        changeScope { formatMenu = true }
                    }
                    HubMenu(expanded = formatMenu, onDismissRequest = { formatMenu = false }) {
                        (listOf(null) + materialFormats).forEach { option ->
                                DropdownMenuItem(text = { Text(option ?: "Любой формат") },
                                    leadingIcon = { Glyph(filterChoiceIcons[option] ?: "stack", HubPalette.Accent, 18.dp) }, onClick = {
                                    format = option
                                    formatMenu = false
                                })
                            }
                    }
                }
            }
            if (query.isNotBlank() && result != null && !result.complete && (!result.failed || materials.isNotEmpty())) {
                Text(if (result.failed) "Не удалось загрузить все совпадения" else "Проверяем остальные совпадения…",
                    Modifier.padding(bottom = 6.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    color = HubPalette.Muted, style = HubType.Metadata)
                if (result.failed) TextButton(onClick = { retry++ }) { Text("Повторить поиск") }
                else LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            if (waitingForDestinations || (restoringScroll && result == null && query.isNotBlank() && showsMaterials)) {
                HubLoadingState("Ищем в библиотеке", Modifier.weight(1f))
            } else LazyColumn(Modifier.fillMaxWidth().weight(1f).testTag("search-results"), state = list,
                contentPadding = PaddingValues(bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (query.isBlank() && category == SearchCategory.All && recent.isNotEmpty()) {
                    item(key = "recent-label") {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Недавние запросы", Modifier.weight(1f), style = HubType.CardTitle, color = HubPalette.Ink)
                            TextButton(onClick = { history?.clear(); recent = emptyList() }) { Text("Очистить историю") }
                        }
                    }
                    item(key = "recent-queries") {
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            recent.forEach { value ->
                                CompactChip(value.take(44).let { if (value.length > 44) "$it…" else it }, icon = "clock") {
                                    rememberQuery(value)
                                    draft = value
                                    focusManager.clearFocus()
                                }
                            }
                        }
                    }
                }
                val visibleKinds = if (category == SearchCategory.All && query.isNotBlank()) SearchDestinationKind.entries
                    else listOfNotNull(category.kind)
                for (kind in visibleKinds) {
                    val found = foundDestinations?.get(kind).orEmpty()
                    val previewCount = if (kind == SearchDestinationKind.Topic) 2 else 3
                    if (found.isNotEmpty()) {
                        item(key = "destinations:${kind.name}") {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("${kind.title} (${found.size})", Modifier.weight(1f).semantics { heading() },
                                    style = HubType.Section, color = HubPalette.Ink)
                                if (category == SearchCategory.All && found.size > previewCount) {
                                    TextButton(onClick = {
                                        changeScope { categoryName = SearchCategory.entries.first { it.kind == kind }.name }
                                    }) { Text(if (kind == SearchDestinationKind.Topic) "Все темы" else "Все теги") }
                                }
                            }
                        }
                        val preview = category == SearchCategory.All
                        if (preview && kind == SearchDestinationKind.Tag) {
                            item(key = "tag-destination-preview") {
                                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    found.take(previewCount).forEach { match ->
                                        SearchDestinationRow(match, Modifier.width(128.dp), compact = true) {
                                            rememberQuery()
                                            onOpenDestination?.invoke(match.destination)
                                        }
                                    }
                                }
                            }
                        } else {
                            items(if (preview) found.take(previewCount) else found,
                                key = { "destination:${kind.name}:${it.destination.key}" }) { match ->
                                SearchDestinationRow(match) {
                                    rememberQuery()
                                    onOpenDestination?.invoke(match.destination)
                                }
                            }
                        }
                    } else if (category.kind == kind) item(key = "no-destinations") {
                        if (foundDestinations == null) HubLoadingState("Загружаем результаты")
                        else HubScreenState("search", if (kind == SearchDestinationKind.Topic) "Темы не найдены" else "Теги не найдены")
                    }
                }
                if (query.isNotBlank() && showsMaterials && instagramSearchActions(query).isNotEmpty()) item(key = "instagram-options") {
                    InstagramSearchOptions(query, onImportUrl = onImportUrl?.let { open -> { url -> rememberQuery(); open(url) } },
                        onExpand = { focusManager.clearFocus() })
                }
                if (showsMaterials) when {
                    computingFormat -> item(key = "format-loading") { HubLoadingState("Отбираем материалы по формату") }
                    result?.failed == true && materials.isEmpty() -> item(key = "error") {
                        HubScreenState("info", "Не удалось выполнить поиск", error = true,
                            action = "Повторить поиск", onAction = { retry++ })
                    }
                    query.isNotBlank() && hits == null -> item(key = "loading") { HubLoadingState("Ищем в библиотеке") }
                    materials.isEmpty() -> item(key = "empty") {
                        val filtered = format != null || restricted
                        val hasDestinations = visibleKinds.any { foundDestinations?.get(it).orEmpty().isNotEmpty() }
                        HubScreenState("search", when {
                            query.isBlank() -> "Нет материалов для просмотра"
                            allowedIds != null -> "Нет материалов с этими фильтрами"
                            hasDestinations -> "В материалах совпадений нет"
                            else -> "Ничего не найдено"
                        },
                            action = "Сбросить фильтры".takeIf { filtered },
                            onAction = { format = null; restricted = false })
                    }
                    else -> {
                        item(key = "materials-label") {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(if (query.isBlank()) "Недавно сохранённые" else "Материалы",
                                    Modifier.semantics { heading() }, style = HubType.Section, color = HubPalette.Ink)
                                if (allowedIds != null && onOpenDestination != null) {
                                    val scopeLabel = currentScope?.label?.takeIf { restricted }
                                    Text(listOfNotNull(scopeLabel, format).joinToString(" · "),
                                        style = HubType.Metadata, color = HubPalette.Muted)
                                }
                                if (result?.complete == true) Text(materialCount(result.hits.size),
                                    Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                                    color = HubPalette.Muted, style = HubType.Metadata)
                            }
                        }
                        items(materials, key = { "material:${it.id}" }) { entry ->
                            val hit = matched[entry.id]
                            MaterialTile(entry, store, columns = 1,
                                cardTag = "search-hit-${entry.id}",
                                searchHint = hit?.field?.let { "${it.label} · ${entry.sourceLabel()}" },
                                searchExcerpt = hit?.snippet?.takeIf { it.isNotBlank() }?.let { searchHighlight(it, query) }) {
                                rememberQuery()
                                onOpen(entry, materials)
                            }
                        }
                    }
                }
            }
            if (showsMaterials && query.isNotBlank() && result?.complete == true &&
                materials.any { it.id in catalogIds } && allowedIds == null) {
                OutlinedButton(onClick = { rememberQuery(); onApply(query) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(bottom = 4.dp)) { Text("Показать в каталоге") }
            }
        }
    }
}

@Composable
private fun SearchDestinationRow(
    match: SearchDestinationMatch,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    onClick: () -> Unit,
) {
    val kind = match.destination.kind
    Row(modifier.fillMaxWidth().heightIn(min = 52.dp)
        .clip(RoundedCornerShape(HubDimensions.FieldRadius)).background(HubPalette.Surface)
        .clickable(onClickLabel = "Открыть материалы", onClick = onClick)
        .testTag("search-destination-${kind.name}-${match.destination.key}")
        .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (!compact) {
            if (kind == SearchDestinationKind.Topic) TopicIllustration(match.destination.key, 24.dp)
            else Glyph(kind.icon, HubPalette.Accent, 20.dp)
        }
        Column(Modifier.weight(1f)) {
            Text(match.label, style = if (compact) HubType.Body else HubType.CardTitle, color = HubPalette.Ink,
                maxLines = if (compact) 2 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis)
            Text(materialCount(match.count), style = HubType.Metadata, color = HubPalette.Muted)
        }
        if (!compact) Glyph("next", HubPalette.Muted, 18.dp)
    }
}

@Composable
private fun searchHighlight(text: String, query: String) = buildAnnotatedString {
    val emphasis = SpanStyle(color = HubPalette.Accent, fontWeight = FontWeight.SemiBold)
    var cursor = 0
    for (match in librarySearchHighlights(text, query)) {
        append(text.substring(cursor, match.first))
        cursor = match.last + 1
        withStyle(emphasis) { append(text.substring(match.first, cursor)) }
    }
    append(text.substring(cursor))
}

/** An explicit handoff; local library search never transmits the typed query. */
@Composable
private fun InstagramSearchOptions(query: String, onImportUrl: ((String) -> Unit)?, onExpand: () -> Unit) {
    val context = LocalContext.current
    val actions = remember(query) { instagramSearchActions(query) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    var error by remember(query) { mutableStateOf<String?>(null) }
    if (actions.isEmpty()) return
    Column(Modifier.fillMaxWidth().testTag("instagram-search-options")) {
        TextButton(onClick = { expanded = !expanded; if (expanded) onExpand() },
            contentPadding = PaddingValues(horizontal = 0.dp)) {
            Text(if (expanded) "Скрыть поиск в Instagram" else "Поиск в Instagram", fontSize = 13.sp)
        }
        if (expanded) {
            val publication = actions.singleOrNull()?.takeIf { it.kind == InstagramSearchKind.PUBLICATION }
            if (publication != null) {
                Text("Ссылка на публикацию Instagram", color = HubPalette.Muted, fontSize = 12.sp)
                if (onImportUrl != null) TextButton(onClick = { onImportUrl(publication.url) }) {
                    Text("Сохранить публикацию в библиотеку")
                }
            } else {
                Text("Откроется внешний поиск. По словам — выдача Instagram, может потребоваться вход. " +
                    "По точной фразе — только публичные страницы, найденные Google; индекс неполный.",
                    color = HubPalette.Muted, fontSize = 12.sp, lineHeight = 16.sp)
            }
            for (action in actions) {
                TextButton(onClick = {
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(action.url))) }
                        .onFailure { error = "Не удалось открыть поиск. Проверьте наличие браузера или Instagram." }
                }, modifier = Modifier.fillMaxWidth().testTag("instagram-search-${action.kind.name.lowercase()}"),
                    contentPadding = PaddingValues(horizontal = 0.dp)) {
                    Text(when (action.kind) {
                        InstagramSearchKind.KEYWORDS -> "По словам · Instagram"
                        InstagramSearchKind.HASHTAG -> "Хэштег #${action.term} · Instagram"
                        InstagramSearchKind.PUBLIC_INDEX -> "Точная фраза · Google"
                        InstagramSearchKind.PUBLICATION -> "Открыть публикацию в Instagram"
                    }, style = HubType.Body)
                }
            }
            error?.let { Text(it, color = HubPalette.Danger, fontSize = 12.sp) }
        }
    }
}
