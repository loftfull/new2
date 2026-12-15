package com.inspira.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.inspira.app.data.TagLibraryIndex
import com.inspira.app.data.TagSummary
import com.inspira.app.domain.MaterialKind
import com.inspira.app.domain.SavedMaterial

internal enum class TagOverviewMode {
    DEFAULT,
    ALL_TAGS,
    ALL_CLUSTERS,
}

/**
 * Interactive Phase-1 Tags destination.
 *
 * The immutable CanonicalTagsScreenContent remains available for reference
 * capture. Production uses this surface so tag cards drive deterministic local
 * fixture results instead of behaving like a static screenshot.
 */
@Composable
internal fun ProductTagsScreenContent(
    onOpenMaterial: (SavedMaterial) -> Unit,
) {
    var selectedTag by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var overviewMode by remember { mutableStateOf(TagOverviewMode.DEFAULT) }

    ProductTagsScreenContent(
        onOpenMaterial = onOpenMaterial,
        selectedTag = selectedTag,
        onSelectedTagChange = { selectedTag = it },
        query = query,
        onQueryChange = { query = it },
        overviewMode = overviewMode,
        onOverviewModeChange = { overviewMode = it },
    )
}

@Composable
internal fun ProductTagsScreenContent(
    onOpenMaterial: (SavedMaterial) -> Unit,
    selectedTag: String?,
    onSelectedTagChange: (String?) -> Unit,
    query: String,
    onQueryChange: (String) -> Unit,
    overviewMode: TagOverviewMode,
    onOverviewModeChange: (TagOverviewMode) -> Unit,
) {
    BackHandler(enabled = selectedTag != null) {
        onSelectedTagChange(null)
    }

    if (selectedTag == null) {
        TagOverview(
            onSelectTag = { onSelectedTagChange(it) },
            onOpenMaterial = onOpenMaterial,
            query = query,
            onQueryChange = onQueryChange,
            overviewMode = overviewMode,
            onOverviewModeChange = onOverviewModeChange,
        )
    } else {
        TagResults(
            tag = selectedTag,
            onBack = { onSelectedTagChange(null) },
            onOpenMaterial = onOpenMaterial,
        )
    }
}

@Composable
private fun TagOverview(
    onSelectTag: (String) -> Unit,
    onOpenMaterial: (SavedMaterial) -> Unit,
    query: String,
    onQueryChange: (String) -> Unit,
    overviewMode: TagOverviewMode,
    onOverviewModeChange: (TagOverviewMode) -> Unit,
) {
    val matchingTags = remember(query) { TagLibraryIndex.searchSummaries(query) }
    val searchFocusRequester = remember { FocusRequester() }

    BackHandler(enabled = query.isBlank() && overviewMode != TagOverviewMode.DEFAULT) {
        onOverviewModeChange(TagOverviewMode.DEFAULT)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 14.dp, end = 12.dp, top = 12.dp, bottom = 10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Теги",
                color = InspiraColors.TextPrimary,
                fontSize = InspiraType.ScreenTitle,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            ProductSearchQueryGlyph(
                modifier = Modifier
                    .size(18.dp)
                    .clickable { searchFocusRequester.requestFocus() }
                    .semantics { contentDescription = "Фокус поиска тегов" },
            )
        }
        Spacer(Modifier.height(5.dp))
        Text(
            text = "Теги добавляются автоматически из сохранённых публикаций\nи помогают быстрее находить нужное.",
            color = InspiraColors.TextSecondary,
            fontSize = 12.sp,
            lineHeight = 15.sp,
        )
        Spacer(Modifier.height(10.dp))
        TagSearchField(
            query = query,
            onQueryChange = {
                onQueryChange(it)
                if (it.isNotBlank()) onOverviewModeChange(TagOverviewMode.DEFAULT)
            },
            focusRequester = searchFocusRequester,
        )
        Spacer(Modifier.height(15.dp))

        if (query.isBlank()) {
            when (overviewMode) {
                TagOverviewMode.DEFAULT -> {
                    TagsSectionHeader(
                        title = "Популярные теги",
                        action = "Все теги  →",
                        actionContentDescription = "Открыть все теги",
                        onAction = { onOverviewModeChange(TagOverviewMode.ALL_TAGS) },
                    )
                    Spacer(Modifier.height(8.dp))
                    TagOverviewGrid(onSelectTag)
                    Spacer(Modifier.height(17.dp))
                    TagsSectionHeader(
                        title = "Кластеры",
                        action = "Все кластеры  →",
                        actionContentDescription = "Открыть все кластеры",
                        onAction = { onOverviewModeChange(TagOverviewMode.ALL_CLUSTERS) },
                    )
                    Spacer(Modifier.height(8.dp))
                    TagClusterGrid(onSelectTag)
                    Spacer(Modifier.height(16.dp))
                    TagsDesignPreview(
                        onOpenAllDesign = { onSelectTag("#дизайн") },
                        onOpenMaterial = onOpenMaterial,
                    )
                }
                TagOverviewMode.ALL_TAGS -> {
                    TagsSubviewHeader(
                        title = "Все теги",
                        onBack = { onOverviewModeChange(TagOverviewMode.DEFAULT) },
                    )
                    Spacer(Modifier.height(8.dp))
                    TagLibraryIndex.summaries().forEach { summary ->
                        TagSummaryRow(summary = summary, onSelectTag = onSelectTag)
                    }
                }
                TagOverviewMode.ALL_CLUSTERS -> {
                    TagsSubviewHeader(
                        title = "Все кластеры",
                        onBack = { onOverviewModeChange(TagOverviewMode.DEFAULT) },
                    )
                    Spacer(Modifier.height(8.dp))
                    TagClusterGrid(onSelectTag)
                }
            }
        } else {
            Text(
                text = "Результаты (${matchingTags.size})",
                color = InspiraColors.TextPrimary,
                fontSize = InspiraType.SectionTitle,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(8.dp))
            if (matchingTags.isEmpty()) {
                Text(
                    text = "Теги не найдены",
                    color = InspiraColors.TextSecondary,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 16.dp),
                )
            } else {
                matchingTags.forEach { summary ->
                    TagSummaryRow(summary = summary, onSelectTag = onSelectTag)
                }
            }
        }
    }
}

@Composable
private fun TagsSectionHeader(
    title: String,
    action: String,
    actionContentDescription: String,
    onAction: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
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
private fun TagsSubviewHeader(
    title: String,
    onBack: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        ProductBackGlyph(
            modifier = Modifier
                .size(20.dp)
                .clickable(onClick = onBack)
                .semantics { contentDescription = "Назад к обзору тегов" },
        )
        Spacer(Modifier.size(10.dp))
        Text(
            text = title,
            color = InspiraColors.TextPrimary,
            fontSize = InspiraType.SectionTitle,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun TagSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    focusRequester: FocusRequester,
) {
    val shape = RoundedCornerShape(10.dp)
    BasicTextField(
        value = query,
        onValueChange = onQueryChange,
        singleLine = true,
        textStyle = TextStyle(
            color = InspiraColors.TextPrimary,
            fontSize = 13.sp,
            fontFamily = InspiraTypography.Family,
        ),
        cursorBrush = SolidColor(InspiraColors.Accent),
        modifier = Modifier
            .focusRequester(focusRequester)
            .semantics { contentDescription = "Поиск по тегам" }
            .fillMaxWidth()
            .height(35.dp)
            .clip(shape)
            .background(Color.White)
            .border(0.6.dp, InspiraColors.Border, shape),
        decorationBox = { innerField ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TagSearchCanvasGlyph(modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(12.dp))
                Box(Modifier.weight(1f)) {
                    if (query.isBlank()) {
                        Text(
                            text = "Поиск по тегам",
                            color = InspiraColors.TextSecondary,
                            fontSize = 13.sp,
                        )
                    }
                    innerField()
                }
            }
        },
    )
}

@Composable
private fun TagSearchCanvasGlyph(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = 1.5.dp.toPx()
        drawCircle(
            color = InspiraColors.TextPrimary,
            radius = size.minDimension * .31f,
            center = Offset(size.width * .40f, size.height * .40f),
            style = Stroke(stroke),
        )
        drawLine(
            color = InspiraColors.TextPrimary,
            start = Offset(size.width * .62f, size.height * .62f),
            end = Offset(size.width * .88f, size.height * .88f),
            strokeWidth = stroke,
        )
    }
}

@Composable
private fun TagSummaryRow(
    summary: TagSummary,
    onSelectTag: (String) -> Unit,
) {
    Row(
        modifier = Modifier
            .semantics { contentDescription = "Тег: ${summary.tag}" }
            .clickable { onSelectTag(summary.tag) }
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = summary.tag,
            color = InspiraColors.TextPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = "${summary.materialCount} в локальной библиотеке",
            color = InspiraColors.TextSecondary,
            fontSize = 10.sp,
        )
    }
}

@Composable
private fun TagOverviewGrid(onSelectTag: (String) -> Unit) {
    val tags = listOf(
        Triple("#дизайн", "32 публикации", true),
        Triple("#интерьер", "27 публикаций", false),
        Triple("#мотивация", "24 публикации", false),
        Triple("#путешествия", "21 публикация", false),
        Triple("#рецепты", "16 публикаций", false),
        Triple("#финансы", "14 публикаций", false),
    )
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        tags.chunked(3).forEach { rowTags ->
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                rowTags.forEach { (tag, count, selected) ->
                    TagOverviewCard(
                        tag = tag,
                        count = count,
                        selected = selected,
                        modifier = Modifier.weight(1f),
                        onClick = { onSelectTag(tag) },
                    )
                }
            }
        }
    }
}

@Composable
private fun TagOverviewCard(
    tag: String,
    count: String,
    selected: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val spec = TagsPopularCardCanonicalSpec
    val shape = RoundedCornerShape(spec.radius)
    Column(
        modifier = modifier
            .semantics { contentDescription = "Тег: $tag" }
            .clickable(onClick = onClick)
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
            text = tag,
            color = if (selected) spec.selectedTextColor else InspiraColors.TextPrimary,
            fontSize = spec.titleSize,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
        Text(
            text = count,
            color = InspiraColors.TextSecondary,
            fontSize = spec.countSize,
            maxLines = 1,
        )
    }
}

@Composable
private fun TagClusterGrid(onSelectTag: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        canonicalTagClusters.chunked(2).forEach { rowClusters ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                rowClusters.forEach { cluster ->
                    TagClusterCard(
                        cluster = cluster,
                        modifier = Modifier.weight(1f),
                        onClick = { onSelectTag(cluster.clickTag) },
                    )
                }
            }
        }
    }
}

@Composable
private fun TagClusterCard(
    cluster: TagClusterPresentation,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val shell = TagsClusterCanonicalShellSpec
    val shape = RoundedCornerShape(shell.radius)
    Column(
        modifier = modifier
            .semantics { contentDescription = "Кластер: ${cluster.title.replace("\n", " ")}" }
            .clickable(onClick = onClick)
            .height(shell.height)
            .clip(shape)
            .background(shell.background)
            .border(shell.borderWidth, InspiraColors.Border, shape)
            .padding(shell.padding),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            TagClusterIcon(
                background = cluster.iconBackground,
                color = cluster.iconColor,
            )
            Column(
                modifier = Modifier
                    .padding(start = 10.dp)
                    .weight(1f),
            ) {
                Text(
                    text = cluster.title,
                    color = InspiraColors.TextPrimary,
                    fontSize = 12.sp,
                    lineHeight = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    cluster.tags.forEach { TagClusterPill(it) }
                }
            }
            ChevronRightCanvasGlyph(modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.weight(1f))
        Row(verticalAlignment = Alignment.CenterVertically) {
            OcrCanvasGlyph(
                color = InspiraColors.TextSecondary,
                modifier = Modifier.size(10.dp),
            )
            Spacer(Modifier.size(3.dp))
            Text(
                text = cluster.count,
                color = InspiraColors.TextSecondary,
                fontSize = 10.sp,
            )
        }
    }
}

@Composable
private fun TagClusterIcon(
    background: Color,
    color: Color,
) {
    Box(
        modifier = Modifier
            .size(35.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(background),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(20.dp)) {
            drawRoundRect(
                color = color,
                topLeft = Offset(size.width * .08f, size.height * .18f),
                size = Size(size.width * .84f, size.height * .60f),
                cornerRadius = CornerRadius(2.dp.toPx()),
                style = Stroke(1.6.dp.toPx()),
            )
            drawLine(
                color = color,
                start = Offset(size.width * .30f, size.height * .85f),
                end = Offset(size.width * .70f, size.height * .85f),
                strokeWidth = 1.5.dp.toPx(),
            )
        }
    }
}

@Composable
private fun TagClusterPill(text: String) {
    Text(
        text = text,
        color = InspiraColors.TextSecondary,
        fontSize = 8.5.sp,
        maxLines = 1,
        modifier = Modifier
            .background(Color(0xFFF1F4FC), RoundedCornerShape(8.dp))
            .padding(horizontal = 4.dp, vertical = 2.dp),
    )
}

@Composable
private fun TagResults(
    tag: String,
    onBack: () -> Unit,
    onOpenMaterial: (SavedMaterial) -> Unit,
) {
    val materials = remember(tag) { TagLibraryIndex.materialsFor(tag) }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 14.dp, end = 12.dp, top = 12.dp, bottom = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ProductBackGlyph(
                modifier = Modifier
                    .size(20.dp)
                    .semantics { contentDescription = "Назад к тегам" }
                    .clickable(onClick = onBack),
            )
            Spacer(Modifier.size(10.dp))
            Text(
                text = "По тегу $tag",
                color = InspiraColors.TextPrimary,
                fontSize = InspiraType.ScreenTitle,
                fontWeight = FontWeight.Bold,
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = "${materials.size} ${tagMaterialNoun(materials.size)} в локальной библиотеке",
            color = InspiraColors.TextSecondary,
            fontSize = 11.sp,
        )
        Spacer(Modifier.height(12.dp))

        if (materials.isEmpty()) {
            Text(
                text = "Для этого тега пока нет локальных материалов",
                color = InspiraColors.TextSecondary,
                fontSize = 12.sp,
            )
        } else {
            materials.forEach { material ->
                TagMaterialResult(
                    material = material,
                    onOpen = { onOpenMaterial(material) },
                )
                Spacer(Modifier.height(7.dp))
            }
        }
    }
}

@Composable
private fun TagMaterialResult(
    material: SavedMaterial,
    onOpen: () -> Unit,
) {
    val context = LocalContext.current
    val binding = remember(material.id.value, context) {
        val lookup: (String) -> Int = { name ->
            context.resources.getIdentifier(name, "drawable", context.packageName)
        }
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

    Row(
        modifier = Modifier
            .semantics { contentDescription = "Открыть: ${material.title}" }
            .clickable(onClick = onOpen)
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(Color.White)
            .border(0.6.dp, InspiraColors.Border, RoundedCornerShape(9.dp))
            .padding(7.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .width(92.dp)
                .clip(RoundedCornerShape(7.dp)),
        ) {
            CanonicalMediaFrame(material = material, binding = binding)
        }
        Column(
            modifier = Modifier
                .padding(start = 9.dp)
                .weight(1f),
        ) {
            Text(
                text = material.title,
                color = InspiraColors.TextPrimary,
                fontSize = 12.sp,
                lineHeight = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = if (material.kind == MaterialKind.VIDEO) "Видео · Instagram" else "Фото · Instagram",
                color = InspiraColors.TextSecondary,
                fontSize = 9.5.sp,
            )
            Spacer(Modifier.height(5.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                material.tags.take(3).forEach { item ->
                    Text(
                        text = item.value,
                        color = InspiraColors.TextSecondary,
                        fontSize = 8.5.sp,
                        modifier = Modifier
                            .background(InspiraColors.TagSurface, RoundedCornerShape(8.dp))
                            .padding(horizontal = 5.dp, vertical = 2.dp),
                    )
                }
            }
        }
    }
}

private fun tagMaterialNoun(count: Int): String {
    val mod100 = count % 100
    val mod10 = count % 10
    return when {
        mod100 in 11..14 -> "материалов"
        mod10 == 1 -> "материал"
        mod10 in 2..4 -> "материала"
        else -> "материалов"
    }
}
