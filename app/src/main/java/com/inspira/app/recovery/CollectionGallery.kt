package com.inspira.app.recovery

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.staggeredgrid.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal enum class CollectionMediaFilter(val label: String, val icon: String) {
    All("Все", "grid2"), Photos("Фото", "image"), Videos("Видео", "play"), Other("Другие", "article"),
    Articles("Статьи", "document");

    fun matches(tile: CollectionMediaTile): Boolean = when (this) {
        All -> true
        Photos -> !tile.video
        Videos -> tile.video
        Other, Articles -> false
    }
}

internal enum class CollectionView(val label: String, val icon: String) {
    Wall("Мозаика", "grid2"), Cards("Карточки", "stack"), ThreeColumns("3 в ряд", "grid3"), List("Список", "list"),
}

internal fun collectionMaterials(entries: List<LibraryEntry>, content: CollectionGalleryContent,
    filter: CollectionMediaFilter): List<LibraryEntry> {
    val matching = when (filter) {
        CollectionMediaFilter.All -> return entries.distinctBy(LibraryEntry::id)
        CollectionMediaFilter.Other -> content.otherMaterials
        CollectionMediaFilter.Articles -> entries.filter { it.format == "Статья" }
        else -> content.tiles.filter(filter::matches).map(CollectionMediaTile::entry)
    }.mapTo(hashSetOf(), LibraryEntry::id)
    return entries.distinctBy(LibraryEntry::id).filter { it.id in matching }
}

internal data class CollectionMediaTile(
    val entry: LibraryEntry,
    val asset: JSONObject,
    val file: File,
    val video: Boolean,
    val poster: File?,
    val posterAsset: JSONObject? = null,
) {
    val key get() = "media-${entry.id}-${asset.text("id")}"
}

internal data class CollectionGalleryContent(
    val tiles: List<CollectionMediaTile>,
    val otherMaterials: List<LibraryEntry>,
)

@Composable
private fun collectionRatio(tile: CollectionMediaTile): Float =
    if (tile.video) collectionMediaRatio(assetAspectRatio(tile.asset) ?: assetAspectRatio(tile.posterAsset)
        ?: if (tile.entry.isReel()) 9f / 16 else 16f / 9)
    else collectionMediaRatio(rememberPhotoRatio(tile.asset, tile.file))

internal fun collectionMediaRatio(ratio: Float?): Float = ratio?.takeIf { it.isFinite() && it > 0f }
    ?.coerceIn(1f / 3f, 3f) ?: 1f

internal fun combinedCollectionEntries(
    directEntries: List<LibraryEntry>,
    children: List<LibraryCollection>,
    collectionsByParent: Map<String?, List<LibraryCollection>>,
    materialById: Map<String, LibraryEntry>,
): List<LibraryEntry> {
    val pending = ArrayDeque(children)
    val visited = hashSetOf<String>()
    val entries = directEntries.associateByTo(linkedMapOf(), LibraryEntry::id)
    while (pending.isNotEmpty()) {
        val child = pending.removeFirst()
        if (!visited.add(child.id)) continue
        child.visibleMembers.forEach { id ->
            materialById[id]?.let { entries.putIfAbsent(id, it) }
        }
        pending.addAll(collectionsByParent[child.id].orEmpty())
    }
    return entries.values.sortedByDescending(LibraryEntry::savedAt)
}

internal fun collectionGalleryContent(
    entries: List<LibraryEntry>,
    store: LibraryStore,
    acrossFolders: Boolean,
): CollectionGalleryContent {
    val media = mutableListOf<CollectionMediaTile>()
    val otherMaterials = mutableListOf<LibraryEntry>()
    val allFiles = hashSetOf<File>()
    for (entry in entries) {
        // PDF previews and article illustrations can appear in the wall while the full item remains in Other.
        val hasReaderContent = when (entry.format) {
            "Статья", "Документ", "Текст", "Скан" -> true
            "Ссылка" -> !entry.isReel() && youtubeVideoId(entry.url) == null
            else -> false
        } ||
            entry.attachments.any { it.text("mimeType") == "application/pdf" }
        val embedded = entry.readerBlocks.asSequence().filter { it.text("kind") in setOf("IMAGE", "VIDEO") }
            .map { it.text("attachmentId") }.filter(String::isNotBlank).toSet()
        val sourceVideo = entry.filterFormat() in setOf("Видео", "Reels")
        val candidates = (galleryAssets(entry, null) + entry.visualAttachments.filter {
            it.text("id") in embedded
        }).filterNot { sourceVideo && it.text("role") in setOf("POSTER", "COVER") }
            .distinctBy { it.text("id").ifBlank { it.text("sha256") } }
        val available = candidates.mapNotNull { asset ->
            val mime = asset.text("mimeType")
            val video = mime.startsWith("video/")
            val file = when {
                video -> store.usableVideoFile(asset)
                mime.startsWith("image/") -> store.localFile(asset)?.takeIf { it.length() > 0 }
                else -> null
            } ?: return@mapNotNull null
            CollectionMediaTile(entry, asset, file, video, null)
        }.distinctBy(CollectionMediaTile::file)
        val cover = entry.localCover(store)
        val coverFile = cover?.let(store::localFile)?.takeIf { it.length() > 0 }
        val usePoster = available.size == 1 && available.first().video && coverFile != null
        if (hasReaderContent || available.isEmpty() && coverFile == null) otherMaterials += entry
        when {
            available.isNotEmpty() -> {
                for (tile in available) {
                    if (!acrossFolders || allFiles.add(tile.file)) {
                        media += if (usePoster) tile.copy(poster = coverFile, posterAsset = cover) else tile
                    }
                }
            }
            cover != null && coverFile != null -> {
                if (!acrossFolders || allFiles.add(coverFile)) media += CollectionMediaTile(entry, cover, coverFile,
                    sourceVideo, coverFile.takeIf { sourceVideo }, cover.takeIf { sourceVideo })
            }
        }
    }
    return CollectionGalleryContent(media, otherMaterials)
}

@Composable
internal fun CollectionGallery(
    name: String,
    entries: List<LibraryEntry>,
    store: LibraryStore,
    loading: Boolean,
    error: String?,
    filter: CollectionMediaFilter,
    folders: Boolean,
    onFilter: (CollectionMediaFilter) -> Unit,
    onFolders: (Boolean) -> Unit,
    onBack: () -> Unit,
    onOpen: (String, String?, List<String>) -> Unit,
    children: List<LibraryCollection> = emptyList(),
    collectionsByParent: Map<String?, List<LibraryCollection>> = emptyMap(),
    materialById: Map<String, LibraryEntry> = emptyMap(),
    childCounts: Map<String, Int> = emptyMap(),
    rule: CollectionRule? = null,
    onOpenChild: (String) -> Unit = {},
    onCreateChild: () -> Unit = {},
    onCollectionActions: (String) -> Unit = {},
    onAnalyze: (() -> Unit)? = null,
    tagAliases: TagAliases = TagAliases(),
    onWatchVideos: ((String, String, List<String>) -> Unit)? = null,
) {
    var view by rememberSaveable { mutableStateOf(CollectionView.Wall) }
    var showOptions by rememberSaveable { mutableStateOf(false) }
    var showFilters by rememberSaveable { mutableStateOf(false) }
    var appliedFilters by rememberSaveable { mutableStateOf(MaterialFilters()) }
    var draftFilters by rememberSaveable { mutableStateOf(MaterialFilters()) }
    val filters = remember(appliedFilters, tagAliases) { appliedFilters.normalized(tagAliases) }
    val filterDate = rememberFilterDate()
    val scopeEntries = remember(folders, entries, children, collectionsByParent, materialById) {
        if (folders) entries else combinedCollectionEntries(entries, children, collectionsByParent, materialById)
    }
    val wall = view == CollectionView.Wall
    val content by key(scopeEntries, store) {
        produceState<CollectionGalleryContent?>(null) {
            value = withContext(Dispatchers.IO) { collectionGalleryContent(scopeEntries, store, acrossFolders = false) }
        }
    }
    val current = content
    val filterEntries = remember(scopeEntries, current, filter) {
        current?.let { collectionMaterials(scopeEntries, it, filter) }.orEmpty()
    }
    val filtered = filters.conditionCount > 0
    val engine = if ((filtered || showFilters) && current != null) rememberFilterQueryEngine(filterEntries, tagAliases) else null
    val appliedEngine = engine.takeIf { filtered }
    val sortDate = filterDate.takeIf { filters.hasPeriod }
    val buildResults = {
        val matching = appliedEngine?.matching(filters, filterDate.zone, filterDate.today) ?: filterEntries
        filters.ordered(matching)
    }
    val sorted = when {
        filtered && appliedEngine == null -> null
        filterEntries.size < 400 -> remember(filterEntries, filters, sortDate, appliedEngine, calculation = buildResults)
        else -> key(filterEntries, filters, sortDate, appliedEngine) {
            produceState<List<LibraryEntry>?>(null) {
                value = withContext(Dispatchers.Default) { buildResults() }
            }.value
        }
    }
    val shownMaterials = sorted.orEmpty()
    val shownMedia = remember(current, shownMaterials, filter, filtered, folders) {
        val byEntry = current?.tiles.orEmpty().filter(filter::matches).groupBy { it.entry.id }
        val tiles = shownMaterials.flatMap { byEntry[it.id].orEmpty() }
        // In the unfiltered flat wall, one visual can stand for multiple linked copies.
        // Explicit filters show each matching material before any cross-material deduplication.
        if (!folders && !filtered) tiles.distinctBy(CollectionMediaTile::file) else tiles
    }
    val playableVideos = remember(shownMedia) {
        shownMedia.filter { it.asset.text("mimeType").startsWith("video/") }.distinctBy { it.entry.id }
    }
    val shownText = remember(current, shownMaterials, filter, shownMedia) {
        when {
            filter == CollectionMediaFilter.Other || filter == CollectionMediaFilter.Articles -> shownMaterials
            filter == CollectionMediaFilter.All -> {
                val mediaEntryIds = shownMedia.mapTo(hashSetOf()) { it.entry.id }
                val textEntryIds = current?.otherMaterials.orEmpty().mapTo(hashSetOf(), LibraryEntry::id)
                shownMaterials.filter { it.id in textEntryIds && it.id !in mediaEntryIds }
            }
            else -> emptyList()
        }
    }
    val showChildFolders = folders && filter == CollectionMediaFilter.All && !filtered
    val ids = remember(shownMedia, shownText) {
        (shownMedia.map { it.entry.id } + shownText.map(LibraryEntry::id)).distinct()
    }
    var framingTarget by rememberSaveable { mutableStateOf<MediaTarget?>(null) }
    val framingTile = current?.tiles?.firstOrNull { tile ->
        tile.entry.id == framingTarget?.entryId && tile.asset.text("id") == framingTarget?.attachmentId
    }
    val gridState = key(folders, filter, filters) { rememberLazyStaggeredGridState() }
    val cardsState = key(folders, filter, view, filters) { rememberLazyGridState() }
    val singleColumn = LocalDensity.current.fontScale >= 1.5f
    val empty = when {
        error != null -> error
        filtered -> "Нет материалов по выбранным фильтрам"
        filter == CollectionMediaFilter.Photos -> "Здесь пока нет фото"
        filter == CollectionMediaFilter.Videos -> "Здесь пока нет видео"
        filter == CollectionMediaFilter.Other -> "Здесь пока нет других материалов"
        filter == CollectionMediaFilter.Articles -> "Здесь пока нет статей"
        rule != null -> "Пока нет материалов по этим правилам"
        else -> "В коллекции пока нет материалов"
    }
    Column(Modifier.fillMaxSize().background(HubPalette.Background).testTag("collection-gallery")) {
        val visibleCount = if (sorted == null || current == null) null else shownMaterials.size
        HubPageHeader(name, Modifier.padding(horizontal = 6.dp), back = onBack, backLabel = "К коллекциям",
            supporting = visibleCount?.takeIf { it > 0 || filtered }?.let(::materialCount)) {
            HubIcon("tune", "Фильтры коллекции", { draftFilters = filters; showFilters = true },
                selected = filters.hasOptions, enabled = !loading && current != null && error == null,
                accessibilityState = filters.conditionCount.takeIf { it > 0 }?.let { "Выбрано: $it" },
                badgeCount = filters.conditionCount)
            HubIcon(view.icon, "Вид и сортировка коллекции", { showOptions = true }, accessibilityState = view.label)
            HubIcon("add", "Создать вложенную коллекцию", onCreateChild)
        }
        LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth().testTag("collection-filters"),
        ) {
            item {
                Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CollectionMediaFilter.entries.filterNot { it == CollectionMediaFilter.Articles }.forEach { option ->
                        val selected = filter == option
                        CollectionFilterChip(option.label, option.icon, selected,
                            Modifier.selectable(selected, role = Role.RadioButton) { onFilter(option) })
                    }
                }
            }
            item { CollectionFilterChip("По папкам", "folder", folders,
                Modifier.toggleable(folders, role = Role.Switch, onValueChange = onFolders)) }
            item { CollectionFilterChip(CollectionMediaFilter.Articles.label, CollectionMediaFilter.Articles.icon,
                filter == CollectionMediaFilter.Articles, Modifier.selectable(filter == CollectionMediaFilter.Articles,
                    role = Role.RadioButton) { onFilter(CollectionMediaFilter.Articles) }) }
        }
        if (error != null) {
            HubScreenState("info", error, Modifier.padding(HubDimensions.PagePadding), error = true)
        } else if (loading || current == null || sorted == null) {
            HubLoadingState("Открываем коллекцию", Modifier.padding(HubDimensions.PagePadding))
        } else if (wall) LazyVerticalStaggeredGrid(
            columns = StaggeredGridCells.Fixed(if (singleColumn) 1 else 2),
            state = gridState,
            modifier = Modifier.fillMaxSize().testTag("collection-wall"),
            contentPadding = PaddingValues(start = 12.dp, top = 4.dp, end = 12.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalItemSpacing = 8.dp,
        ) {
            if (onAnalyze != null && scopeEntries.isNotEmpty()) item(span = StaggeredGridItemSpan.FullLine) {
                CollectionAnalyzeAction(onAnalyze)
            }
            if (rule != null) item(span = StaggeredGridItemSpan.FullLine) {
                Text("По правилам · ${rule.summary()}", Modifier.padding(vertical = 8.dp), color = HubPalette.Muted)
            }
            if (showChildFolders) items(children, key = { "collection-${it.id}" }) { child ->
                CollectionTile(child, store, child.visibleMembers.mapNotNull(materialById::get),
                    childCounts[child.id] ?: 0, onOpenChild, onCollectionActions)
            }
            if (shownMedia.isEmpty() && shownText.isEmpty() && (!showChildFolders || children.isEmpty())) {
                item(span = StaggeredGridItemSpan.FullLine) {
                    HubScreenState("folder", empty)
                }
            }
            items(shownMedia, key = CollectionMediaTile::key) { tile ->
                val entry = tile.entry
                val origin = entry.json.optJSONObject("recoveryPartOrigin")
                val linked = origin?.text("materialId")?.let(materialById::get)
                val title = linked?.readerTitle ?: entry.readerTitle
                val sourceUrl = linked?.url ?: origin?.text("url")?.takeIf(String::isNotBlank) ?: entry.url
                val sourceKey = catalogSourceKey(sourceUrl)
                val source = catalogSourceName(sourceKey, sourceUrl)
                val topic = (linked ?: entry).topic.takeUnless { it == "Без темы" }
                val localVideo = tile.asset.text("mimeType").startsWith("video/")
                val attachment = tile.asset.text("id").takeIf { it.isNotBlank() && (!tile.video || localVideo) }
                val onClick = { onOpen(entry.id, attachment, ids) }
                val actionLabel = when {
                    localVideo -> "Открыть видео"
                    tile.video -> "Открыть материал"
                    else -> "Открыть изображение"
                }
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                    .background(HubPalette.Surface).combinedClickable(role = Role.Button,
                        onClickLabel = actionLabel, onClick = onClick,
                        onLongClickLabel = "Настроить кадр", onLongClick = attachment?.takeUnless { tile.video }?.let {
                            { framingTarget = MediaTarget(entry.id, it) }
                        })) {
                    Box(Modifier.fillMaxWidth().aspectRatio(collectionRatio(tile))
                        .background(HubPalette.Soft).testTag("collection-media-${entry.id}")) {
                        val tileModifier = Modifier.fillMaxSize().testTag("collection-tile-${tile.asset.text("id")}")
                        LocalPicture(if (tile.video) tile.poster else tile.file, title, tileModifier,
                            fit = true, target = 640, videoFile = tile.file.takeIf { localVideo },
                            preferVideoFrame = localVideo,
                            framing = (if (tile.video) tile.posterAsset else tile.asset)?.let(entry::imageFraming))
                        if (tile.video) {
                            val duration = videoTimeLabel(tile.asset.takeIf { localVideo }, tile.file.takeIf { localVideo })
                            val kind = if (localVideo) "video" else "download"
                            val label = if (!localVideo) "Видео в источнике" else if (entry.isReel()) "Reels" else "Видео"
                            MediaCornerBadge(kind, label, duration,
                                duration?.let { "Продолжительность $it" },
                                Modifier.align(Alignment.BottomEnd).padding(5.dp), compact = true,
                                contentTag = "collection-${tile.asset.text("id")}")
                        }
                    }
                    if (folders) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(title, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                            SourceMetadataLine(sourceKey, source, sourceUrl,
                                Modifier.testTag("collection-source-${entry.id}")) {
                                topic?.takeUnless { it == source }?.let {
                                    Text(it, Modifier.widthIn(max = 70.dp), color = HubPalette.Muted,
                                        fontSize = 10.sp, lineHeight = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
            val wideText = singleColumn || shownMedia.isEmpty()
            items(shownText, key = { "material-${it.id}" },
                span = { if (wideText) StaggeredGridItemSpan.FullLine else StaggeredGridItemSpan.SingleLane }) { entry ->
                MaterialTile(entry, store, if (wideText) 1 else 2, false, compactList = wideText,
                    showTypeLabel = wideText) { onOpen(entry.id, null, ids) }
            }
        } else {
            val columns = when {
                singleColumn || view == CollectionView.List -> 1
                view == CollectionView.ThreeColumns -> 3
                else -> 2
            }
            val materialIds = remember(shownMaterials) { shownMaterials.map(LibraryEntry::id) }
            LazyVerticalGrid(GridCells.Fixed(columns), state = cardsState, modifier = Modifier.fillMaxSize()
                .testTag(if (view == CollectionView.List) "collection-list" else "collection-cards"),
                contentPadding = PaddingValues(start = 12.dp, top = 4.dp, end = 12.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onAnalyze != null && scopeEntries.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                    CollectionAnalyzeAction(onAnalyze)
                }
                if (rule != null) item(span = { GridItemSpan(maxLineSpan) }) {
                    Text("По правилам · ${rule.summary()}", Modifier.padding(vertical = 8.dp), color = HubPalette.Muted)
                }
                if (showChildFolders) items(children, key = { "collection-${it.id}" }) { child ->
                    CollectionTile(child, store, child.visibleMembers.mapNotNull(materialById::get),
                        childCounts[child.id] ?: 0, onOpenChild, onCollectionActions)
                }
                if (shownMaterials.isEmpty() && (!showChildFolders || children.isEmpty())) {
                    item(span = { GridItemSpan(maxLineSpan) }) { HubScreenState("folder", empty) }
                }
                items(shownMaterials, key = { it.id }) { entry ->
                    MaterialTile(entry, store, columns, feedView = view == CollectionView.Cards && columns == 1,
                        compactList = view == CollectionView.List, showTypeLabel = true) { onOpen(entry.id, null, materialIds) }
                }
            }
        }
    }
    if (showOptions) RecoverySheet(onDismiss = { showOptions = false }) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = HubDimensions.PagePadding)) {
            RecoverySheetHeader("Вид коллекции", "Закрыть вид коллекции", { showOptions = false })
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    CollectionView.entries.forEach { option ->
                        HubSelectionRow(option.label, option == view, onClick = { view = option; showOptions = false },
                            leading = { Glyph(option.icon, HubPalette.Accent, 20.dp) })
                    }
                }
                if (onWatchVideos != null && playableVideos.isNotEmpty()) {
                    ImportActionRow("play", "Видео на весь экран") {
                        val first = playableVideos.first()
                        showOptions = false
                        onWatchVideos(first.entry.id, first.asset.text("id"), playableVideos.map { it.entry.id })
                    }
                }
                Text("Сортировка", Modifier.padding(top = HubDimensions.ItemGap), style = HubType.CardTitle)
                Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    filterSortOptions.forEach { option ->
                        HubSelectionRow(option, option == filters.sort,
                            onClick = { appliedFilters = filters.copy(sort = option); showOptions = false })
                    }
                }
                Spacer(Modifier.height(HubDimensions.ItemGap))
            }
        }
    }
    if (showFilters) {
        val draft = remember(draftFilters, tagAliases) { draftFilters.normalized(tagAliases) }
        val evaluation = rememberFilterEvaluation(engine, draft, filterDate)
        val scope = if (folders) "Только эта папка" else "С вложенными папками"
        val quickFilter = filter.takeUnless { it == CollectionMediaFilter.All }?.let { " · ${it.label}" }.orEmpty()
        MaterialFiltersSheet(draft, evaluation, tagAliases, onChange = { draftFilters = it },
            onApply = { if (evaluation != null) { appliedFilters = draft; showFilters = false } },
            onClose = { showFilters = false },
            scopeLabel = "$name · $scope$quickFilter", today = filterDate.today)
    }
    if (framingTile != null) {
        ImageFramingSheet(framingTile.entry, framingTile.asset, framingTile.file, store,
            collectionRatio(framingTile), onDismiss = { framingTarget = null }, fillByDefault = false)
    }
}

@Composable
private fun CollectionAnalyzeAction(onAnalyze: () -> Unit) {
    PostAction("star", "Анализ коллекции", onAnalyze)
}

@Composable
private fun CollectionFilterChip(label: String, icon: String, selected: Boolean, action: Modifier) {
    val shape = RoundedCornerShape(12.dp)
    val ink = if (selected) HubPalette.Accent else HubPalette.Ink
    Box(Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).clip(shape).then(action),
        contentAlignment = Alignment.Center) {
        Row(Modifier.background(if (selected) HubPalette.Soft else HubPalette.Surface, shape)
            .border(1.dp, if (selected) HubPalette.Accent else HubPalette.Border, shape)
            .padding(horizontal = 9.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            Glyph(icon, ink, 15.dp, active = selected)
            Text(label, color = ink, fontSize = 13.sp, maxLines = 1)
        }
    }
}
