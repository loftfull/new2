package com.inspira.app.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.inspira.app.data.LocalLibrarySearch
import com.inspira.app.data.ReferenceFixtureRepository
import com.inspira.app.data.TagLibraryIndex
import com.inspira.app.data.TagSummary
import com.inspira.app.domain.MaterialKind
import com.inspira.app.domain.SavedMaterial
import com.inspira.app.domain.Tag
import com.inspira.app.domain.Topic

enum class SearchScope(val labelRu: String) {
    ALL("Все"),
    TOPICS("Темы"),
    TAGS("Теги"),
    POSTS("Посты"),
}

internal val DefaultSearchRecentQueries = listOf("маркетинг", "кофе", "путешествия")

/** Real local Phase-1 search while canonical Search remains available as a visual reference. */
@Composable
fun ProductSearchScreenContent(
    onOpenMaterial: (SavedMaterial) -> Unit,
    initialQuery: String = "дизайн",
    initialBrowseAllTopics: Boolean = false,
    initialScope: SearchScope = if (initialBrowseAllTopics) SearchScope.TOPICS else SearchScope.ALL,
    recentQueries: List<String> = DefaultSearchRecentQueries,
    scrollState: ScrollState? = null,
    onRecentQueriesChange: (List<String>) -> Unit = {},
    onQueryStateChange: (String) -> Unit = {},
    onScopeStateChange: (SearchScope) -> Unit = {},
) {
    var query by remember(initialQuery) { mutableStateOf(initialQuery) }
    var scope by remember(initialScope) { mutableStateOf(initialScope) }
    val effectiveScrollState = scrollState ?: rememberScrollState()
    val updateQuery: (String) -> Unit = { next ->
        query = next
        onQueryStateChange(next)
    }
    val updateScope: (SearchScope) -> Unit = { next ->
        scope = next
        onScopeStateChange(next)
    }
    val result = remember(query) { LocalLibrarySearch.search(query) }
    val tagResults = remember(query) { TagLibraryIndex.searchSummaries(query) }
    val browseAllTopics = initialBrowseAllTopics && query.isBlank() && scope == SearchScope.TOPICS
    val topicResults = if (browseAllTopics) ReferenceFixtureRepository.topics else result.topics

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(effectiveScrollState)
            .padding(start = 14.dp, end = 12.dp, top = 12.dp, bottom = 10.dp),
    ) {
        Text(
            text = "Поиск",
            color = InspiraColors.TextPrimary,
            fontSize = InspiraType.ScreenTitle,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(9.dp))
        SearchInput(
            query = query,
            onQueryChange = updateQuery,
        )
        Spacer(Modifier.height(9.dp))
        SearchRecentQueries(
            recentQueries = recentQueries,
            onSelect = updateQuery,
            onClear = { onRecentQueriesChange(emptyList()) },
        )
        Spacer(Modifier.height(14.dp))
        SearchSegmentedFilter(
            selected = scope,
            onSelect = updateScope,
        )
        Spacer(Modifier.height(14.dp))

        val hasScopedResults = when (scope) {
            SearchScope.ALL -> result.topics.isNotEmpty() || tagResults.isNotEmpty() || result.materials.isNotEmpty()
            SearchScope.TOPICS -> topicResults.isNotEmpty()
            SearchScope.TAGS -> tagResults.isNotEmpty()
            SearchScope.POSTS -> result.materials.isNotEmpty()
        }

        if (query.isBlank() && !browseAllTopics) {
            SearchIdleState()
        } else if (!hasScopedResults) {
            SearchEmptyState()
        } else {
            if ((scope == SearchScope.ALL || scope == SearchScope.TOPICS) && topicResults.isNotEmpty()) {
                if (browseAllTopics) {
                    SearchSectionTitle("Темы (${topicResults.size})")
                } else {
                    SearchSectionHeader(
                        title = "Темы (${topicResults.size})",
                        action = "Все темы  →",
                        actionContentDescription = "Все темы",
                        onAction = { updateScope(SearchScope.TOPICS) },
                    )
                }
                Spacer(Modifier.height(7.dp))
                topicResults.forEach { topic ->
                    ProductTopicResult(
                        topic = topic,
                        onClick = { updateQuery(LocalLibrarySearch.queryForTopic(topic)) },
                    )
                    Spacer(Modifier.height(7.dp))
                }
                if (scope == SearchScope.ALL) {
                    Spacer(Modifier.height(5.dp))
                }
            }

            if ((scope == SearchScope.ALL || scope == SearchScope.TAGS) && tagResults.isNotEmpty()) {
                SearchSectionHeader(
                    title = "Теги (${tagResults.size})",
                    action = "Все теги  →",
                    actionContentDescription = "Все теги",
                    onAction = { updateScope(SearchScope.TAGS) },
                )
                Spacer(Modifier.height(7.dp))
                SearchTagResultsRow(tagResults)
                if (scope == SearchScope.ALL) {
                    Spacer(Modifier.height(5.dp))
                }
            }

            if ((scope == SearchScope.ALL || scope == SearchScope.POSTS) && result.materials.isNotEmpty()) {
                SearchPostSectionHeader("Посты (${result.materials.size})")
                Spacer(Modifier.height(7.dp))
                result.materials.forEach { material ->
                    ProductMaterialResult(
                        material = material,
                        onOpen = { onOpenMaterial(material) },
                        onTagClick = { tag -> updateQuery(LocalLibrarySearch.queryForTag(tag)) },
                    )
                    Spacer(Modifier.height(6.dp))
                }
            }
        }
    }
}

@Composable
private fun SearchInput(
    query: String,
    onQueryChange: (String) -> Unit,
) {
    val shape = RoundedCornerShape(10.dp)
    BasicTextField(
        value = query,
        onValueChange = onQueryChange,
        singleLine = true,
        textStyle = TextStyle(
            color = InspiraColors.TextPrimary,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = InspiraTypography.Family,
        ),
        cursorBrush = SolidColor(InspiraColors.Accent),
        modifier = Modifier
            .semantics { contentDescription = "Поиск по библиотеке" }
            .fillMaxWidth()
            .height(36.dp)
            .clip(shape)
            .background(Color(0xFFF0F3FF)),
        decorationBox = { innerField ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ProductSearchQueryGlyph(modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(11.dp))
                Box(Modifier.weight(1f)) {
                    if (query.isBlank()) {
                        Text(
                            text = "Поиск по библиотеке",
                            color = InspiraColors.TextSecondary,
                            fontSize = 13.sp,
                        )
                    }
                    innerField()
                }
                if (query.isNotEmpty()) {
                    CloseCanvasGlyph(
                        modifier = Modifier
                            .size(19.dp)
                            .clickable { onQueryChange("") }
                            .semantics { contentDescription = "Очистить поиск" },
                    )
                }
            }
        },
    )
}

@Composable
private fun SearchRecentQueries(
    recentQueries: List<String>,
    onSelect: (String) -> Unit,
    onClear: () -> Unit,
) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "Недавние запросы",
                color = InspiraColors.TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "Очистить все",
                color = InspiraColors.TextSecondary,
                fontSize = 11.5.sp,
                modifier = Modifier
                    .clickable(onClick = onClear)
                    .semantics { contentDescription = "Очистить недавние запросы" },
            )
        }
        if (recentQueries.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                recentQueries.forEach { item ->
                    Row(
                        modifier = Modifier
                            .clickable { onSelect(item) }
                            .background(Color(0xFFF2F4FB), RoundedCornerShape(14.dp))
                            .padding(horizontal = 11.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        HistoryCanvasGlyph(modifier = Modifier.size(11.dp))
                        Spacer(Modifier.size(4.dp))
                        Text(
                            text = item,
                            color = InspiraColors.TextPrimary,
                            fontSize = 11.sp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchSegmentedFilter(
    selected: SearchScope,
    onSelect: (SearchScope) -> Unit,
) {
    val shape = RoundedCornerShape(9.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(28.dp)
            .clip(shape)
            .border(0.6.dp, InspiraColors.Border, shape),
    ) {
        SearchScope.entries.forEach { scope ->
            val isSelected = scope == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxSize()
                    .background(if (isSelected) Color(0xFFF2F0FF) else Color.White)
                    .then(
                        if (isSelected) {
                            Modifier.border(1.dp, Color(0xFF7767FF), shape)
                        } else {
                            Modifier
                        },
                    )
                    .clickable { onSelect(scope) }
                    .semantics { contentDescription = "Фильтр поиска: ${scope.labelRu}" },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = scope.labelRu,
                    color = if (isSelected) Color(0xFF4937E9) else InspiraColors.TextSecondary,
                    fontSize = 11.sp,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                )
            }
        }
    }
}

@Composable
private fun SearchSectionTitle(title: String) {
    Text(
        text = title,
        color = InspiraColors.TextPrimary,
        fontSize = InspiraType.SectionTitle,
        fontWeight = FontWeight.Bold,
    )
}

@Composable
private fun SearchSectionHeader(
    title: String,
    action: String,
    actionContentDescription: String,
    onAction: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = title,
            color = InspiraColors.TextPrimary,
            fontSize = InspiraType.SectionTitle,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = action,
            color = InspiraColors.TextSecondary,
            fontSize = 11.5.sp,
            modifier = Modifier
                .clickable(onClick = onAction)
                .semantics { contentDescription = actionContentDescription },
        )
    }
}

@Composable
private fun SearchPostSectionHeader(title: String) {
    Row(
        modifier = Modifier.semantics { contentDescription = "Результаты поиска: Посты" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            color = InspiraColors.TextPrimary,
            fontSize = InspiraType.SectionTitle,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f),
        )
        Row(
            modifier = Modifier
                .semantics {
                    contentDescription = "Текущая сортировка постов: Сначала релевантные"
                }
                .background(Color.White, RoundedCornerShape(12.dp))
                .border(0.5.dp, InspiraColors.Border, RoundedCornerShape(12.dp))
                .padding(horizontal = 9.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Сначала релевантные",
                color = InspiraColors.TextPrimary,
                fontSize = 10.sp,
            )
            Spacer(Modifier.size(3.dp))
            ChevronDownCanvasGlyph(modifier = Modifier.size(8.dp))
        }
        Spacer(Modifier.size(5.dp))
        ListAddCanvasGlyph(
            modifier = Modifier
                .size(12.dp)
                .semantics { contentDescription = "Иконка списка постов" },
        )
    }
}

@Composable
private fun ProductTopicResult(
    topic: Topic,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .semantics { contentDescription = "Искать тему: ${topic.name}" }
            .clickable(onClick = onClick)
            .fillMaxWidth()
            .height(73.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(Color.White)
            .border(0.6.dp, InspiraColors.Border, RoundedCornerShape(9.dp))
            .padding(9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .semantics { contentDescription = "Иконка темы: ${topic.name}" }
                .size(51.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0xFFF0ECFF)),
            contentAlignment = Alignment.Center,
        ) {
            ProductTopicGlyph(
                modifier = Modifier
                    .size(30.dp)
                    .semantics { contentDescription = "Глиф темы: ${topic.name}" },
            )
        }
        Column(
            modifier = Modifier
                .padding(start = 10.dp)
                .weight(1f),
        ) {
            Text(
                text = topic.name,
                color = InspiraColors.TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "${topic.count} сохранённых материалов",
                color = InspiraColors.TextSecondary,
                fontSize = 10.5.sp,
            )
            if (topic.id.value == "design") {
                Text(
                    text = "Идеи, вдохновение, инструменты и примеры\nхорошего дизайна",
                    color = InspiraColors.TextSecondary,
                    fontSize = 10.sp,
                    lineHeight = 12.sp,
                    maxLines = 2,
                )
            }
        }
        ChevronRightCanvasGlyph(
            modifier = Modifier
                .size(22.dp)
                .semantics { contentDescription = "Стрелка темы: ${topic.name}" },
        )
    }
}

@Composable
private fun SearchTagResultsRow(summaries: List<TagSummary>) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val cardWidth = (maxWidth - 18.dp) / 4f
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            summaries.forEach { summary ->
                ProductTagResult(
                    summary = summary,
                    selected = summary.tag == "#дизайн",
                    modifier = Modifier.width(cardWidth),
                )
            }
        }
    }
}

@Composable
private fun ProductTagResult(
    summary: TagSummary,
    selected: Boolean,
    modifier: Modifier,
) {
    val spec = TagsPopularCardCanonicalSpec
    val shape = RoundedCornerShape(spec.radius)
    Column(
        modifier = modifier
            .semantics { contentDescription = "Результат тега: ${summary.tag}" }
            .height(spec.height)
            .clip(shape)
            .background(if (selected) spec.selectedBackground else spec.unselectedBackground)
            .border(
                width = if (selected) spec.selectedBorderWidth else spec.unselectedBorderWidth,
                color = if (selected) spec.selectedBorderColor else InspiraColors.Border,
                shape = shape,
            )
            .padding(horizontal = spec.horizontalPadding, vertical = spec.verticalPadding),
    ) {
        Text(
            text = summary.tag,
            color = if (selected) spec.selectedTextColor else InspiraColors.TextPrimary,
            fontSize = spec.titleSize,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
        Text(
            text = searchTagCountLabel(summary.materialCount),
            color = InspiraColors.TextSecondary,
            fontSize = spec.countSize,
            maxLines = 1,
        )
    }
}

private fun searchTagCountLabel(count: Int): String {
    val mod100 = count % 100
    val mod10 = count % 10
    val noun = when {
        mod100 in 11..14 -> "постов"
        mod10 == 1 -> "пост"
        mod10 in 2..4 -> "поста"
        else -> "постов"
    }
    return "$count $noun"
}

@Composable
private fun ProductMaterialResult(
    material: SavedMaterial,
    onOpen: () -> Unit,
    onTagClick: (Tag) -> Unit,
) {
    val context = LocalContext.current
    val binding = remember(material.id.value, context) {
        val lookup: (String) -> Int = { name ->
            context.resources.getIdentifier(name, "drawable", context.packageName)
        }
        resolveSearchCanonicalMediaBinding(
            materialId = material.id.value,
            resourceLookup = lookup,
        ) ?: run {
            val saved = CanonicalMediaBinder.resolve(
                CanonicalMediaSurface.SAVED,
                material.id.value,
                lookup,
            )
            if (saved.exactResourceAvailable) {
                saved
            } else {
                CanonicalMediaBinder.resolve(
                    CanonicalMediaSurface.HOME,
                    material.id.value,
                    lookup,
                )
            }
        }
    }
    val spec = SearchPostCanonicalShellSpec
    val shape = RoundedCornerShape(spec.radius)
    val canonicalSearchRowHeight = SearchCanonicalMediaContract.slice(material.id.value)?.let { slice ->
        spec.mediaWidth / slice.aspectRatio
    }

    Row(
        modifier = Modifier
            .semantics { contentDescription = "Открыть: ${material.title}" }
            .clickable(onClick = onOpen)
            .fillMaxWidth()
            .then(
                if (canonicalSearchRowHeight != null) Modifier.height(canonicalSearchRowHeight) else Modifier,
            )
            .clip(shape)
            .background(Color.White)
            .border(spec.borderWidth, InspiraColors.Border, shape),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .semantics { contentDescription = "Медиа результата: ${material.title}" }
                .width(spec.mediaWidth),
        ) {
            CanonicalMediaFrame(
                material = material,
                binding = binding,
            )
        }
        Column(
            modifier = Modifier
                .padding(spec.contentPadding)
                .weight(1f),
        ) {
            SearchPostCanonicalTitleRow(material.title)
            Text(
                text = if (material.kind == MaterialKind.VIDEO) "Видео · Instagram" else "Фото · Instagram",
                color = InspiraColors.TextSecondary,
                fontSize = 9.5.sp,
            )
            material.authorComment?.let { comment ->
                SearchPostAuthorComment(
                    title = material.title,
                    comment = comment,
                )
            }
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                material.tags.take(3).forEach { tag ->
                    Text(
                        text = tag.value,
                        color = InspiraColors.TextSecondary,
                        fontSize = 8.5.sp,
                        modifier = Modifier
                            .semantics { contentDescription = "Искать тег: ${tag.value}" }
                            .clickable { onTagClick(tag) }
                            .background(Color(0xFFF1F4FC), RoundedCornerShape(8.dp))
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                }
            }
            if (canonicalSearchRowHeight != null) {
                Spacer(Modifier.weight(1f))
            } else {
                Spacer(Modifier.height(4.dp))
            }
            SearchPostCanonicalSavedFooter(material.title)
        }
        SearchPostCanonicalOverflow(material.title)
    }
}

@Composable
private fun SearchIdleState() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 56.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "Введите название, тему или тег",
            color = InspiraColors.TextSecondary,
            fontSize = 12.sp,
        )
    }
}

@Composable
private fun SearchEmptyState() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 56.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "Ничего не найдено",
            color = InspiraColors.TextPrimary,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "Попробуйте изменить запрос",
            color = InspiraColors.TextSecondary,
            fontSize = 12.sp,
        )
    }
}
