package com.inspira.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.inspira.app.data.LocalLibrarySearch
import com.inspira.app.data.ReferenceFixtureRepository
import com.inspira.app.data.SavedLibraryFilter
import com.inspira.app.data.SavedLibrarySort
import com.inspira.app.data.SavedLibraryView
import com.inspira.app.data.filterSavedLibrary
import com.inspira.app.data.savedLibraryColumns
import com.inspira.app.data.sortSavedLibrary
import com.inspira.app.domain.SavedMaterial
import com.inspira.app.domain.Topic

@Composable
fun InspiraApp() {
    var destination by remember { mutableStateOf(InspiraDestination.TOPICS) }
    var selectedMaterial by remember { mutableStateOf<SavedMaterial?>(null) }
    var shareHintVisible by remember { mutableStateOf(true) }
    var searchInitialQuery by remember { mutableStateOf("дизайн") }
    var searchBrowseAllTopics by remember { mutableStateOf(false) }
    var searchSelectedScope by remember { mutableStateOf(SearchScope.ALL) }
    var searchRecentQueries by remember { mutableStateOf(DefaultSearchRecentQueries) }
    var searchScrollEpoch by remember { mutableStateOf(0) }
    val searchScrollState = remember(searchScrollEpoch) { ScrollState(0) }
    var homeSelectedSort by remember { mutableStateOf(SavedLibrarySort.NEWEST_FIRST) }
    var tagsSelectedTag by remember { mutableStateOf<String?>(null) }
    var tagsQuery by remember { mutableStateOf("") }
    var tagsOverviewMode by remember { mutableStateOf(TagOverviewMode.DEFAULT) }
    var savedSelectedFilter by remember { mutableStateOf(SavedLibraryFilter.ALL) }
    var savedSelectedSort by remember { mutableStateOf(SavedLibrarySort.NEWEST_FIRST) }
    var savedSelectedView by remember { mutableStateOf(SavedLibraryView.GRID) }

    BackHandler(enabled = selectedMaterial != null) {
        selectedMaterial = null
    }

    Column(Modifier.fillMaxSize().background(InspiraColors.Background)) {
        Box(Modifier.weight(1f)) {
            val material = selectedMaterial
            if (material != null) {
                CanonicalMaterialDetailProductionContent(
                    material = material,
                    onBack = { selectedMaterial = null },
                )
            } else {
                when (destination) {
                    InspiraDestination.TOPICS -> CanonicalHomeScreen(
                        onOpenMaterial = { selectedMaterial = it },
                        onOpenSearch = {
                            searchInitialQuery = "дизайн"
                            searchBrowseAllTopics = false
                            searchSelectedScope = SearchScope.ALL
                            destination = InspiraDestination.SEARCH
                        },
                        onOpenAllTopics = {
                            searchInitialQuery = ""
                            searchBrowseAllTopics = true
                            searchSelectedScope = SearchScope.TOPICS
                            destination = InspiraDestination.SEARCH
                        },
                        onOpenTopic = { topic ->
                            searchInitialQuery = LocalLibrarySearch.queryForTopic(topic)
                            searchBrowseAllTopics = false
                            searchSelectedScope = SearchScope.ALL
                            destination = InspiraDestination.SEARCH
                        },
                        shareHintVisible = shareHintVisible,
                        onDismissShareHint = { shareHintVisible = false },
                        selectedSort = homeSelectedSort,
                        onToggleSort = { homeSelectedSort = homeSelectedSort.toggled() },
                    )
                    InspiraDestination.SAVED -> CanonicalSavedScreen(
                        onOpenMaterial = { selectedMaterial = it },
                        onOpenSearch = {
                            searchInitialQuery = "дизайн"
                            searchBrowseAllTopics = false
                            searchSelectedScope = SearchScope.ALL
                            destination = InspiraDestination.SEARCH
                        },
                        selectedFilter = savedSelectedFilter,
                        onSelectFilter = { savedSelectedFilter = it },
                        selectedSort = savedSelectedSort,
                        onToggleSort = { savedSelectedSort = savedSelectedSort.toggled() },
                        selectedView = savedSelectedView,
                        onSelectView = { savedSelectedView = it },
                    )
                    InspiraDestination.TAGS -> ProductTagsScreenContent(
                        onOpenMaterial = { selectedMaterial = it },
                        selectedTag = tagsSelectedTag,
                        onSelectedTagChange = { tagsSelectedTag = it },
                        query = tagsQuery,
                        onQueryChange = { tagsQuery = it },
                        overviewMode = tagsOverviewMode,
                        onOverviewModeChange = { tagsOverviewMode = it },
                    )
                    InspiraDestination.SEARCH -> ProductSearchScreenContent(
                        onOpenMaterial = { selectedMaterial = it },
                        initialQuery = searchInitialQuery,
                        initialBrowseAllTopics = searchBrowseAllTopics,
                        initialScope = searchSelectedScope,
                        recentQueries = searchRecentQueries,
                        scrollState = searchScrollState,
                        onRecentQueriesChange = { searchRecentQueries = it },
                        onQueryStateChange = { searchInitialQuery = it },
                        onScopeStateChange = { searchSelectedScope = it },
                    )
                }
            }
        }
        InspiraBottomNavigation(
            selected = destination,
            onSelect = {
                if (it == InspiraDestination.SEARCH) {
                    searchInitialQuery = "дизайн"
                    searchBrowseAllTopics = false
                    searchSelectedScope = SearchScope.ALL
                }
                if (it != InspiraDestination.TAGS) {
                    tagsSelectedTag = null
                    tagsQuery = ""
                    tagsOverviewMode = TagOverviewMode.DEFAULT
                }
                if (it != InspiraDestination.SEARCH) {
                    searchRecentQueries = DefaultSearchRecentQueries
                }
                if (destination == InspiraDestination.SEARCH && it != InspiraDestination.SEARCH) {
                    searchScrollEpoch += 1
                }
                destination = it
                selectedMaterial = null
            },
        )
    }
}

@Composable
private fun CanonicalHomeScreen(
    onOpenMaterial: (SavedMaterial) -> Unit,
    onOpenSearch: () -> Unit,
    onOpenAllTopics: () -> Unit,
    onOpenTopic: (Topic) -> Unit,
    shareHintVisible: Boolean,
    onDismissShareHint: () -> Unit,
    selectedSort: SavedLibrarySort,
    onToggleSort: () -> Unit,
) {
    val visibleSaved = sortSavedLibrary(ReferenceFixtureRepository.saved, selectedSort)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = InspiraSpacing.ScreenHorizontal,
            end = 12.dp,
            top = InspiraSpacing.ScreenTop,
            bottom = 0.dp,
        ),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Библиотека знаний",
                    color = InspiraColors.TextPrimary,
                    fontSize = InspiraType.ScreenTitle,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                SearchGlyph(onClick = onOpenSearch)
            }
            if (shareHintVisible) {
                Spacer(Modifier.height(InspiraSpacing.HeaderToBanner))
                ShareBanner(onDismiss = onDismissShareHint)
                Spacer(Modifier.height(InspiraSpacing.Section))
            } else {
                Spacer(Modifier.height(InspiraSpacing.Section))
            }
            TopicsSectionHeader(onOpenAllTopics = onOpenAllTopics)
            Spacer(Modifier.height(InspiraSpacing.HeaderToGrid))
            TopicGrid(
                topics = ReferenceFixtureRepository.topics,
                onOpenTopic = onOpenTopic,
            )
            Spacer(Modifier.height(InspiraSpacing.BeforeSaved))
            SavedSectionHeader(
                selectedSort = selectedSort,
                onToggleSort = onToggleSort,
            )
            Spacer(Modifier.height(InspiraSpacing.HeaderToGrid))
            SavedGrid(
                materials = visibleSaved,
                columns = 3,
                surface = CanonicalMediaSurface.HOME,
                onOpenMaterial = onOpenMaterial,
            )
        }
    }
}

@Composable
private fun CanonicalSavedScreen(
    onOpenMaterial: (SavedMaterial) -> Unit,
    onOpenSearch: () -> Unit,
    selectedFilter: SavedLibraryFilter,
    onSelectFilter: (SavedLibraryFilter) -> Unit,
    selectedSort: SavedLibrarySort,
    onToggleSort: () -> Unit,
    selectedView: SavedLibraryView,
    onSelectView: (SavedLibraryView) -> Unit,
) {
    val filteredMaterials = remember(selectedFilter) {
        filterSavedLibrary(ReferenceFixtureRepository.savedLibrary, selectedFilter)
    }
    val visibleMaterials = sortSavedLibrary(filteredMaterials, selectedSort)
    val visibleCount = if (selectedFilter == SavedLibraryFilter.ALL) {
        ReferenceFixtureRepository.savedLibraryTotal
    } else {
        filteredMaterials.size
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 12.dp,
            end = 11.5f.dp,
            top = InspiraSpacing.ScreenTop,
            bottom = 8.dp,
        ),
    ) {
        item {
            SavedHeaderBand {
                Row(
                    modifier = Modifier
                        .testTag("saved-title-band")
                        .fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Сохранённое",
                        color = InspiraColors.TextPrimary,
                        fontSize = InspiraType.ScreenTitle,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    SearchGlyph(onClick = onOpenSearch)
                    Spacer(Modifier.size(16.dp))
                    FilterGlyph()
                }
            }
            Spacer(Modifier.height(13.dp))
            SavedHeaderBand {
                SavedFilterRow(
                    selected = selectedFilter,
                    onSelect = onSelectFilter,
                )
            }
            Spacer(Modifier.height(9.dp))
            SavedHeaderBand {
                SavedResultToolbar(
                    visibleCount = visibleCount,
                    selectedSort = selectedSort,
                    onToggleSort = onToggleSort,
                    selectedView = selectedView,
                    onSelectView = onSelectView,
                )
            }
            Spacer(Modifier.height(5.dp))
            Box(
                modifier = Modifier.semantics {
                    contentDescription = "Материалы: ${selectedView.labelRu}"
                },
            ) {
                SavedGrid(
                    materials = visibleMaterials,
                    columns = savedLibraryColumns(selectedView),
                    surface = CanonicalMediaSurface.SAVED,
                    onOpenMaterial = onOpenMaterial,
                )
            }
        }
    }
}

@Composable
private fun SavedHeaderBand(content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 2.dp, end = 0.5f.dp),
    ) {
        content()
    }
}

@Composable
private fun SavedFilterRow(
    selected: SavedLibraryFilter,
    onSelect: (SavedLibraryFilter) -> Unit,
) {
    Row(
        modifier = Modifier
            .testTag("saved-filter-chips-band")
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        SavedLibraryFilter.entries.forEach { filter ->
            SavedFilterChip(
                label = filter.labelRu,
                selected = filter == selected,
                onClick = { onSelect(filter) },
            )
        }
    }
}

@Composable
private fun SavedFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = Modifier
            .height(28.dp)
            .clip(shape)
            .clickable(onClick = onClick)
            .semantics { contentDescription = "Фильтр: $label" }
            .background(if (selected) Color(0xFFF0EEFF) else Color.White)
            .border(
                width = if (selected) 1.dp else 0.5.dp,
                color = if (selected) InspiraColors.Accent else InspiraColors.Border,
                shape = shape,
            )
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (label != "Все") {
            SavedFilterCanvasGlyph(
                label = label,
                modifier = Modifier.size(10.dp),
            )
            Spacer(Modifier.size(5.dp))
        }
        Text(
            text = label,
            color = if (selected) InspiraColors.Accent else InspiraColors.TextPrimary,
            fontSize = 11.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
        )
    }
}

@Composable
private fun SavedResultToolbar(
    visibleCount: Int,
    selectedSort: SavedLibrarySort,
    onToggleSort: () -> Unit,
    selectedView: SavedLibraryView,
    onSelectView: (SavedLibraryView) -> Unit,
) {
    Row(
        modifier = Modifier
            .testTag("saved-result-sort-band")
            .fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "Найдено $visibleCount ${savedMaterialNoun(visibleCount)}",
            color = Color(0xFF5571A6),
            fontSize = 11.5.sp,
            modifier = Modifier.weight(1f),
        )
        Box(
            modifier = Modifier
                .height(28.dp)
                .clip(RoundedCornerShape(9.dp))
                .clickable(onClick = onToggleSort)
                .semantics { contentDescription = "Сортировка: ${selectedSort.labelRu}" }
                .background(Color.White)
                .border(0.5.dp, InspiraColors.Border, RoundedCornerShape(9.dp))
                .padding(horizontal = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(selectedSort.labelRu, color = InspiraColors.TextPrimary, fontSize = 10.5.sp)
                Spacer(Modifier.size(3.dp))
                ChevronDownCanvasGlyph(modifier = Modifier.size(9.dp))
            }
        }
        Spacer(Modifier.size(5.dp))
        SavedViewToggle(
            view = SavedLibraryView.GRID,
            selected = selectedView == SavedLibraryView.GRID,
            onSelect = { onSelectView(SavedLibraryView.GRID) },
        )
        Spacer(Modifier.size(4.dp))
        SavedViewToggle(
            view = SavedLibraryView.LIST,
            selected = selectedView == SavedLibraryView.LIST,
            onSelect = { onSelectView(SavedLibraryView.LIST) },
        )
    }
}

private fun savedMaterialNoun(count: Int): String {
    val mod100 = count % 100
    val mod10 = count % 10
    return when {
        mod100 in 11..14 -> "материалов"
        mod10 == 1 -> "материал"
        mod10 in 2..4 -> "материала"
        else -> "материалов"
    }
}

@Composable
private fun SavedViewToggle(
    view: SavedLibraryView,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    val grid = view == SavedLibraryView.GRID
    Canvas(
        modifier = Modifier
            .size(28.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onSelect)
            .semantics { contentDescription = "Вид: ${view.labelRu}" }
            .background(if (selected) Color(0xFFF0EEFF) else Color.White)
            .border(
                if (selected) 1.dp else 0.5.dp,
                if (selected) InspiraColors.Accent else InspiraColors.Border,
                RoundedCornerShape(8.dp),
            )
            .padding(7.dp),
    ) {
        val color = if (selected) InspiraColors.Accent else InspiraColors.TextSecondary
        val stroke = 1.35.dp.toPx()
        if (grid) {
            val cell = size.minDimension * .32f
            listOf(
                Offset(0f, 0f),
                Offset(size.width - cell, 0f),
                Offset(0f, size.height - cell),
                Offset(size.width - cell, size.height - cell),
            ).forEach { p ->
                drawRect(color, topLeft = p, size = androidx.compose.ui.geometry.Size(cell, cell), style = Stroke(stroke))
            }
        } else {
            listOf(.18f, .5f, .82f).forEach { y ->
                drawCircle(color, radius = 1.1.dp.toPx(), center = Offset(size.width * .08f, size.height * y))
                drawLine(color, Offset(size.width * .24f, size.height * y), Offset(size.width, size.height * y), strokeWidth = stroke)
            }
        }
    }
}

@Composable
private fun ShareBanner(onDismiss: () -> Unit) {
    Row(
        modifier = Modifier
            .testTag("home-share-banner")
            .fillMaxWidth()
            .height(InspiraSize.ShareBannerHeight)
            .clip(RoundedCornerShape(InspiraRadii.Banner))
            .background(InspiraColors.AccentSoft)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(InspiraSize.ShareIcon)
                .clip(RoundedCornerShape(8.dp))
                .background(
                    Brush.linearGradient(
                        colors = listOf(
                            Color(0xFFF9CE34),
                            Color(0xFFEE2A7B),
                            Color(0xFF6228D7),
                        ),
                    ),
                ),
            contentAlignment = Alignment.Center,
        ) {
            InstagramCameraCanvasGlyph(modifier = Modifier.size(24.dp))
        }
        Column(Modifier.padding(start = 10.dp).weight(1f)) {
            Text(
                "Сохранение через Поделиться в Instagram",
                fontWeight = FontWeight.SemiBold,
                color = InspiraColors.TextPrimary,
                fontSize = InspiraType.BannerTitle,
                maxLines = 1,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                "В Instagram → Поделиться → выбрать это приложение",
                color = InspiraColors.TextSecondary,
                fontSize = InspiraType.BannerBody,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        CloseCanvasGlyph(
            modifier = Modifier
                .size(18.dp)
                .clickable(onClick = onDismiss)
                .semantics { contentDescription = "Закрыть подсказку сохранения" },
        )
    }
}

@Composable
private fun TopicsSectionHeader(onOpenAllTopics: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            "Темы",
            color = InspiraColors.TextPrimary,
            fontSize = InspiraType.SectionTitle,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = "Все темы  →",
            color = InspiraColors.TextSecondary,
            fontSize = 12.sp,
            modifier = Modifier
                .clickable(onClick = onOpenAllTopics)
                .semantics { contentDescription = "Открыть все темы" },
        )
    }
}

@Composable
private fun SavedSectionHeader(
    selectedSort: SavedLibrarySort,
    onToggleSort: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            "Сохранённое",
            color = InspiraColors.TextPrimary,
            fontSize = InspiraType.SectionTitle,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f),
        )
        Row(
            modifier = Modifier
                .clickable(onClick = onToggleSort)
                .semantics {
                    contentDescription = "Сортировка главного экрана: ${selectedSort.labelRu}"
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .height(24.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.White)
                    .border(0.5.dp, InspiraColors.Border, RoundedCornerShape(12.dp))
                    .padding(horizontal = 9.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(selectedSort.labelRu, color = InspiraColors.TextPrimary, fontSize = 11.sp)
            }
            Spacer(Modifier.size(5.dp))
            SortGlyph()
        }
    }
}

@Composable
private fun TopicGrid(
    topics: List<Topic>,
    onOpenTopic: (Topic) -> Unit,
) {
    Column(
        modifier = Modifier.testTag("home-topic-grid"),
        verticalArrangement = Arrangement.spacedBy(InspiraSpacing.CardGap),
    ) {
        topics.chunked(3).forEach { rowTopics ->
            Row(horizontalArrangement = Arrangement.spacedBy(InspiraSpacing.CardGap)) {
                rowTopics.forEach {
                    TopicCard(
                        topic = it,
                        modifier = Modifier.weight(1f),
                        onOpenTopic = onOpenTopic,
                    )
                }
            }
        }
    }
}

@Composable
private fun TopicCard(
    topic: Topic,
    modifier: Modifier,
    onOpenTopic: (Topic) -> Unit,
) {
    val borderColor = if (topic.isHighlighted) Color(0xFF8278FF) else InspiraColors.Border
    val background = if (topic.isHighlighted) InspiraColors.AccentSoft else Color.White
    Row(
        modifier = modifier
            .height(InspiraSize.TopicCardHeight)
            .clip(RoundedCornerShape(InspiraRadii.TopicCard))
            .clickable { onOpenTopic(topic) }
            .semantics { contentDescription = "Искать тему: ${topic.name}" }
            .background(background)
            .border(0.75.dp, borderColor, RoundedCornerShape(InspiraRadii.TopicCard))
            .padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TopicGlyph(topic.iconKey, topic.isHighlighted)
        Column(Modifier.padding(start = 7.dp)) {
            Text(
                topic.name,
                color = InspiraColors.TextPrimary,
                fontSize = InspiraType.TopicTitle,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
            Text(
                topic.count.toString(),
                color = InspiraColors.TextSecondary,
                fontSize = InspiraType.Caption,
            )
        }
    }
}

@Composable
private fun SavedGrid(
    materials: List<SavedMaterial>,
    columns: Int,
    surface: CanonicalMediaSurface,
    onOpenMaterial: ((SavedMaterial) -> Unit)? = null,
) {
    val gridModifier = when (surface) {
        CanonicalMediaSurface.HOME -> Modifier.testTag("home-saved-grid")
        CanonicalMediaSurface.SAVED -> Modifier.testTag("saved-material-grid")
    }
    val horizontalGap = when (surface) {
        CanonicalMediaSurface.HOME -> InspiraSpacing.CardGap
        CanonicalMediaSurface.SAVED -> 10.dp
    }
    Column(
        modifier = gridModifier,
        verticalArrangement = Arrangement.spacedBy(InspiraSpacing.CardGap),
    ) {
        materials.chunked(columns).forEach { rowMaterials ->
            Row(horizontalArrangement = Arrangement.spacedBy(horizontalGap)) {
                rowMaterials.forEach {
                    SavedCard(
                        material = it,
                        modifier = Modifier.weight(1f),
                        surface = surface,
                        onOpenMaterial = onOpenMaterial,
                    )
                }
                repeat(columns - rowMaterials.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun SavedCard(
    material: SavedMaterial,
    modifier: Modifier,
    surface: CanonicalMediaSurface,
    onOpenMaterial: ((SavedMaterial) -> Unit)? = null,
) {
    val interaction = if (onOpenMaterial != null) {
        Modifier
            .clickable { onOpenMaterial(material) }
            .semantics { contentDescription = "Открыть: ${material.title}" }
    } else {
        Modifier
    }
    val context = LocalContext.current
    val mediaBinding = remember(surface, material.id.value, context) {
        CanonicalMediaBinder.resolve(surface, material.id.value) { resourceName ->
            context.resources.getIdentifier(resourceName, "drawable", context.packageName)
        }
    }

    Column(
        modifier = modifier
            .then(interaction)
            .clip(RoundedCornerShape(InspiraRadii.MediaCard))
            .background(Color.White)
            .border(0.5.dp, InspiraColors.Border, RoundedCornerShape(InspiraRadii.MediaCard)),
    ) {
        CanonicalMediaFrame(
            material = material,
            binding = mediaBinding,
        )
        Column(Modifier.padding(horizontal = 6.dp, vertical = 5.dp)) {
            Text(
                material.title,
                color = InspiraColors.TextPrimary,
                fontSize = InspiraType.SavedTitle,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            TagRow(material)
            material.authorComment?.let {
                Spacer(Modifier.height(5.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFFF4F6F9), RoundedCornerShape(5.dp))
                        .padding(horizontal = 5.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    AuthorCommentCanvasGlyph(modifier = Modifier.size(10.dp))
                    Spacer(Modifier.size(4.dp))
                    Text(
                        "Комментарий автора:\n$it",
                        color = InspiraColors.TextSecondary,
                        fontSize = 9.sp,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            Spacer(Modifier.height(5.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                SavedHeartCanvasGlyph(modifier = Modifier.size(17.dp))
                Text(
                    "  Сохранено",
                    color = InspiraColors.TextSecondary,
                    fontSize = InspiraType.Footer,
                    modifier = Modifier.weight(1f),
                )
                OverflowCanvasGlyph(modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
private fun TagRow(material: SavedMaterial) {
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        material.tags.take(3).forEach { tag ->
            Text(
                tag.value,
                color = InspiraColors.TextSecondary,
                fontSize = InspiraType.Tag,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .background(InspiraColors.TagSurface, RoundedCornerShape(InspiraRadii.Chip))
                    .padding(horizontal = 3.dp, vertical = 2.dp),
            )
        }
    }
}

@Composable
private fun InspiraBottomNavigation(
    selected: InspiraDestination,
    onSelect: (InspiraDestination) -> Unit,
) {
    Row(
        modifier = Modifier
            .testTag("bottom-navigation")
            .fillMaxWidth()
            .height(InspiraSize.BottomNavigationHeight)
            .background(Color.White)
            .border(0.5.dp, InspiraColors.Border),
        horizontalArrangement = Arrangement.SpaceAround,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        InspiraDestination.entries.forEach { destination ->
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clickable { onSelect(destination) }
                    .semantics { contentDescription = destination.labelRu },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                BottomNavigationGlyph(destination, destination == selected)
                Spacer(Modifier.height(2.dp))
                Text(
                    destination.labelRu,
                    color = if (destination == selected) InspiraColors.Accent else InspiraColors.TextPrimary,
                    fontSize = InspiraType.BottomNav,
                    fontWeight = if (destination == selected) FontWeight.SemiBold else FontWeight.Normal,
                )
            }
        }
    }
}

@Composable
private fun BottomNavigationGlyph(destination: InspiraDestination, selected: Boolean) {
    Canvas(Modifier.size(InspiraSize.BottomNavigationIcon)) {
        val color = if (selected) InspiraColors.Accent else InspiraColors.TextPrimary
        val stroke = 1.5.dp.toPx()
        when (destination) {
            InspiraDestination.TOPICS -> {
                drawRoundRect(
                    color,
                    topLeft = Offset(size.width * .08f, size.height * .22f),
                    size = androidx.compose.ui.geometry.Size(size.width * .84f, size.height * .68f),
                    cornerRadius = CornerRadius(2.5.dp.toPx()),
                )
                drawRoundRect(
                    color,
                    topLeft = Offset(size.width * .16f, size.height * .08f),
                    size = androidx.compose.ui.geometry.Size(size.width * .35f, size.height * .22f),
                    cornerRadius = CornerRadius(2.dp.toPx()),
                )
            }
            InspiraDestination.SAVED -> {
                val path = androidx.compose.ui.graphics.Path().apply {
                    moveTo(size.width * .22f, size.height * .08f)
                    lineTo(size.width * .78f, size.height * .08f)
                    lineTo(size.width * .78f, size.height * .92f)
                    lineTo(size.width * .50f, size.height * .72f)
                    lineTo(size.width * .22f, size.height * .92f)
                    close()
                }
                drawPath(path, color, style = Stroke(stroke))
            }
            InspiraDestination.TAGS -> {
                val path = androidx.compose.ui.graphics.Path().apply {
                    moveTo(size.width * .10f, size.height * .45f)
                    lineTo(size.width * .48f, size.height * .08f)
                    lineTo(size.width * .88f, size.height * .12f)
                    lineTo(size.width * .90f, size.height * .52f)
                    lineTo(size.width * .52f, size.height * .90f)
                    close()
                }
                drawPath(path, color, style = Stroke(stroke))
                drawCircle(color, radius = size.minDimension * .055f, center = Offset(size.width * .68f, size.height * .31f))
            }
            InspiraDestination.SEARCH -> {
                drawCircle(
                    color,
                    radius = size.minDimension * .31f,
                    center = Offset(size.width * .40f, size.height * .40f),
                    style = Stroke(stroke),
                )
                drawLine(
                    color,
                    Offset(size.width * .62f, size.height * .62f),
                    Offset(size.width * .90f, size.height * .90f),
                    strokeWidth = stroke,
                )
            }
        }
    }
}

@Composable
private fun SearchGlyph(onClick: () -> Unit) {
    Canvas(
        Modifier
            .size(18.dp)
            .clickable(onClick = onClick)
            .semantics { contentDescription = "Открыть поиск" },
    ) {
        val stroke = 1.5.dp.toPx()
        drawCircle(
            InspiraColors.TextPrimary,
            radius = size.minDimension * .31f,
            center = Offset(size.width * .40f, size.height * .40f),
            style = Stroke(stroke),
        )
        drawLine(
            InspiraColors.TextPrimary,
            Offset(size.width * .62f, size.height * .62f),
            Offset(size.width * .88f, size.height * .88f),
            strokeWidth = stroke,
        )
    }
}

@Composable
private fun FilterGlyph() {
    Canvas(Modifier.size(19.dp).semantics { contentDescription = "Фильтр" }) {
        val color = InspiraColors.TextPrimary
        val stroke = 1.45.dp.toPx()
        val path = androidx.compose.ui.graphics.Path().apply {
            moveTo(size.width * .08f, size.height * .12f)
            lineTo(size.width * .92f, size.height * .12f)
            lineTo(size.width * .62f, size.height * .47f)
            lineTo(size.width * .62f, size.height * .78f)
            lineTo(size.width * .42f, size.height * .92f)
            lineTo(size.width * .42f, size.height * .47f)
            close()
        }
        drawPath(path, color, style = Stroke(stroke))
    }
}

@Composable
private fun SortGlyph() {
    Canvas(Modifier.size(22.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFFF6F7FB)).padding(5.dp)) {
        val color = InspiraColors.TextSecondary
        val stroke = 1.2.dp.toPx()
        drawLine(color, Offset(0f, size.height * .20f), Offset(size.width * .70f, size.height * .20f), strokeWidth = stroke)
        drawLine(color, Offset(0f, size.height * .50f), Offset(size.width * .52f, size.height * .50f), strokeWidth = stroke)
        drawLine(color, Offset(0f, size.height * .80f), Offset(size.width * .34f, size.height * .80f), strokeWidth = stroke)
        drawLine(color, Offset(size.width * .78f, size.height * .22f), Offset(size.width * .78f, size.height * .76f), strokeWidth = stroke)
        drawLine(color, Offset(size.width * .62f, size.height * .60f), Offset(size.width * .78f, size.height * .76f), strokeWidth = stroke)
        drawLine(color, Offset(size.width * .94f, size.height * .60f), Offset(size.width * .78f, size.height * .76f), strokeWidth = stroke)
    }
}

@Composable
private fun TopicGlyph(key: String, highlighted: Boolean) {
    val color = if (highlighted) InspiraColors.Accent else when (key) {
        "bars" -> Color(0xFF2A9A97)
        "mountains" -> Color(0xFF526FC1)
        "cutlery" -> Color(0xFFF06442)
        "coins" -> Color(0xFFE19425)
        else -> InspiraColors.TextPrimary
    }

    Canvas(Modifier.size(24.dp)) {
        when (key) {
            "bars" -> {
                val w = size.width * .18f
                drawRoundRect(color, Offset(size.width * .08f, size.height * .58f), androidx.compose.ui.geometry.Size(w, size.height * .30f), CornerRadius(w / 2))
                drawRoundRect(color, Offset(size.width * .37f, size.height * .38f), androidx.compose.ui.geometry.Size(w, size.height * .50f), CornerRadius(w / 2))
                drawRoundRect(color, Offset(size.width * .66f, size.height * .18f), androidx.compose.ui.geometry.Size(w, size.height * .70f), CornerRadius(w / 2))
            }
            "palette" -> {
                drawCircle(color, radius = size.minDimension * .38f, center = Offset(size.width * .48f, size.height * .48f))
                drawCircle(InspiraColors.AccentSoft, radius = size.minDimension * .12f, center = Offset(size.width * .67f, size.height * .67f))
                listOf(.28f to .32f, .52f to .22f, .70f to .38f, .35f to .58f).forEach { (x, y) ->
                    drawCircle(Color.White, radius = size.minDimension * .045f, center = Offset(size.width * x, size.height * y))
                }
            }
            "mountains" -> {
                val path = androidx.compose.ui.graphics.Path().apply {
                    moveTo(size.width * .05f, size.height * .80f)
                    lineTo(size.width * .38f, size.height * .25f)
                    lineTo(size.width * .58f, size.height * .55f)
                    lineTo(size.width * .72f, size.height * .35f)
                    lineTo(size.width * .95f, size.height * .80f)
                    close()
                }
                drawPath(path, color)
                drawCircle(color, radius = size.minDimension * .07f, center = Offset(size.width * .57f, size.height * .17f))
            }
            "cutlery" -> {
                drawRoundRect(color, Offset(size.width * .25f, size.height * .14f), androidx.compose.ui.geometry.Size(size.width * .10f, size.height * .72f), CornerRadius(size.width * .05f))
                drawRoundRect(color, Offset(size.width * .62f, size.height * .14f), androidx.compose.ui.geometry.Size(size.width * .10f, size.height * .72f), CornerRadius(size.width * .05f))
                drawLine(color, Offset(size.width * .15f, size.height * .12f), Offset(size.width * .15f, size.height * .40f), strokeWidth = 1.4.dp.toPx())
                drawLine(color, Offset(size.width * .25f, size.height * .12f), Offset(size.width * .25f, size.height * .40f), strokeWidth = 1.4.dp.toPx())
                drawLine(color, Offset(size.width * .35f, size.height * .12f), Offset(size.width * .35f, size.height * .40f), strokeWidth = 1.4.dp.toPx())
            }
            "coins" -> {
                drawOval(color, topLeft = Offset(size.width * .12f, size.height * .20f), size = androidx.compose.ui.geometry.Size(size.width * .56f, size.height * .22f))
                drawOval(color, topLeft = Offset(size.width * .12f, size.height * .38f), size = androidx.compose.ui.geometry.Size(size.width * .56f, size.height * .22f))
                drawOval(color, topLeft = Offset(size.width * .12f, size.height * .56f), size = androidx.compose.ui.geometry.Size(size.width * .56f, size.height * .22f))
                drawCircle(Color(0xFFE8A53F), radius = size.minDimension * .23f, center = Offset(size.width * .72f, size.height * .67f))
            }
            else -> {
                drawRoundRect(color, Offset(size.width * .14f, size.height * .25f), androidx.compose.ui.geometry.Size(size.width * .72f, size.height * .56f), CornerRadius(4.dp.toPx()), style = Stroke(1.4.dp.toPx()))
                drawCircle(color, radius = size.minDimension * .07f, center = Offset(size.width * .39f, size.height * .51f))
                drawCircle(color, radius = size.minDimension * .07f, center = Offset(size.width * .61f, size.height * .51f))
                drawLine(color, Offset(size.width * .50f, size.height * .06f), Offset(size.width * .50f, size.height * .25f), strokeWidth = 1.4.dp.toPx())
                drawCircle(color, radius = size.minDimension * .04f, center = Offset(size.width * .50f, size.height * .06f))
            }
        }
    }
}
