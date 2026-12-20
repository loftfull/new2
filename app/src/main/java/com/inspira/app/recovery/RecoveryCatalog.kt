package com.inspira.app.recovery

import android.graphics.Bitmap
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.net.URI
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun materialCount(n:Int):String {
    val word=when {n%100 in 11..14->"материалов";n%10==1->"материал";n%10 in 2..4->"материала";else->"материалов"}
    return "$n $word"
}
internal fun foundMaterials(n:Int):String=(if(n%10==1&&n%100!=11)"Найден "else"Найдено ")+materialCount(n)
@Composable internal fun HubIcon(
    kind: String, label: String, onClick: () -> Unit, selected: Boolean = false, glyphSize: Dp = 20.dp,
    accessibilityState: String? = null, color: Color = HubPalette.Ink, enabled: Boolean = true, badgeCount: Int = 0,
) {
    val tint by animateColorAsState(if (!enabled) HubPalette.Muted else if (selected) HubPalette.Accent else color, tween(SelectionMotionMs), label = "Icon")
    val fill by animateColorAsState(if (selected) HubPalette.Soft else Color.Transparent, tween(SelectionMotionMs), label = "Selection")
    Box(
        Modifier.size(HubDimensions.TouchTarget).clip(RoundedCornerShape(HubDimensions.FieldRadius))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = label
                if (accessibilityState != null) stateDescription = accessibilityState
                else if (selected) this.selected = true
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(36.dp).background(fill, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
            Glyph(kind, tint, glyphSize, active = selected)
        }
        if (badgeCount > 0) Box(
            Modifier.align(Alignment.TopEnd).padding(top = 3.dp, end = 2.dp).testTag("active-filter-count")
                .background(HubPalette.Accent, RoundedCornerShape(8.dp)).padding(horizontal = 4.dp)
                .clearAndSetSemantics {},
        ) {
            Text(badgeCount.toString(), color = HubPalette.Surface, fontSize = 10.sp, lineHeight = 13.sp,
                maxLines = 1)
        }
    }
}

@Composable internal fun CompactChip(
    text: String, selected: Boolean = false, icon: String? = null, dense: Boolean = false, onClick: () -> Unit,
) {
    val border by animateColorAsState(if (selected) HubPalette.Accent else HubPalette.Border, tween(SelectionMotionMs), label = "Chip border")
    val fill by animateColorAsState(if (selected) HubPalette.Soft else HubPalette.Surface, tween(SelectionMotionMs), label = "Chip fill")
    val textColor = if (selected) HubPalette.Accent else HubPalette.Ink
    val shape = RoundedCornerShape(18.dp)
    Box(
        Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).clip(shape).clickable(role = Role.Button, onClick = onClick)
            .semantics { if (selected) this.selected = true },
        contentAlignment = Alignment.Center,
    ) {
        Row(Modifier.border(1.dp, border, shape).background(fill, shape)
            .padding(horizontal = if (dense) 7.dp else 9.dp, vertical = if (icon != null) 6.dp else 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) Glyph(icon, HubPalette.Accent, 16.dp)
            Text(text, fontSize = 13.sp, color = textColor)
        }
    }
}
internal fun LibraryEntry.sourceLabel(): String = runCatching {
    URI(url).host?.removePrefix("www.")
}.getOrNull().orEmpty().ifBlank { source }

/** True when the importer found a title that is useful to a reader. */
internal fun LibraryEntry.hasCatalogTitle(): Boolean {
    return catalogTitle(this).isNotBlank()
}

internal fun catalogTitle(entry: LibraryEntry): String {
    val origin = entry.json.text("recoveryTitleOrigin")
    if (origin in setOf("user", "import-ai")) return entry.json.text("title").trim()
    if (entry.url.isBlank()) return entry.readerTitle.trim()
    if (entry.json.optBoolean("recoveryTitleFromCaption")) return ""
    val title = entry.readerTitle.trim()
    val sourceHost = runCatching { URI(entry.url).host }.getOrNull()
    if (origin == "fallback" && title.equals(sourceHost, ignoreCase = true)) return ""
    val raw = entry.json.text("recoverySourceHeading").ifBlank { entry.title }
    val author = entry.web?.text("author").orEmpty()
        .ifBlank { entry.json.optJSONObject("publication")?.text("author").orEmpty() }
        .ifBlank { entry.json.optJSONObject("recoveryPreviewMetadata")?.text("author").orEmpty() }
    if (entry.source == "Instagram" && splitInstagramHeading(raw).second != null) return ""
    if (sameReaderText(title, entry.sourceReaderBody)) return ""
    return importPreviewTitle(title, author, entry.description.ifBlank { entry.sourceReaderBody }, entry.source)
}

/**
 * The catalogue is intentionally a scan surface.  Keep its title compact and
 * leave the immutable, full source title to the detail reader.  The thresholds
 * are content based rather than viewport guesses: a long title gets a slightly
 * smaller type size, then a bounded number of lines with a visible ellipsis.
 */
internal fun compactCatalogTitle(raw: String): String = raw.replace(Regex("\\s+"), " ").trim()

internal fun catalogTitleFontSize(title: String, columns: Int): Float {
    val base = when (columns) {
        1 -> 14f
        2 -> 13f
        else -> 12f
    }
    val length = title.codePointCount(0, title.length)
    return when {
        length > 120 -> maxOf(10.5f, base - 2f)
        length > 84 -> maxOf(11f, base - 1.25f)
        length > 56 -> maxOf(11.5f, base - .65f)
        else -> base
    }
}

internal fun catalogTitleMaxLines(columns: Int): Int = if (columns == 1) 2 else 3

private val catalogShortDate = java.time.format.DateTimeFormatter.ofPattern("d MMM", java.util.Locale.forLanguageTag("ru-RU"))

internal fun relativeMaterialDate(savedAt: Long): String {
    if (savedAt <= 0L) return ""
    val date = java.time.Instant.ofEpochMilli(savedAt).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
    val days = java.time.temporal.ChronoUnit.DAYS.between(date, java.time.LocalDate.now()).coerceAtLeast(0)
    return when {
        days == 0L -> "сегодня"
        days == 1L -> "вчера"
        days < 7L -> "$days дн."
        else -> date.format(catalogShortDate)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LibraryCatalog(
    all: List<LibraryEntry>,
    visible: List<LibraryEntry>,
    store: LibraryStore,
    selectedSources: List<String>,
    topic: String?,
    columns: Int,
    feedView: Boolean,
    filters: MaterialFilters,
    collectionName: String?,
    query: String,
    filterToken: String,
    filtering: Boolean,
    filterError: String?,
    onAdd: () -> Unit,
    onOpenSettings: () -> Unit = {},
    onSearch: (() -> Unit)? = null,
    onSource: (String) -> Unit,
    onTopic: (String?) -> Unit,
    onFilters: () -> Unit,
    onOpen: (String) -> Unit,
    onOpenSlide: ((String, String) -> Unit)? = null,
    onOpenOrdered: ((String, String?, List<String>) -> Unit)? = null,
    topicSection: String? = null,
    onEditMaterial: ((String) -> Unit)? = null,
    projectReasons: Map<String, String> = emptyMap(),
    onRetryProject: ((String) -> Unit)? = null,
    onOpenProjectSource: ((String) -> Unit)? = null,
    onAttachProject: ((String) -> Unit)? = null,
    sourceDisplayMode: SourceDisplayMode,
    sourceIconShape: SourceIconShape = SourceIconShape.ROUND,
    onSourceSettings: () -> Unit,
    onLayoutSelect: (Int, Boolean) -> Unit = { _, _ -> },
    onChooseLayout: () -> Unit = {},
    savedTopics: List<String> = emptyList(),
    illustratedTopics: Boolean = true,
    projectId: String = "",
    topicCovers: Map<String, TopicCoverPreset> = emptyMap(),
    illustratedOverrides: Set<String> = emptySet(),
    topicPhotos: Map<String, java.io.File> = emptyMap(),
    topicAppearanceRevision: Int = 0,
    onChangeTopicPhoto: suspend (String, android.net.Uri?) -> Unit = { _, _ -> },
    onChooseTopicCover: (String, TopicCoverPreset?) -> Unit = { _, _ -> },
    onNewTopic: () -> Unit = {},
    onTopicSettings: () -> Unit = {},
    topicLabels: Map<String, String> = emptyMap(),
    onChooseTopicLabel: (String, String) -> Unit = { _, _ -> },
    onBrowseTags: (() -> Unit)? = null,
    onBackToSearch: (() -> Unit)? = null,
) {
    val topicGroups = remember(all, savedTopics) { catalogTopicGroups(all, savedTopics) }
    fun topicTitle(name: String): String = topicLabels[name] ?: when (name) {
        ALL_TOPICS_COVER -> ALL_TOPICS_LABEL
        "Без темы" -> "Входящие"
        else -> name
    }
    var topicMenu by rememberSaveable { mutableStateOf(false) }
    var sourceMenu by rememberSaveable { mutableStateOf(false) }
    var topicsOpen by rememberSaveable { mutableStateOf(false) }
    var sourcesOpen by rememberSaveable { mutableStateOf(false) }
    val sources = remember(all, selectedSources) {
        val ranked = catalogSources(all)
        ranked + selectedSources.filter { key -> ranked.none { it.key == key } }.map { CatalogSource(it, 0) }
    }
    val grid = rememberLazyGridState()
    val androidContext = androidx.compose.ui.platform.LocalContext.current
    val topicIcons = remember(androidContext, projectId) { TopicIconPreferences(androidContext, projectId) }
    var manualIcons by remember(topicIcons, topicAppearanceRevision) { mutableStateOf(topicIcons.read()) }
    var iconTopic by rememberSaveable { mutableStateOf<String?>(null) }
    var editLegacyIcon by rememberSaveable { mutableStateOf(false) }
    var labelTopic by rememberSaveable { mutableStateOf<String?>(null) }
    var coverBusy by remember { mutableStateOf(false) }
    var coverError by rememberSaveable { mutableStateOf<String?>(null) }
    val coverScope = rememberCoroutineScope()
    fun changePhoto(name: String, uri: android.net.Uri?, onSaved: () -> Unit) {
        if (coverBusy) return
        coverBusy = true
        coverError = null
        coverScope.launch {
            try {
                onChangeTopicPhoto(name, uri)
                onSaved()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                coverError = if (uri == null) "Не удалось изменить обложку" else "Не удалось открыть изображение. Выберите другой файл."
            } finally {
                coverBusy = false
            }
        }
    }
    fun editCover(name: String) {
        iconTopic = name
        editLegacyIcon = false
        coverError = null
    }
    val activeFilterCount = filters.conditionCount - (if (filters.section == null) 0 else 1) +
        listOf(topic != null, topicSection != null, selectedSources.isNotEmpty(),
            collectionName != null, query.isNotBlank()).count { it }
    val fontScale = LocalDensity.current.fontScale
    val selectedLayout = CatalogLayout.selected(columns, feedView)
    val rows = selectedLayout == CatalogLayout.Rows
    val projectView = selectedLayout == CatalogLayout.Project
    val placements = remember(visible, selectedLayout, fontScale) {
        catalogPlacements(visible, selectedLayout, largeText = fontScale >= 1.5f)
    }
    val placementById = remember(placements) { placements.associateBy { it.entry.id } }
    val orderedIds = remember(placements) { placements.map { it.entry.id } }
    fun open(entry: LibraryEntry, attachment: String? = null) {
        if (onOpenOrdered != null) onOpenOrdered(entry.id, attachment, orderedIds)
        else if (attachment != null && onOpenSlide != null) onOpenSlide(entry.id, attachment)
        else onOpen(entry.id)
    }
    val fingerprint = listOf(selectedSources.sorted(), topic, topicSection, filters, filterToken).toString()
    var previous by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(fingerprint) }
    LaunchedEffect(fingerprint) {
        if (previous != fingerprint) {
            grid.scrollToItem(if (grid.firstVisibleItemIndex == 0) 0 else 1)
            previous = fingerprint
        }
    }
    val density = when (selectedLayout) {
        CatalogLayout.Feed -> CatalogDensity.Feed
        CatalogLayout.TwoColumns -> CatalogDensity.TwoColumns
        CatalogLayout.ThreeColumns -> CatalogDensity.ThreeColumns
        else -> null
    }
    val densityStep by rememberUpdatedState<(Boolean) -> Unit> { denser ->
        val next = density?.step(denser) ?: if (denser) CatalogDensity.TwoColumns else CatalogDensity.Feed
        if (next != density) onLayoutSelect(next.columns, next.feed)
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(catalogPage).testTag("unified-catalog")) {
        val inset = 8.dp
        val tileGap = 3.dp
        val contentWidth = (maxWidth - inset * 2).coerceAtLeast(1.dp)
        val reelWidth = ((contentWidth - tileGap) / 2).coerceAtLeast(1.dp)
        val reelHeight = reelWidth / CatalogReelRatio
        LazyVerticalGrid(
            columns = GridCells.Fixed(CatalogSpan),
            state = grid,
            modifier = Modifier.fillMaxSize().testTag("material-grid")
                .catalogDensityGesture(!rows && !projectView && fontScale < 1.5f && !filtering && visible.isNotEmpty(), isOnMaterial = { point ->
                    val items = grid.layoutInfo.visibleItemsInfo
                    val overlay = items.firstOrNull { it.key == "catalog-controls" }
                    val insideControls = overlay != null &&
                        point.y >= overlay.offset.y && point.y < overlay.offset.y + overlay.size.height
                    !insideControls && items.any { item ->
                        item.key in placementById && point.x >= item.offset.x && point.x < item.offset.x + item.size.width &&
                            point.y >= item.offset.y && point.y < item.offset.y + item.size.height
                    }
                }, onStep = { densityStep(it) }),
            contentPadding = PaddingValues(start = inset, end = inset, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(tileGap),
            horizontalArrangement = Arrangement.spacedBy(tileGap),
        ) {
            item(key = "catalog-topics-and-sources", span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.testTag("catalog-topics-and-sources")) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("library-brand")
                        .padding(start = 3.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        androidx.compose.foundation.Image(
                            androidx.compose.ui.res.painterResource(com.inspira.app.R.drawable.knowledge_hub_mark),
                            null, Modifier.size(34.dp),
                        )
                        Column(Modifier.weight(1f).semantics {
                            customActions = listOf(CustomAccessibilityAction("Настройки приложения") {
                                onOpenSettings()
                                true
                            })
                        }) {
                            Text("Knowledge Hub", Modifier.semantics { heading() }, fontSize = 20.sp,
                                lineHeight = 23.sp, fontWeight = FontWeight.Bold, color = HubPalette.Ink)
                            if (fontScale < 1.5f) {
                                Text("Ваша интеллектуальная медиатека", fontSize = 11.sp, lineHeight = 14.sp, color = HubPalette.Muted)
                            }
                        }
                        onSearch?.let { HubIcon("search", "Поиск в библиотеке", it) }
                        CatalogMoreMenu("Прочее · темы", topicMenu, { topicMenu = it }) {
                            DropdownMenuItem(text = { Text("Все темы") }, onClick = { topicMenu = false; topicsOpen = true })
                            onBrowseTags?.let { browse ->
                                DropdownMenuItem(text = { Text("Теги") }, onClick = { topicMenu = false; browse() })
                            }
                            DropdownMenuItem(text = { Text("Новая тема") }, onClick = { topicMenu = false; onNewTopic() })
                            DropdownMenuItem(text = { Text("Оформление тем") }, onClick = { topicMenu = false; onTopicSettings() })
                            DropdownMenuItem(text = { Text("Настройки приложения") },
                                onClick = { topicMenu = false; onOpenSettings() })
                        }
                    }
                    TopicRails(topicGroups, all.size, topic, manualIcons, illustratedTopics, topicCovers, illustratedOverrides, topicPhotos, topicLabels, onTopic,
                        onEditIcon = ::editCover)
                    CatalogSourcesHeader(sources, selectedSources, sourceDisplayMode, sourceIconShape, menuOpen = sourceMenu,
                        onMenuOpen = { sourceMenu = it }, onAll = { sourceMenu = false; sourcesOpen = true },
                        onSourceSettings = { sourceMenu = false; onSourceSettings() }, onSource = onSource)
                }
            }
            stickyHeader(key = "catalog-controls") {
                Column(Modifier.fillMaxWidth().background(catalogFrost).testTag("catalog-controls")) {
                    CatalogLayoutBar(columns, feedView, activeFilterCount, onFilters, onLayoutSelect)
                    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        val label = when {
                            filtering -> "Поиск…"
                            filterError != null -> "Ошибка"
                            else -> materialCount(visible.size)
                        }
                        Row(Modifier.weight(1f).padding(vertical = 3.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                            val topicLabel = "Проект".takeIf { projectView } ?: collectionName ?: topic?.let(::topicTitle)
                                ?: query.takeIf { it.startsWith("#") } ?: filters.tags.singleOrNull()?.let { "#$it" }
                                ?: topicTitle(ALL_TOPICS_COVER)
                            Text(topicLabel, Modifier.weight(1f, fill = false).testTag("catalog-scope")
                                .semantics { contentDescription = topicLabel }, fontSize = 11.sp, lineHeight = 14.sp,
                                color = HubPalette.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("·", color = HubPalette.Muted, fontSize = 10.sp)
                            Text(label, Modifier.testTag("catalog-count"),
                                fontSize = 10.sp, lineHeight = 13.sp, color = HubPalette.Muted, maxLines = 1)
                            val criteria = listOfNotNull(
                                topicSection?.let { if (it == UnassignedSection) "Без раздела" else it },
                                selectedSources.takeIf { it.isNotEmpty() }?.joinToString(", ", transform = ::catalogSourceLabel),
                                query.takeIf { it.isNotBlank() }?.let { "«$it»" },
                                filters.formats.takeIf { it.isNotEmpty() }?.joinToString(", "),
                                filters.tags.takeIf { it.isNotEmpty() }?.joinToString(", ") { "#$it" },
                                filters.notes.takeIf { it.isNotEmpty() }?.joinToString(", "),
                                "Период".takeIf { filters.hasPeriod },
                                filters.sort.takeIf { it != SortNewest },
                            ).joinToString(" · ")
                            if (criteria.isNotBlank()) Text("· $criteria", Modifier.weight(1f, fill = false)
                                .testTag("catalog-active-criteria"),
                                fontSize = 10.sp, lineHeight = 13.sp, color = HubPalette.Muted,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        CatalogLayoutOptions(selectedLayout, fontScale >= 1.5f, onChooseLayout,
                            Modifier.widthIn(min = 48.dp, max = 116.dp))
                    }
                }
            }
            if (onBackToSearch != null) item(key = "catalog-back-to-search", span = { GridItemSpan(maxLineSpan) }) {
                TextButton(onClick = onBackToSearch, modifier = Modifier.heightIn(min = 48.dp)
                    .testTag("catalog-back-to-search")) {
                    Glyph("back", HubPalette.Accent, 18.dp)
                    Spacer(Modifier.width(6.dp))
                    Text("К результатам поиска")
                }
            }
            when {
                filtering -> item(key = "search-progress", span = { GridItemSpan(maxLineSpan) }) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                projectView && visible.isEmpty() -> item(key = "empty-project", span = { GridItemSpan(maxLineSpan) }) {
                    if (all.isEmpty()) HubScreenState("folder", "Нет материалов для восстановления",
                        detail = "Здесь появятся записи без содержимого или доступной обложки.")
                    else HubScreenState("filter", filterError ?: "Нет подходящих материалов",
                        detail = "Измените фильтры проекта, чтобы увидеть другие записи.")
                }
                visible.isEmpty() -> item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                    Column(Modifier.fillMaxWidth().padding(vertical = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(filterError ?: if (all.isEmpty()) "Библиотека пока пуста" else "Нет подходящих материалов",
                            fontWeight = FontWeight.SemiBold)
                        if (all.isEmpty()) TextButton(onClick = onAdd) { Text("Добавить материал") }
                    }
                }
                else -> items(placements, key = { it.entry.id }, span = { GridItemSpan(it.span) }) { placement ->
                    val entry = placement.entry
                    val compact = placement.span < CatalogSpan
                    Box(Modifier.fillMaxWidth()) {
                        if (projectView) {
                            CatalogProjectRow(entry, projectReasons[entry.id].orEmpty(), onEditMaterial?.let { edit -> { edit(entry.id) } },
                                onRetryProject?.let { retry -> { retry(entry.id) } },
                                onOpenProjectSource?.let { show -> { show(entry.url) } },
                                onAttachProject?.let { attach -> { attach(entry.id) } }) { open(entry) }
                        } else {
                            val media = remember(entry, store) { entry.catalogCoverMedia(store, useCarouselSlide = true) }
                            MaterialTile(entry, store, if (compact) selectedLayout.columns.coerceAtLeast(2) else 1,
                                feedView = !rows && (!compact || selectedLayout == CatalogLayout.Automatic),
                                selectedTopic = topic, onEdit = onEditMaterial?.let { edit -> { edit(entry.id) } },
                                onOpenSlide = { attachment -> open(entry, attachment) },
                                adaptiveMedia = media, fixedCoverRatio = placement.coverRatio,
                                fixedCoverHeight = when {
                                    placement.matchReelHeight || selectedLayout == CatalogLayout.Automatic && compact -> reelHeight
                                    compact -> ((contentWidth + tileGap) * placement.span / CatalogSpan - tileGap)
                                        .coerceAtLeast(1.dp) / placement.coverRatio
                                    else -> null
                                },
                                catalogLayout = selectedLayout) { open(entry) }
                        }
                    }
                }
            }
        }
    }
    if (topicsOpen) CatalogIndexSheet("Темы", topicTitle(ALL_TOPICS_COVER), topicGroups, topic,
        onClose = { topicsOpen = false }, labelFor = { topicTitle(it) },
        onCreate = { topicsOpen = false; onNewTopic() },
        allCount = all.size, leading = { name ->
            val key = name ?: ALL_TOPICS_COVER
            val photo = topicPhotos[key]
            val explicitCover = topicCovers[key]
            if (illustratedTopics || key in illustratedOverrides || photo != null) {
                val preset = explicitCover ?: name?.let { topicCoverFor(it).takeIf { _ -> manualIcons[it] == null } }
                TopicThumbnail(name, preset, manualIcons[key], photo)
            } else TopicIllustration(name ?: ALL_TOPICS_LABEL, 32.dp, manualIcons[key] ?: TopicIcon.Layers.takeIf { name == null })
        }, onEdit = { name ->
            topicsOpen = false
            editCover(name)
        }) { name ->
        topicsOpen = false
        if (name != topic) onTopic(name)
    }
    if (sourcesOpen) CatalogIndexSheet("Источники", "Все источники",
        sources.filter { it.key != ALL_CATALOG_SOURCES }.map { it.key to it.count },
        selected = null, selectedKeys = selectedSources,
        onClose = { sourcesOpen = false }, labelFor = ::catalogSourceLabel,
        allCount = all.size, leading = { key ->
            SourceIcon(key ?: ALL_CATALOG_SOURCES, Modifier.size(HubDimensions.SourceBadge), monochrome = false, shape = sourceIconShape)
        }) { name ->
        onSource(name ?: ALL_CATALOG_SOURCES)
    }
    iconTopic?.let { name ->
        val editLabel = { labelTopic = name; iconTopic = null }
        val title = if (name == ALL_TOPICS_COVER) ALL_TOPICS_LABEL else name
        if (editLegacyIcon) {
            TopicIconPicker(title, manualIcons[name], { if (!coverBusy) iconTopic = null }, onEditLabel = editLabel,
                busy = coverBusy, error = coverError) { icon ->
                changePhoto(name, null) {
                    if (icon != null) onChooseTopicCover(name, null)
                    topicIcons.set(name, icon)
                    manualIcons = topicIcons.read()
                    iconTopic = null
                }
            }
        } else TopicCoverPicker(title, topicCovers[name], topicPhotos[name], coverBusy, coverError, { iconTopic = null },
            onLegacy = { editLegacyIcon = true; coverError = null }, onEditLabel = editLabel,
            onResetPhoto = { changePhoto(name, null) {} },
            onImport = { uri -> changePhoto(name, uri) {} }) { preset ->
            changePhoto(name, null) {
                topicIcons.set(name, null)
                manualIcons = topicIcons.read()
                onChooseTopicCover(name, preset)
                iconTopic = null
            }
        }
    }
    labelTopic?.let { name ->
        TopicLabelSheet(if (name == ALL_TOPICS_COVER) ALL_TOPICS_LABEL else name, topicLabels[name].orEmpty(), onClose = { labelTopic = null }) { label ->
            onChooseTopicLabel(name, label)
            labelTopic = null
        }
    }
}

@Composable
private fun CatalogSourcesHeader(
    sources: List<CatalogSource>,
    selected: List<String>,
    mode: SourceDisplayMode,
    iconShape: SourceIconShape,
    menuOpen: Boolean,
    onMenuOpen: (Boolean) -> Unit,
    onAll: () -> Unit,
    onSourceSettings: () -> Unit,
    onSource: (String) -> Unit,
) {
    val pinned = listOf("Instagram", "YouTube", "Pinterest", "X")
    val ordered = remember(sources) {
        val byKey = sources.associateBy(CatalogSource::key)
        val extra = sources.filter { it.key !in pinned + listOf(ALL_CATALOG_SOURCES, "Internet", "Файлы") }
        pinned.map { byKey[it] ?: CatalogSource(it, 0) } + extra +
            listOfNotNull(byKey["Internet"], byKey["Файлы"])
    }
    val unfiltered = selected.isEmpty()
    val railShape = RoundedCornerShape(24.dp)
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(railShape).background(HubPalette.Surface)
        .border(1.dp, HubPalette.Soft, railShape).testTag("catalog-source-surface"), verticalAlignment = Alignment.CenterVertically) {
        val resetLabel = if (unfiltered) "Все источники" else "Сбросить выбор источников"
        Box(Modifier.size(HubDimensions.TouchTarget)
            .then(if (unfiltered) Modifier else Modifier.clickable(role = Role.Button) {
                onSource(ALL_CATALOG_SOURCES)
            })
            .semantics {
                this.selected = unfiltered
                if (!unfiltered) contentDescription = resetLabel
                else hideFromAccessibility()
            }
            .testTag("catalog-source-Все"), contentAlignment = Alignment.Center) {
            if (!unfiltered) Glyph("back", HubPalette.Danger, 18.dp)
        }
        Box(Modifier.weight(1f)) {
            CatalogSourceRail(ordered, selected, mode, iconShape, onSourceSettings, onSource, tiles = true)
        }
        CatalogMoreMenu("Прочее · источники", menuOpen, onMenuOpen) {
            DropdownMenuItem(text = { Text("Все источники") }, onClick = onAll)
            DropdownMenuItem(text = { Text("Настройки источников") }, onClick = onSourceSettings)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable internal fun CatalogSourceRail(sources: List<CatalogSource>, selectedSource: String, onSource: (String) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val preferences = remember(context) { CatalogSourcePreferences(context) }
    var modeName by rememberSaveable { mutableStateOf(preferences.mode.name) }
    val mode = SourceDisplayMode.valueOf(modeName)
    var iconShape by rememberSaveable { mutableStateOf(preferences.shape) }
    var settings by rememberSaveable { mutableStateOf(false) }
    CatalogSourceRail(sources, listOf(selectedSource), mode, iconShape, { settings = true }, onSource)
    if (settings) CatalogSourceAppearanceSheet(mode, iconShape, { settings = false }, onShape = {
        iconShape = it
        preferences.shape = it
    }, onSelect = {
        modeName = it.name
        preferences.mode = it
    })
}

@Composable private fun CatalogSourceRail(
    sources: List<CatalogSource>, selectedSources: List<String>, mode: SourceDisplayMode, iconShape: SourceIconShape,
    onSettings: () -> Unit, onSource: (String) -> Unit,
    tiles: Boolean = false,
) {
    val ordered = remember(sources, tiles) { if (tiles) sources else orderedCatalogSources(sources) }
    val rail = rememberLazyListState()
    val scope = rememberCoroutineScope()
    // Reflowing labels or reranking sources can move the active tab outside the viewport.
    val mostRecent = selectedSources.lastOrNull() ?: ALL_CATALOG_SOURCES
    val activeIndex = ordered.indexOfFirst { it.key == mostRecent }
    LaunchedEffect(mode, activeIndex, mostRecent) {
        if (activeIndex >= 0) {
            withFrameNanos { }
            val layout = rail.layoutInfo
            val item = layout.visibleItemsInfo.firstOrNull { it.index == activeIndex }
            if (item == null || item.offset < layout.viewportStartOffset ||
                item.offset + item.size > layout.viewportEndOffset) rail.scrollToItem(activeIndex)
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val iconSlot = if (tiles && mode == SourceDisplayMode.ICONS) {
            val visibleSlots = (maxWidth / HubDimensions.TouchTarget).toInt().coerceIn(1, ordered.size.coerceAtLeast(1))
            (maxWidth / visibleSlots).coerceAtMost(56.dp)
        } else null
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            LazyRow(Modifier.weight(1f).then(if (tiles) Modifier else Modifier.selectableGroup()).testTag("catalog-source-rail"), state = rail,
                contentPadding = PaddingValues(0.dp),
                horizontalArrangement = Arrangement.spacedBy(if (tiles) 0.dp else 5.dp)) {
                items(ordered, key = { it.key }) { source ->
                    val allSources = source.key == ALL_CATALOG_SOURCES
                    val active = source.key in selectedSources || allSources && selectedSources.isEmpty()
                    val label = catalogSourceLabel(source.key)
                    val interaction = remember { MutableInteractionSource() }
                    val pressed by interaction.collectIsPressedAsState()
                    var tooltip by remember(source.key) { mutableStateOf(false) }
                    val tooltipGap = with(LocalDensity.current) { 6.dp.roundToPx() }
                    val tooltipPosition = remember(tooltipGap) {
                        object : androidx.compose.ui.window.PopupPositionProvider {
                            override fun calculatePosition(anchorBounds: androidx.compose.ui.unit.IntRect,
                                windowSize: androidx.compose.ui.unit.IntSize, layoutDirection: androidx.compose.ui.unit.LayoutDirection,
                                popupContentSize: androidx.compose.ui.unit.IntSize): androidx.compose.ui.unit.IntOffset =
                                sourceTooltipPosition(anchorBounds, windowSize, popupContentSize, tooltipGap)
                        }
                    }
                    LaunchedEffect(tooltip) { if (tooltip) { kotlinx.coroutines.delay(2200); tooltip = false } }
                    Box {
                        Box(
                            Modifier.then(if (iconSlot != null) Modifier.width(iconSlot) else Modifier)
                                .sizeIn(minWidth = HubDimensions.TouchTarget, minHeight = HubDimensions.TouchTarget,
                                maxWidth = if (tiles) 162.dp else 200.dp)
                                .combinedClickable(interactionSource = interaction, indication = null,
                                    role = if (tiles) Role.Button else Role.Tab, onClick = { onSource(source.key) },
                                    onLongClickLabel = "Показать название источника", onLongClick = { tooltip = true })
                                .semantics { selected = active; stateDescription = materialCount(source.count); contentDescription = label }
                                .testTag("catalog-source-${source.key}").padding(horizontal = 2.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            val tint by animateColorAsState(
                                when {
                                    active -> HubPalette.Selected
                                    pressed -> HubPalette.Soft
                                    else -> Color.Transparent
                                }, tween(SelectionMotionMs), label = "Source selection",
                            )
                            Row(Modifier.background(tint, RoundedCornerShape(18.dp))
                                .padding(horizontal = 4.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(if (tiles) 5.dp else 6.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                val showIcon = mode != SourceDisplayMode.NAMES
                                val showName = mode != SourceDisplayMode.ICONS
                                if (showIcon) SourceIcon(source.key,
                                    Modifier.size(if (tiles) HubDimensions.CatalogSourceBadge else HubDimensions.SourceBadge),
                                    monochrome = false, shape = iconShape)
                                if (showName) {
                                    Text(label, fontSize = if (tiles) 12.sp else 13.sp,
                                        lineHeight = 16.sp, fontWeight = FontWeight.Medium,
                                        color = if (active) HubPalette.Accent else HubPalette.Ink,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                        if (tooltip) androidx.compose.ui.window.Popup(popupPositionProvider = tooltipPosition,
                            onDismissRequest = { tooltip = false }) {
                            Surface(shape = RoundedCornerShape(8.dp), color = HubPalette.Ink,
                                modifier = Modifier.testTag("source-tooltip-${source.key}")) {
                                Text(label, Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                    color = HubPalette.Surface, fontSize = 12.sp)
                            }
                        }
                    }
                }
                if (!tiles) item(key = "source-settings") {
                    Box(Modifier.size(48.dp).clip(RoundedCornerShape(10.dp))
                        .clickable(role = Role.Button, onClick = onSettings).testTag("catalog-source-settings")
                        .semantics { contentDescription = "Настройки источников" }, contentAlignment = Alignment.Center) {
                        Glyph("tune", HubPalette.Muted, 18.dp)
                    }
                }
            }
            if (!tiles) HubIcon("next", "Следующие источники", {
                val visible = rail.layoutInfo.visibleItemsInfo
                val next = visible.lastOrNull()?.index ?: return@HubIcon
                scope.launch { rail.animateScrollToItem(maxOf(rail.firstVisibleItemIndex + 1, next)) }
            }, enabled = rail.canScrollForward, glyphSize = 14.dp)
        }
    }
}

@Composable internal fun CatalogSourceAppearanceSheet(
    mode: SourceDisplayMode, iconShape: SourceIconShape, onClose: () -> Unit,
    onShape: (SourceIconShape) -> Unit, onSelect: (SourceDisplayMode) -> Unit,
) {
    RecoverySheet(onDismiss = onClose, containerColor = HubPalette.Background) {
        Column(Modifier.fillMaxWidth().padding(horizontal = HubDimensions.PagePadding)) {
            RecoverySheetHeader("Настройки источников", "Закрыть настройки источников", onClose)
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
                .padding(vertical = HubDimensions.ItemGap), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Вид строки источников", style = HubType.CardTitle)
                Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    SourceDisplayMode.entries.forEach { option ->
                        HubSelectionRow(option.label, mode == option, onClick = { onSelect(option) },
                            modifier = Modifier.testTag("source-mode-${option.name}"))
                    }
                }
                Text("Форма значков", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SourceIconShape.entries.forEach { option ->
                        Column(Modifier.weight(1f).heightIn(min = 60.dp).clip(RoundedCornerShape(10.dp))
                            .background(if (iconShape == option) HubPalette.Soft else HubPalette.Surface)
                            .selectable(iconShape == option, role = Role.RadioButton) { onShape(option) }
                            .testTag("source-shape-${option.name}").padding(6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)) {
                            SourceIcon("Instagram", Modifier.size(HubDimensions.CatalogSourceBadge), monochrome = false, shape = option)
                            Text(option.label, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                color = if (iconShape == option) HubPalette.Accent else HubPalette.Ink, fontSize = 12.sp)
                        }
                    }
                }
                Text("Сайты и файлы всегда находятся в конце. Название значка можно увидеть удержанием.",
                    color = HubPalette.Muted, fontSize = 12.sp, lineHeight = 17.sp)
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}


@Composable
private fun CatalogProjectRow(entry: LibraryEntry, reason: String, onEdit: (() -> Unit)?,
    onRetry: (() -> Unit)?, onSource: (() -> Unit)?, onAttach: (() -> Unit)?, onOpen: () -> Unit) {
    val issueStatus = remember(entry.error) { importIssuePresentation(entry.error)?.let { it.catalogStatus ?: it.summary } }
    Row(Modifier.fillMaxWidth().catalogGlass(9.dp, 1.dp, HubPalette.Surface)
        .clickable(role = Role.Button, onClickLabel = "Открыть материал", onClick = onOpen)
        .testTag("project-material-${entry.id}").padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        SourceIcon(entry.catalogSourceKey(), Modifier.size(24.dp), originUrl = entry.url)
        Column(Modifier.weight(1f)) {
            val title = if (entry.isNotesLink() && maxMessagePath(entry.url) != null &&
                entry.json.text("recoveryTitleOrigin") !in setOf("user", "import-ai")) "Сообщение в MAX"
                else catalogTitle(entry).ifBlank { if (entry.savedInNotes) "Заметка" else entry.catalogSourceName() }
            Text(title, style = HubType.CardTitle, color = HubPalette.Ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val status = if (reason == "Содержимое недоступно" && !entry.needsImport) issueStatus ?: reason else reason
            if (status.isNotBlank()) Text(status, style = HubType.Metadata, color = HubPalette.Muted)
            if (issueStatus != null && issueStatus != status && !entry.needsImport) {
                Text(issueStatus, style = HubType.Metadata, color = HubPalette.Muted)
            }
        }
        if (entry.url.isNotBlank() && !entry.needsImport) {
            if (onSource != null) HubIcon("link", "Открыть исходную ссылку", onSource)
            if (onAttach != null) HubIcon("attach", "Прикрепить файл к материалу", onAttach)
        }
        if (entry.url.isNotBlank() && !entry.needsImport && onRetry != null) {
            HubIcon("reset", "Повторить загрузку", onRetry)
        } else if (entry.savedInNotes && onEdit != null) {
            HubIcon("edit", "Редактировать заметку", onEdit)
        }
    }
}

@Composable
internal fun CatalogLayoutSheet(columns: Int, feedView: Boolean, onClose: () -> Unit,
    onReels: () -> Unit, onSelect: (Int, Boolean) -> Unit) {
    val selectedLayout = CatalogLayout.selected(columns, feedView)
    val singleColumn = LocalDensity.current.fontScale >= 1.5f
    RecoverySheet(onDismiss = onClose, containerColor = HubPalette.Background) {
        Column(Modifier.fillMaxWidth()
            .navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 6.dp)) {
            RecoverySheetHeader("Вид каталога", "Закрыть вид каталога", onClose)
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).testTag("catalog-layout-choices")) {
                if (singleColumn) {
                    Text("При крупном шрифте материалы показаны в один столбец.",
                        modifier = Modifier.padding(vertical = 8.dp), color = HubPalette.Muted, style = HubType.Metadata)
                }
                Column(Modifier.selectableGroup()) {
                    for (layout in CatalogLayout.entries) {
                        val feed = layout == CatalogLayout.Feed
                        HubSelectionRow(layout.label, layout == selectedLayout, onClick = {
                            onSelect(if (feed) columns else layout.columns, feed)
                        }, leading = { CatalogLayoutPreview(layout.columns, feed, layout == selectedLayout) })
                    }
                }
                HorizontalDivider(color = HubPalette.Border, modifier = Modifier.padding(vertical = 4.dp))
                Row(Modifier.fillMaxWidth().heightIn(min = HubDimensions.TouchTarget)
                    .clip(RoundedCornerShape(HubDimensions.FieldRadius)).background(HubPalette.Surface)
                    .clickable(role = Role.Button, onClick = onReels)
                    .padding(horizontal = 10.dp, vertical = 6.dp).testTag("catalog-layout-reels"),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap)) {
                    CatalogLayoutPreview(1, feed = false, active = false, reels = true)
                    Text("Reels", Modifier.weight(1f), color = HubPalette.Ink, style = HubType.Body)
                    Glyph("next", HubPalette.Muted, 15.dp)
                }
            }
        }
    }
}

@Composable
private fun CatalogLayoutPreview(columns: Int, feed: Boolean, active: Boolean, reels: Boolean = false) {
    Canvas(Modifier.size(52.dp, 34.dp).then(if (reels) Modifier.testTag("catalog-layout-reels-preview") else Modifier)
        .background(HubPalette.Soft, RoundedCornerShape(7.dp)).padding(5.dp)) {
        val image = if (active) HubPalette.Accent.copy(alpha = .58f) else HubPalette.Muted.copy(alpha = .44f)
        val text = if (active) HubPalette.Accent else HubPalette.Muted
        val gap = 3.dp.toPx()
        if (reels) {
            val width = size.height * 9f / 16f
            val left = (size.width - width) / 2
            drawRoundRect(image, Offset(left, 0f), Size(width, size.height), CornerRadius(gap))
            drawLine(text, Offset(left + gap, size.height * .78f), Offset(left + width - gap, size.height * .78f), 1.dp.toPx())
            drawLine(text, Offset(left + gap, size.height * .89f), Offset(left + width * .66f, size.height * .89f), 1.dp.toPx())
            return@Canvas
        }
        if (columns == CatalogLayout.Project.columns && !feed) {
            for (row in 0..2) {
                val y = size.height / 3 * row
                drawCircle(image, 2.dp.toPx(), Offset(gap, y + gap))
                drawLine(text, Offset(gap * 2.5f, y + gap), Offset(size.width, y + gap), 1.dp.toPx())
            }
            return@Canvas
        }
        if (feed) {
            val height = (size.height - gap) / 2
            drawRect(image, Offset.Zero, Size(size.width, height))
            drawRect(image, Offset(0f, height + gap), Size(size.width, height))
            return@Canvas
        }
        if (columns == AutomaticCatalogColumns) {
            val cellWidth = (size.width - gap) / 2
            val cellHeight = size.height * .57f
            drawRect(image, Offset.Zero, Size(cellWidth, cellHeight))
            drawRect(image, Offset(cellWidth + gap, 0f), Size(cellWidth, cellHeight))
            drawRect(image, Offset(0f, cellHeight + gap), Size(size.width, size.height - cellHeight - gap))
            return@Canvas
        }
        if (columns == CatalogLayout.Rows.columns) {
            val side = (size.height - gap) / 2
            for (row in 0..1) {
                val y = row * (side + gap)
                drawRect(image, Offset(0f, y), Size(side, side))
                for (line in 1..2) {
                    val lineY = y + side * line / 3
                    drawLine(text, Offset(side + gap, lineY), Offset(size.width, lineY), 1.dp.toPx())
                }
            }
            return@Canvas
        }
        val cellWidth = (size.width - gap * (columns - 1)) / columns
        val cellHeight = (size.height - gap) / 2
        for (row in 0..1) for (column in 0 until columns) {
            val x = column * (cellWidth + gap)
            val y = row * (cellHeight + gap)
            drawRect(image, Offset(x, y), Size(cellWidth, cellHeight))
        }
    }
}

internal fun catalogTopicGroups(entries: List<LibraryEntry>, savedTopics: List<String>): List<Pair<String, Int>> {
    val counts = entries.groupingBy(LibraryEntry::topic).eachCount()
    val known = counts.keys + savedTopics + "Без темы"
    val represented = known.mapNotNull(::topicCoverFor).toSet()
    val ranked = known.map { it to counts.getOrDefault(it, 0) }
        .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })
    return ranked + TopicCoverPreset.entries.filterNot { it in represented }.map { it.label to 0 }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TopicRails(
    groups: List<Pair<String, Int>>,
    total: Int,
    selectedTopic: String?,
    manualIcons: Map<String, TopicIcon>,
    illustrated: Boolean,
    covers: Map<String, TopicCoverPreset>,
    illustratedOverrides: Set<String>,
    photos: Map<String, java.io.File>,
    labels: Map<String, String>,
    onSelect: (String?) -> Unit,
    onEditIcon: (String) -> Unit,
) {
    val rail = rememberLazyListState()
    val selectedIndex = groups.indexOfFirst { it.first == selectedTopic } + 1
    LaunchedEffect(selectedIndex) {
        withFrameNanos { }
        val info = rail.layoutInfo
        val selectedKey = selectedTopic ?: 0
        val selectedItem = info.visibleItemsInfo.firstOrNull { it.key == selectedKey }
        if (selectedItem == null || selectedItem.offset < info.viewportStartOffset ||
            selectedItem.offset + selectedItem.size > info.viewportEndOffset) {
            rail.scrollToItem(selectedIndex)
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val scale = LocalDensity.current.fontScale
        val gap = 5.dp
        val density = LocalDensity.current
        val tileWidth = if (illustrated && scale >= 1.5f) {
            (maxWidth * .42f).coerceIn(120.dp, 160.dp)
        } else if (illustrated) with(density) {
            ((constraints.maxWidth - gap.roundToPx() * 3) / 4).coerceAtLeast(1).toDp().coerceAtMost(138.dp)
        } else if (scale > 1.3f) 132.dp else 114.dp
        val tileHeight = if (scale >= 1.5f) 112.dp else (tileWidth * 1.13f).coerceIn(74.dp, 124.dp)
        LazyRow(Modifier.fillMaxWidth().testTag("topics-row-0"), state = rail,
            horizontalArrangement = Arrangement.spacedBy(gap),
            contentPadding = PaddingValues(vertical = 1.dp)) {
            item(key = 0) {
                val active = selectedTopic == null
                val action = Modifier.width(tileWidth).combinedClickable(role = Role.Tab, onLongClickLabel = "Оформление темы",
                    onLongClick = { onEditIcon(ALL_TOPICS_COVER) }, onClick = { onSelect(null) })
                    .testTag("topic-tile-all").semantics { selected = active; stateDescription = materialCount(total) }
                val photo = photos[ALL_TOPICS_COVER]
                val icon = manualIcons[ALL_TOPICS_COVER]
                val label = labels[ALL_TOPICS_COVER] ?: ALL_TOPICS_LABEL
                val cover = covers[ALL_TOPICS_COVER]
                if (illustrated || ALL_TOPICS_COVER in illustratedOverrides || photo != null) {
                    IllustratedTopicCard(label, cover, active, action.height(tileHeight), fallbackIcon = icon,
                        topic = ALL_TOPICS_LABEL, allTopics = icon == null && cover == null, compact = true, photo = photo)
                } else {
                    CompactTopicTile(ALL_TOPICS_LABEL, label, active, icon ?: TopicIcon.Layers, action)
                }
            }
            items(groups, key = { it.first }) { (name, count) ->
                val active = name == selectedTopic
                val action = Modifier.width(tileWidth)
                    .combinedClickable(role = Role.Button, onLongClickLabel = "Оформление темы",
                        onLongClick = { onEditIcon(name) }, onClick = { onSelect(name) })
                    .testTag("topic-tile-$name")
                    .semantics { selected = active; stateDescription = materialCount(count) }
                val label = labels[name] ?: if (name == "Без темы") "Входящие" else name
                val photo = photos[name]
                if (illustrated || name in illustratedOverrides || photo != null) {
                    val cover = covers[name] ?: topicCoverFor(name).takeIf { manualIcons[name] == null }
                    IllustratedTopicCard(label, cover, active, action.height(tileHeight), fallbackIcon = manualIcons[name],
                        topic = name, compact = true, photo = photo)
                } else {
                    CompactTopicTile(name, label, active, manualIcons[name], action)
                }
            }
        }
    }
}

@Composable
private fun CompactTopicTile(
    name: String, label: String, active: Boolean, icon: TopicIcon?, modifier: Modifier,
) {
    val tone = icon?.color ?: topicAppearance(name).color
    Column(modifier.heightIn(min = 70.dp).catalogGlass(12.dp, 0.dp, tone.surface)
        .then(if (active) Modifier.border(1.5.dp, HubPalette.Accent, RoundedCornerShape(12.dp)) else Modifier)
        .padding(horizontal = 5.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        TopicIllustration(name, 30.dp, icon, paintBackground = false)
        Text(label, fontSize = 11.sp, lineHeight = 13.sp, fontWeight = FontWeight.SemiBold,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MaterialTile(
    entry: LibraryEntry,
    store: LibraryStore,
    columns: Int,
    feedView: Boolean = false,
    cardTag: String = "material-${entry.id}",
    searchHint: String? = null,
    selectedTopic: String? = null,
    searchExcerpt: androidx.compose.ui.text.AnnotatedString? = null,
    compactList: Boolean = false,
    showTypeLabel: Boolean = false,
    onEdit: (() -> Unit)? = null,
    editLabel: String = "Изменить название, тему или раздел",
    onOpenSlide: ((String) -> Unit)? = null,
    adaptiveMedia: CatalogCoverMedia? = null,
    allowCoverFraming: Boolean = true,
    fixedCoverRatio: Float? = null,
    fixedCoverHeight: Dp? = null,
    catalogLayout: CatalogLayout? = null,
    onClick: () -> Unit,
) {
    val catalogRow = catalogLayout == CatalogLayout.Rows
    val onImageTitle = catalogLayout == CatalogLayout.TwoColumns && columns == 2
    val coverOnly = catalogLayout == CatalogLayout.ThreeColumns && columns == 3
    val fillCover = catalogLayout != null
    val row = catalogRow || (adaptiveMedia == null && columns == 1 && !feedView)
    val compact = columns == 3 && !feedView
    val media = adaptiveMedia ?: remember(entry, store) { entry.catalogCoverMedia(store) }
    val naturalCover = adaptiveMedia != null
    val needsIntrinsicRatio = naturalCover && fixedCoverRatio == null
    val cover = media.image
    val file = media.imageFile
    val video = media.video
    val videoFile = media.videoFile
    val motion = LocalCatalogCoverMotion.current
    val coverKey = catalogCoverKey(entry, cover)
    var previewBitmap by remember(coverKey) { mutableStateOf<Bitmap?>(null) }
    var decodedCoverRatio by remember(file, videoFile) { mutableStateOf<Float?>(null) }
    fun open() {
        motion?.preview?.select(coverKey, previewBitmap)
        onClick()
    }
    val reel = entry.isReel()
    val format = entry.format
    var framingAttachment by rememberSaveable(entry.id) { mutableStateOf<String?>(null) }
    val visuals = remember(entry) { galleryAssets(entry, null) }
    val isVideo = format == "Видео" || reel
    val title = remember(entry) { compactCatalogTitle(catalogTitle(entry)) }
    val cardDescription = displayText(if (entry.source == "Instagram") entry.readerBody else entry.description).trim()
    val missingVideo = isVideo && videoFile == null
    val storedVideos = if (missingVideo) entry.attachments.filter { it.text("mimeType").startsWith("video/") } else emptyList()
    val hiddenVideo = missingVideo && storedVideos.isNotEmpty() && storedVideos.all(entry::hidesMedia)
    val unavailableVideoStatus = when {
        hiddenVideo -> "Видео скрыто"
        youtubeVideoId(entry.url) != null -> "Видео в источнике"
        else -> "Видео не загружено"
    }
    val instagramPosterOnly = entry.source == "Instagram" && cover?.text("role") == "POSTER" &&
        file != null && entry.content.isEmpty()
    val issueStatus = remember(entry.error) { importIssuePresentation(entry.error)?.catalogStatus }
    val status = when (entry.state) {
        "QUEUED" -> "В очереди"
        "PROCESSING" -> "Обрабатывается"
        "CANCELLED" -> "Загрузка отменена"
        "PARTIAL" -> when {
            issueStatus != null -> issueStatus
            missingVideo -> unavailableVideoStatus
            isVideo -> "Видео офлайн"
            instagramPosterOnly -> "Сохранена только обложка"
            entry.web == null && file == null -> "Только ссылка"
            else -> "Сохранено частично"
        }
        "ERROR", "FAILED" -> issueStatus ?: "Ошибка загрузки"
        else -> unavailableVideoStatus.takeIf { missingVideo }
    }
    val hasPreview = media.hasPreview
    val kind = when (if (reel) "Видео" else format) {
        "Видео" -> "video"
        "Статья", "Документ", "Текст" -> "article"
        "Скан" -> "scan"
        "Фото" -> "image"
        "Карусель" -> "stack"
        else -> "link"
    }
    val typeLabel = if (reel) "Reels" else format
    val prefersVideoFrame = kind == "video" && videoFile != null
    val framing = cover?.let(entry::imageFraming)
    val posterRatio = if (file != null && fixedCoverRatio == null) rememberPhotoRatio(cover, file) else null
    val usesVideoGeometry = videoFile != null && (media.preferVideo || file == null)
    val sourceRatio = if (needsIntrinsicRatio && usesVideoGeometry) rememberVideoDisplayRatio(video, videoFile) ?: posterRatio
        else if (usesVideoGeometry) assetAspectRatio(video) ?: posterRatio else posterRatio ?: media.knownRatio
    val portrait = sourceRatio?.takeIf { it < 1f && (isVideo || kind in listOf("image", "stack", "scan") || instagramPosterOnly) }
    val fitPreview = !naturalCover && ((!feedView && portrait != null) || instagramPosterOnly || missingVideo)
    val coverRatio = if (naturalCover && !usesVideoGeometry) decodedCoverRatio ?: sourceRatio else sourceRatio
    val previewRatio = when {
        naturalCover -> coverRatio ?: when {
            media.portraitVideoHint -> 2f / 3f
            isVideo -> CatalogWideRatio
            else -> 1f
        }
        feedView -> CatalogWideRatio
        portrait != null -> portrait.coerceAtLeast(if (compact) .84f else .72f)
        compact -> 1f
        else -> 5f / 4f
    }
    var renderedPreviewRatio by remember(coverKey, feedView, columns, compactList) { mutableFloatStateOf(previewRatio) }
    val fitCover = !fillCover && (naturalCover || fitPreview)
    val slideCount = if (kind == "stack" && entry.content.isNotEmpty()) visuals.size else 0
    val duration = if (isVideo) videoTimeLabel(video.takeIf { videoFile != null }, videoFile) else null
    val measure = if (kind == "stack" && slideCount > 0) slideCount.toString() else duration
    val measureDescription = if (kind == "stack" && slideCount > 0) {
        val noun = when {
            slideCount % 100 in 11..14 -> "вложений"
            slideCount % 10 == 1 -> "вложение"
            slideCount % 10 in 2..4 -> "вложения"
            else -> "вложений"
        }
        "$slideCount $noun"
    } else duration?.let { "Продолжительность: $it" }
    val caption = title.takeUnless {
        kind in setOf("image", "stack") && !entry.hasCatalogTitle() && cardDescription.isBlank()
    }.orEmpty()
    val slides = remember(entry, store, feedView, fillCover) {
        if ((!feedView && !fillCover) || kind != "stack") emptyList() else visuals.mapNotNull { asset ->
            val mime = asset.text("mimeType")
            val local = if (mime.startsWith("video/")) store.usableVideoFile(asset)
                else store.localFile(asset)?.takeIf { it.isFile && it.length() > 0 }
            local?.let { asset to it }
        }
    }
    val swipeSlides = slides.size > 1
    val initialSlide = slides.indexOfFirst { it.first.text("id") == (media.video.takeIf { media.preferVideo } ?: cover)?.text("id") }
        .coerceAtLeast(0)
    val carouselPager = if (swipeSlides) rememberPagerState(
        initialPage = initialSlide,
        pageCount = { slides.size },
    ) else null
    val currentSlide = carouselPager?.let { slides.getOrNull(it.settledPage) }
    val settledSlide = currentSlide.takeIf { needsIntrinsicRatio }
    var decodedSlideRatio by remember(settledSlide?.first?.text("id"), settledSlide?.second) { mutableStateOf<Float?>(null) }
    val slideRatio = if (settledSlide == null) null else {
        val (asset, local) = settledSlide
        val ratio = if (asset.text("mimeType").startsWith("video/")) rememberVideoDisplayRatio(asset, local)
            else rememberPhotoRatio(asset, local)
        ratio.takeIf { asset.text("mimeType").startsWith("video/") } ?: decodedSlideRatio ?: ratio
    }
    val layoutRatio = fixedCoverRatio ?: if (naturalCover) (slideRatio ?: previewRatio).coerceIn(1f / 12f, 16f) else previewRatio
    val editAsset = framingAttachment?.let { id -> visuals.firstOrNull { it.text("id") == id } ?: cover?.takeIf { it.text("id") == id } }
    val editFile = editAsset?.let(store::localFile)?.takeIf { it.isFile && it.length() > 0 }
    val cardRadius = if (catalogLayout != null) 9.dp else HubDimensions.CardRadius
    val card = Modifier.fillMaxWidth()
        .then(if (coverOnly || onImageTitle) Modifier.semantics {
            if (coverOnly || caption.isBlank()) {
                contentDescription = caption.ifBlank { "$typeLabel · ${entry.catalogSourceName()}" }
            }
            if (status != null) stateDescription = status
        } else Modifier)
        .catalogGlass(cardRadius, 1.dp, HubPalette.Surface)
        .clickable(role = Role.Button, onClickLabel = "Открыть материал", onClick = ::open).testTag(cardTag)

    @Composable
    fun Metadata(showDate: Boolean = feedView, modifier: Modifier = Modifier) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            if (showTypeLabel) Text(typeLabel, color = HubPalette.Muted, fontSize = 11.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (status != null) Text(status, Modifier.testTag("material-status-${entry.id}"),
                style = HubType.Metadata, color = if (entry.state in setOf("ERROR", "FAILED")) HubPalette.Danger else HubPalette.Muted)
            SourceMetadataLine(entry.catalogSourceKey(), entry.catalogSourceName(), entry.url,
                Modifier.testTag("material-meta-${entry.id}"), entry.sourceLabel(), contentTag = entry.id,
                contextParts = if (feedView || row) catalogMetadataContext(entry, selectedTopic) else emptyList()) {
                if (!hasPreview) MediaCornerBadge(kind, typeLabel, measure, measureDescription,
                    compact = compact, contentTag = entry.id, onCover = false)
                if (showDate) relativeMaterialDate(entry.savedAt).takeIf(String::isNotBlank)?.let {
                    Text(it, Modifier.testTag("material-date-${entry.id}"), style = HubType.Metadata,
                        color = HubPalette.Muted, maxLines = 1)
                }
            }
        }
    }

    @Composable
    fun More(onCover: Boolean) {
        val edit = onEdit ?: return
        var expanded by remember { mutableStateOf(false) }
        Box {
            if (onCover) {
                Box(Modifier.size(HubDimensions.TouchTarget).clickable(role = Role.Button, onClick = { expanded = true })
                    .semantics { contentDescription = "Прочее" }.testTag("material-edit-${entry.id}"),
                    contentAlignment = Alignment.Center) {
                    MediaOverlayGlyph("more", 19.dp)
                }
            } else {
                CatalogBareIcon("more", "Прочее", glyphSize = 19.dp, tag = "material-edit-${entry.id}") { expanded = true }
            }
            DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
                DropdownMenuItem(text = { Text(editLabel) }, onClick = { expanded = false; edit() })
                val framingTarget = if (currentSlide == null) cover?.takeIf { file != null }
                    else currentSlide.first.takeUnless { it.text("mimeType").startsWith("video/") }
                if (allowCoverFraming && framingTarget != null) {
                    val label = if (currentSlide != null) "Настроить кадр изображения" else "Настроить кадр обложки"
                    DropdownMenuItem(text = { Text(label) }, onClick = {
                        expanded = false
                        framingAttachment = framingTarget.text("id")
                    })
                }
            }
        }
    }

    @Composable
    fun Preview(modifier: Modifier) {
        val previewShape = if (row) RoundedCornerShape(minOf(HubDimensions.FieldRadius, cardRadius))
            else RoundedCornerShape(topStart = cardRadius, topEnd = cardRadius)
        val gestures = if (allowCoverFraming && !swipeSlides && cover != null && file != null) Modifier.combinedClickable(
            onClick = ::open, onLongClickLabel = "Настроить кадр обложки", onLongClick = { framingAttachment = cover.text("id") },
        ) else Modifier
        Box(modifier.onSizeChanged { size ->
            if (size.height > 0) renderedPreviewRatio = size.width.toFloat() / size.height
        }.clip(previewShape).then(gestures)
            .background(if (!fillCover && naturalCover) Color.Transparent else HubPalette.Soft)
            .testTag("material-preview-${entry.id}"), contentAlignment = Alignment.Center) {
            val imageDescription = if (coverOnly) "" else entry.readerTitle
            if (carouselPager != null) {
                val pager = carouselPager
                val scope = rememberCoroutineScope()
                HorizontalPager(pager, modifier = Modifier.fillMaxSize().testTag("feed-carousel-${entry.id}")
                    .semantics {
                        stateDescription = "Слайд ${pager.settledPage + 1} из ${slides.size}"
                        customActions = buildList {
                            if (pager.settledPage > 0) add(CustomAccessibilityAction("Предыдущий слайд") {
                                scope.launch { pager.animateScrollToPage(pager.settledPage - 1) }; true
                            })
                            if (pager.settledPage < slides.lastIndex) add(CustomAccessibilityAction("Следующий слайд") {
                                scope.launch { pager.animateScrollToPage(pager.settledPage + 1) }; true
                            })
                        }
                    }, key = { slides[it].first.text("id") }) { page ->
                    val (asset, local) = slides[page]
                    val isVideoSlide = asset.text("mimeType").startsWith("video/")
                    val slideType = if (isVideoSlide) "Видео" else "Изображение"
                    LocalPicture(local.takeUnless { isVideoSlide }, "",
                        Modifier.fillMaxSize().testTag("feed-carousel-slide-${asset.text("id")}")
                            .semantics { contentDescription = "$slideType, слайд ${page + 1} из ${slides.size}" }
                            .combinedClickable(onClickLabel = "Открыть слайд",
                                onClick = { onOpenSlide?.invoke(asset.text("id")) ?: open() },
                                onLongClickLabel = "Настроить кадр изображения",
                                onLongClick = if (isVideoSlide || !allowCoverFraming) null else { { framingAttachment = asset.text("id") } }),
                        fit = !fillCover, target = if (naturalCover) 768 else 512,
                        onPictureReady = if (!isVideoSlide && settledSlide?.first == asset) ({ image ->
                            if (image != null) decodedSlideRatio = image.width.toFloat() / image.height
                        }) else null,
                        videoFile = local.takeIf { isVideoSlide }, preferVideoFrame = isVideoSlide,
                        framing = entry.imageFraming(asset).takeIf { allowCoverFraming },
                        fillFramingBounds = fillCover)
                }
            } else if (hasPreview) {
                LocalPicture(file, imageDescription,
                    Modifier.fillMaxSize(), fit = fitCover, target = if (naturalCover) 768 else 512, videoFile = videoFile,
                    preferVideoFrame = media.preferVideo,
                    catalogCover = coverKey, coverShape = previewShape,
                    onPictureReady = if (needsIntrinsicRatio && !usesVideoGeometry || motion != null && coverKey != null) ({ bitmap ->
                        if (motion != null && coverKey != null) previewBitmap = bitmap
                        if (needsIntrinsicRatio && !usesVideoGeometry && bitmap != null) decodedCoverRatio = bitmap.width.toFloat() / bitmap.height
                    }) else null,
                    framing = framing.takeIf { allowCoverFraming }, fillFramingBounds = fillCover)
            }
            if (onImageTitle && caption.isNotBlank()) {
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .background(Brush.verticalGradient(
                        0f to Color.Transparent, .2f to Color(0xA6000000), 1f to Color(0xA6000000)))
                    .padding(start = 8.dp, end = if (hasPreview && carouselPager == null && measure == null) 28.dp else 8.dp, top = 12.dp,
                        bottom = if (carouselPager != null || hasPreview && measure != null) 26.dp else 6.dp)) {
                    Text(caption, Modifier.testTag("title-${entry.id}"), color = Color.White,
                        style = HubType.Metadata.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (carouselPager != null) {
                val pageLabel = "${carouselPager.settledPage + 1}/${slides.size}"
                MediaCornerBadge(kind, typeLabel, pageLabel, "Слайд ${carouselPager.settledPage + 1} из ${slides.size}",
                    Modifier.align(Alignment.BottomEnd).padding(5.dp), compact = compact, contentTag = entry.id)
            } else if (hasPreview) {
                MediaCornerBadge(kind, typeLabel, measure, measureDescription,
                    Modifier.align(Alignment.BottomEnd).padding(if (compact || row) 3.dp else 5.dp),
                    compact = compact || row, contentTag = entry.id)
            }
            if (!hasPreview && carouselPager == null && fixedCoverRatio != null) {
                Glyph(kind, HubPalette.Muted, 28.dp)
            }
            if ((coverOnly || onImageTitle) && status != null) {
                val statusIcon = when (entry.state) {
                    "QUEUED", "PROCESSING" -> "clock"
                    else -> "info"
                }
                Box(Modifier.align(Alignment.TopStart).padding(5.dp)
                    .background(Color(0xA6000000), RoundedCornerShape(6.dp)).padding(4.dp)) {
                    Glyph(statusIcon, Color.White, 14.dp)
                }
            }
            if (onEdit != null && !row) {
                Box(Modifier.align(Alignment.TopEnd)) { More(onCover = hasPreview || swipeSlides) }
            }
        }
    }

    @Composable
    fun Title(style: androidx.compose.ui.text.TextStyle, maxLines: Int) {
        val editInText = onEdit != null && ((!hasPreview && !swipeSlides && fixedCoverRatio == null) || row)
        if (caption.isBlank() && !editInText) return
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            if (caption.isNotBlank()) Text(caption, Modifier.weight(1f).testTag("title-${entry.id}"),
                style = style, maxLines = maxLines, overflow = TextOverflow.Ellipsis,
                color = HubPalette.Ink)
            else Spacer(Modifier.weight(1f))
            if (editInText) {
                More(onCover = false)
            }
        }
    }

    @Composable
    fun Words(modifier: Modifier) {
        Column(modifier.testTag("material-description-${entry.id}"), verticalArrangement = Arrangement.spacedBy(if (row) 2.dp else 0.dp)) {
            val fontSize = catalogTitleFontSize(title, columns)
            val style = if (columns == 1) HubType.CardTitle else HubType.CardTitle.copy(fontSize = fontSize.sp, lineHeight = (fontSize * 1.22f).sp)
            Title(style, catalogTitleMaxLines(columns))
            val excerpt = cardDescription.takeUnless { sameReaderText(it, title) }.orEmpty()
            if (searchExcerpt != null) {
                Text(searchExcerpt, Modifier.testTag("material-search-excerpt-${entry.id}"),
                    style = HubType.Body, maxLines = 3, overflow = TextOverflow.Ellipsis, color = HubPalette.Ink)
            } else if (!compactList && (row || title.isBlank()) && excerpt.isNotBlank()) {
                Text(excerpt, Modifier.testTag("material-excerpt-${entry.id}"),
                    style = HubType.Body,
                    maxLines = if (row) 2 else 3, overflow = TextOverflow.Ellipsis, color = HubPalette.Muted)
            }
            searchHint?.takeIf(String::isNotBlank)?.let {
                val visibleHint = it.removeSuffix(" · ${entry.sourceLabel()}")
                Text(visibleHint, Modifier.semantics { contentDescription = it },
                    fontSize = 12.sp, lineHeight = 15.sp, color = HubPalette.Muted,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Metadata()
        }
    }
    if (catalogRow) {
        BoxWithConstraints(card) {
            val width = maxWidth * .28f
            Column(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top) {
                    if (hasPreview) Preview(Modifier.size(width))
                    Column(Modifier.weight(1f).testTag("material-description-${entry.id}"),
                        verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        if (caption.isNotBlank()) Text(caption, Modifier.testTag("title-${entry.id}"), color = HubPalette.Ink,
                            style = HubType.CardTitle, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (cardDescription.isNotBlank() && !sameReaderText(cardDescription, caption)) {
                            Text(cardDescription, Modifier.testTag("material-excerpt-${entry.id}"), color = HubPalette.Muted,
                                style = HubType.Body, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    More(onCover = false)
                }
                Metadata(showDate = true, modifier = Modifier.fillMaxWidth().testTag("material-row-footer-${entry.id}"))
            }
        }
    } else if (onImageTitle || coverOnly) {
        Column(card) {
            Preview(Modifier.fillMaxWidth().then(
                if (fixedCoverHeight == null) Modifier.aspectRatio(layoutRatio) else Modifier.height(fixedCoverHeight)
            ))
        }
    } else if (fixedCoverRatio != null && columns > 1) {
        Column(card) {
            Preview(Modifier.fillMaxWidth().then(
                if (fixedCoverHeight == null) Modifier.aspectRatio(layoutRatio) else Modifier.height(fixedCoverHeight)
            ))
            val titleStyle = HubType.CardTitle.copy(fontSize = if (compact) 11.sp else 13.sp,
                lineHeight = if (compact) 14.sp else 16.sp)
            val summary = caption.ifBlank { cardDescription }
            Row(Modifier.fillMaxWidth().padding(5.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).testTag("material-description-${entry.id}"),
                    verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    val titleHeight = with(LocalDensity.current) { (titleStyle.lineHeight * 2).toDp() }
                    val metaHeight = with(LocalDensity.current) { 17.sp.toDp() }
                    Column(Modifier.fillMaxWidth().height(titleHeight)) {
                        if (summary.isNotBlank()) Text(summary, Modifier.testTag(
                            if (caption.isNotBlank()) "title-${entry.id}" else "material-excerpt-${entry.id}"),
                            style = titleStyle, color = HubPalette.Ink, maxLines = if (status == null) 2 else 1,
                            overflow = TextOverflow.Ellipsis)
                        if (status != null) Text(status, Modifier.testTag("material-status-${entry.id}"),
                            style = titleStyle.copy(fontWeight = FontWeight.Normal), color = HubPalette.Muted,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Box(Modifier.height(metaHeight), contentAlignment = Alignment.CenterStart) {
                        SourceMetadataLine(entry.catalogSourceKey(), entry.catalogSourceName(), entry.url,
                            Modifier.testTag("material-meta-${entry.id}"), entry.sourceLabel(), contentTag = entry.id)
                    }
                }
            }
        }
    } else if (feedView) {
        Column(card) {
            if (hasPreview || swipeSlides || fixedCoverRatio != null) Preview(Modifier.fillMaxWidth().then(
                if (fixedCoverHeight == null) Modifier.aspectRatio(layoutRatio) else Modifier.height(fixedCoverHeight)
            ))
            Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 2.dp, top = 9.dp, bottom = 9.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Title(HubType.CardTitle, 2)
                if (searchExcerpt != null) Text(searchExcerpt,
                    Modifier.testTag("material-search-excerpt-${entry.id}"), style = HubType.Body,
                    maxLines = 3, overflow = TextOverflow.Ellipsis, color = HubPalette.Ink)
                else if (title.isBlank() && cardDescription.isNotBlank()) Text(cardDescription,
                    Modifier.testTag("material-excerpt-${entry.id}"), style = HubType.Body,
                    maxLines = 3, overflow = TextOverflow.Ellipsis, color = HubPalette.Muted)
                Metadata()
            }
        }
    } else if (row) {
        BoxWithConstraints(card) {
            val largeType = LocalDensity.current.fontScale >= 1.5f
            val coverWidth = when {
                compactList -> 72.dp
                else -> catalogRowCoverWidth(maxWidth)
            }
            if (largeType && maxWidth < 440.dp) {
                Column(Modifier.fillMaxWidth().padding(2.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    if (hasPreview) Preview(Modifier.fillMaxWidth().aspectRatio(if (portrait != null) previewRatio else if (compactList) 72f / 52f else 2f))
                    Words(Modifier.fillMaxWidth().padding(start = 5.dp, bottom = 4.dp))
                }
            } else {
                val showCover = hasPreview
                Row(Modifier.fillMaxWidth().padding(2.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (showCover) Preview(Modifier.width(coverWidth)
                        .height(when {
                            compactList -> 52.dp
                            portrait != null -> coverWidth / previewRatio
                            else -> coverWidth * .66f
                        }))
                    Words(Modifier.weight(1f).padding(start = if (showCover) 0.dp else 5.dp, top = 4.dp, bottom = 4.dp))
                }
            }
        }
    } else {
        Column(card) {
            if (hasPreview || fixedCoverRatio != null) Preview(Modifier.fillMaxWidth().aspectRatio(layoutRatio))
            Words(Modifier.fillMaxWidth().padding(start = if (compact) 4.dp else 6.dp, end = 2.dp, top = 3.dp, bottom = 4.dp))
        }
    }
    if (editAsset != null && editFile != null) {
        val videoFrame = editAsset == cover && prefersVideoFrame
        ImageFramingSheet(entry, editAsset, editFile, store, renderedPreviewRatio, onDismiss = { framingAttachment = null },
            fillByDefault = fillCover || !swipeSlides && !fitPreview, fillBounds = fillCover, videoFrameSource = videoFile.takeIf { videoFrame },
            videoFrameRatio = previewBitmap?.takeIf { videoFrame }?.let { it.width.toFloat() / it.height }
                ?: assetAspectRatio(video).takeIf { videoFrame })
    }
}

internal fun catalogRowCoverWidth(cardWidth: Dp): Dp = minOf(108.dp, cardWidth * .34f)

@Composable
internal fun videoTimeLabel(asset: org.json.JSONObject?, file: File?): String? {
    val known = asset?.videoTimeLabel()
    if (known != null || file == null) return known
    val duration by produceState<String?>(null, file) {
        value = withContext(Dispatchers.IO) {
            val retriever = android.media.MediaMetadataRetriever()
            try {
                retriever.setDataSource(file.path)
                retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                    ?.takeIf { it > 0 }?.let(::playbackTime)
            } catch (_: RuntimeException) {
                null
            } finally {
                runCatching { retriever.release() }
            }
        }
    }
    return duration
}

@Composable
internal fun MediaCornerBadge(
    kind: String,
    typeLabel: String,
    measure: String? = null,
    measureDescription: String? = null,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    contentTag: String? = null,
    onCover: Boolean = true,
    shade: Boolean = false,
) {
    val ink = if (onCover && shade) Color.White else if (onCover) HubPalette.Ink else HubPalette.Muted
    val surface = if (shade) Color(0xB1151E2C) else MaterialTheme.colorScheme.surface.copy(alpha = .94f)
    val shell = if (onCover) modifier.background(surface, RoundedCornerShape(7.dp))
        .padding(horizontal = if (compact) 3.dp else 5.dp, vertical = if (compact) 2.dp else 3.dp) else modifier
    val prefix = if (onCover) "material-cover" else "material"
    Row(shell.then(if (kind == "video") Modifier.testTag("video-type-badge") else Modifier),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 2.dp else 4.dp)) {
        Box((contentTag?.let { Modifier.testTag("$prefix-kind-$it") } ?: Modifier).semantics {
            contentDescription = "Тип публикации: $typeLabel"
        }) { Glyph(kind, ink, if (compact) 10.dp else 13.dp) }
        if (measure != null) Text(measure, (contentTag?.let { Modifier.testTag("$prefix-measure-$it") } ?: Modifier)
            .semantics { contentDescription = measureDescription ?: measure },
            fontSize = if (compact) 9.sp else 11.sp, lineHeight = if (compact) 11.sp else 14.sp,
            color = ink, maxLines = 1, softWrap = false)
    }
}

@Composable
internal fun RecoveryBottomBar(current: String, onSelect: (String) -> Unit) {
    val largeText = LocalDensity.current.fontScale >= 1.3f

    @Composable
    fun Destination(label: String, icon: String, modifier: Modifier = Modifier, stacked: Boolean = false) {
        val primary = icon == "add"
        val active = label == current
        val activate = { onSelect(label) }
        val tint by animateColorAsState(
            if (active) HubPalette.Accent else HubPalette.Muted,
            tween(SelectionMotionMs), label = "Navigation icon",
        )
        val fill by animateColorAsState(
            if (active) HubPalette.Soft else Color.Transparent,
            tween(SelectionMotionMs), label = "Navigation selection",
        )
        Column(
            modifier.heightIn(min = 56.dp).clip(RoundedCornerShape(20.dp)).background(if (primary) Color.Transparent else fill)
                .then(if (primary) Modifier.clickable(role = Role.Button, onClick = activate)
                else Modifier.selectable(active, role = Role.Tab, onClick = activate))
                .semantics { contentDescription = label }
                .padding(horizontal = 1.dp, vertical = 3.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            if (primary) {
                Box(Modifier.size(if (stacked) 42.dp else 44.dp)
                    .background(HubPalette.Accent, androidx.compose.foundation.shape.CircleShape), contentAlignment = Alignment.Center) {
                    Glyph("add", Color.White, 25.dp)
                }
            } else {
                Box(Modifier.size(42.dp, 28.dp),
                    contentAlignment = Alignment.Center) { Glyph(icon, tint, 22.dp, active = active) }
            }
            if (!primary) {
                BasicText(label, style = HubType.Navigation.copy(color = tint, textAlign = TextAlign.Center),
                    maxLines = 1, softWrap = false, modifier = Modifier.fillMaxWidth(),
                    overflow = TextOverflow.Ellipsis,
                    autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = HubType.Navigation.fontSize,
                        stepSize = .5.sp))
            }
        }
    }

    Column(Modifier.fillMaxWidth().background(catalogPage)
        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
        .testTag("bottom-navigation").padding(horizontal = 8.dp, vertical = 4.dp)) {
        val shape = RoundedCornerShape(24.dp)
        BoxWithConstraints(Modifier.fillMaxWidth().clip(shape).background(HubPalette.Surface)
            .border(1.dp, HubPalette.Soft, shape).testTag("bottom-navigation-surface")) {
            val stacked = (largeText && maxWidth < 520.dp) || maxWidth < 280.dp
            Row(Modifier.fillMaxWidth().selectableGroup().padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (stacked) {
                    Column(Modifier.weight(1f)) {
                        Destination("Библиотека", "home", Modifier.fillMaxWidth(), stacked = true)
                        Destination("Коллекции", "folder", Modifier.fillMaxWidth(), stacked = true)
                    }
                    Destination("Добавить", "add", Modifier.width(56.dp), stacked = true)
                    Column(Modifier.weight(1f)) {
                        Destination("Заметки", "edit", Modifier.fillMaxWidth(), stacked = true)
                        Destination("AI", "star", Modifier.fillMaxWidth(), stacked = true)
                    }
                } else {
                    Destination("Библиотека", "home", Modifier.weight(1f))
                    Destination("Коллекции", "folder", Modifier.weight(1f))
                    Destination("Добавить", "add", Modifier.weight(1f))
                    Destination("Заметки", "edit", Modifier.weight(1f))
                    Destination("AI", "star", Modifier.weight(1f))
                }
            }
        }
    }
}
