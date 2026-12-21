package com.inspira.app.recovery

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.tween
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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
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
    manualOrder: List<String> = emptyList(),
    onMoveMember: ((String, Int) -> Unit)? = null,
    onRemoveMembers: ((Set<String>) -> Unit)? = null,
) {
    var view by rememberSaveable { mutableStateOf(CollectionView.Wall) }
    var showOptions by rememberSaveable { mutableStateOf(false) }
    var showFilters by rememberSaveable { mutableStateOf(false) }
    var appliedFilters by rememberSaveable { mutableStateOf(MaterialFilters()) }
    var draftFilters by rememberSaveable { mutableStateOf(MaterialFilters()) }
    var manual by rememberSaveable { mutableStateOf(false) }
    var draftManual by rememberSaveable { mutableStateOf(false) }
    var editingOrder by rememberSaveable { mutableStateOf(false) }
    var selecting by rememberSaveable { mutableStateOf(false) }
    var selectedIds by rememberSaveable { mutableStateOf(ArrayList<String>()) }
    var confirmRemove by rememberSaveable { mutableStateOf(false) }
    val directIds = remember(entries) { entries.mapTo(hashSetOf(), LibraryEntry::id) }
    val selectedMembers = remember(selectedIds, directIds) { selectedIds.intersect(directIds) }
    val directOrder = remember(entries, manualOrder) { manualCollectionOrder(entries, manualOrder) }
    fun endSelection() { selecting = false; selectedIds = arrayListOf() }
    fun toggleMember(id: String) {
        if (onRemoveMembers == null || id !in directIds) return
        selecting = true
        selectedIds = ArrayList(if (id in selectedIds) selectedIds - id else selectedIds + id)
    }
    BackHandler(selecting || editingOrder) { if (editingOrder) editingOrder = false else endSelection() }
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
        if (manual && onMoveMember != null) manualCollectionOrder(matching, manualOrder) else filters.ordered(matching)
    }
    val sorted = when {
        filtered && appliedEngine == null -> null
        filterEntries.size < 400 -> remember(filterEntries, filters, sortDate, appliedEngine, manual, manualOrder, onMoveMember != null, calculation = buildResults)
        else -> key(filterEntries, filters, sortDate, appliedEngine, manual, manualOrder, onMoveMember != null) {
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
    var collectionMenu by remember { mutableStateOf(false) }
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
    if (editingOrder && onMoveMember != null) {
        Column(Modifier.fillMaxSize().testTag("collection-manual-order")) {
            HubPageHeader("Ручной порядок", Modifier.padding(horizontal = 6.dp), back = { editingOrder = false },
                supporting = "Материалы этой коллекции")
            androidx.compose.foundation.lazy.LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(directOrder.size, key = { directOrder[it].id }) { index ->
                    val entry = directOrder[index]
                    Row(Modifier.animateItem(placementSpec = tween(SelectionMotionMs)).fillMaxWidth()
                        .clip(RoundedCornerShape(HubDimensions.FieldRadius)).background(HubPalette.Surface),
                        verticalAlignment = Alignment.CenterVertically) {
                        val label = entry.readerTitle.ifBlank { entry.catalogSourceName() }
                        Text(label, Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 8.dp),
                            style = HubType.Body, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        HubIcon("up", "Выше: $label", { onMoveMember(entry.id, -1) }, enabled = index > 0)
                        HubIcon("down", "Ниже: $label", { onMoveMember(entry.id, 1) }, enabled = index < directOrder.lastIndex)
                    }
                }
                if (directOrder.isEmpty()) item { HubScreenState("folder", "В коллекции пока нет материалов") }
            }
        }
        return
    }
    Column(Modifier.fillMaxSize().background(HubPalette.Background).testTag("collection-gallery")) {
        val visibleCount = if (sorted == null || current == null) null else shownMaterials.size
        if (selecting) HubPageHeader("Выбрано: ${selectedMembers.size}", Modifier.padding(horizontal = 6.dp),
            back = ::endSelection, backLabel = "Завершить выбор") {
            HubIcon("check", "Выбрать все показанные", {
                selectedIds = ArrayList(selectedMembers + shownMaterials.mapNotNull { it.id.takeIf(directIds::contains) })
            })
            HubIcon("trash", "Убрать из коллекции", { confirmRemove = true }, enabled = selectedMembers.isNotEmpty())
        } else HubPageHeader(name, Modifier.padding(horizontal = 6.dp), back = onBack, backLabel = "К коллекциям",
            supporting = visibleCount?.takeIf { it > 0 || filtered }?.let(::materialCount)) {
            HubIcon("tune", "Фильтры коллекции", { draftFilters = filters; draftManual = manual; showFilters = true },
                selected = filters.hasOptions, enabled = !loading && current != null && error == null,
                accessibilityState = filters.conditionCount.takeIf { it > 0 }?.let { "Выбрано: $it" },
                badgeCount = filters.conditionCount)
            HubIcon(view.icon, "Вид и сортировка коллекции", { showOptions = true }, accessibilityState = view.label)
            Box {
                HubIcon("more", "Действия в коллекции", { collectionMenu = true })
                DropdownMenu(collectionMenu, onDismissRequest = { collectionMenu = false }) {
                    if (onRemoveMembers != null && directIds.isNotEmpty()) DropdownMenuItem(text = { Text("Выбрать материалы") }, onClick = {
                        collectionMenu = false
                        selecting = true
                    })
                    if (onMoveMember != null && directIds.isNotEmpty()) DropdownMenuItem(text = { Text("Изменить ручной порядок") }, onClick = {
                        collectionMenu = false
                        manual = true
                        view = CollectionView.List
                        editingOrder = true
                    })
                    DropdownMenuItem(text = { Text("Создать вложенную коллекцию") }, onClick = {
                        collectionMenu = false
                        onCreateChild()
                    })
                    if (onAnalyze != null && scopeEntries.isNotEmpty()) DropdownMenuItem(text = { Text("Анализ коллекции") }, onClick = {
                        collectionMenu = false
                        onAnalyze()
                    })
                    if (onWatchVideos != null && playableVideos.isNotEmpty()) DropdownMenuItem(text = { Text("Видео на весь экран") }, onClick = {
                        collectionMenu = false
                        val first = playableVideos.first()
                        onWatchVideos(first.entry.id, first.asset.text("id"), playableVideos.map { it.entry.id })
                    })
                }
            }
        }
        if (!selecting) LazyRow(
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
        } else if (selecting) {
            val visible = shownMaterials.filter { it.id in directIds }
            androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (visible.isEmpty()) item { HubScreenState("folder", "Нет материалов этой коллекции в текущем виде") }
                items(visible.size, key = { visible[it].id }) { index ->
                    val entry = visible[index]
                    HubSelectionRow(entry.readerTitle.ifBlank { entry.catalogSourceName() }, entry.id in selectedMembers, { toggleMember(entry.id) },
                        Modifier.testTag("collection-select-${entry.id}"), multiple = true)
                }
            }
        } else if (wall) LazyVerticalStaggeredGrid(
            columns = StaggeredGridCells.Fixed(if (singleColumn) 1 else 2),
            state = gridState,
            modifier = Modifier.fillMaxSize().testTag("collection-wall"),
            contentPadding = PaddingValues(start = 12.dp, top = 4.dp, end = 12.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalItemSpacing = 8.dp,
        ) {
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
                var mediaMenu by remember { mutableStateOf(false) }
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
                        onLongClickLabel = if (onRemoveMembers != null && entry.id in directIds) "Выбрать материал" else "Настроить кадр",
                        onLongClick = if (onRemoveMembers != null && entry.id in directIds) ({ toggleMember(entry.id) }) else attachment?.takeUnless { tile.video }?.let {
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
                        if (onRemoveMembers != null && entry.id in directIds && !tile.video && attachment != null) {
                            Box(Modifier.align(Alignment.TopEnd)) {
                                CatalogBareIcon("more", "Действия с изображением", glyphSize = 16.dp) { mediaMenu = true }
                                DropdownMenu(mediaMenu, onDismissRequest = { mediaMenu = false }) {
                                    DropdownMenuItem(text = { Text("Настроить кадр") }, onClick = {
                                        mediaMenu = false
                                        framingTarget = MediaTarget(entry.id, attachment)
                                    })
                                }
                            }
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
                    showTypeLabel = wideText, onSelectMaterial = if (onRemoveMembers != null && entry.id in directIds) ({ toggleMember(entry.id) }) else null) {
                    onOpen(entry.id, null, ids)
                }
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
                        compactList = view == CollectionView.List, showTypeLabel = true,
                        onSelectMaterial = if (onRemoveMembers != null && entry.id in directIds) ({ toggleMember(entry.id) }) else null) {
                        onOpen(entry.id, null, materialIds)
                    }
                }
            }
        }
    }
    if (showOptions) {
        var sorting by rememberSaveable { mutableStateOf(false) }
        KnowledgeBottomSheet({ showOptions = false }, busy = false, page = sorting) {
            RecoverySheetHeader("Вид коллекции", "Закрыть вид коллекции", { showOptions = false })
            Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                CollectionFilterChip("Вид", "grid2", !sorting, Modifier.weight(1f).selectable(!sorting, role = Role.Tab) { sorting = false })
                CollectionFilterChip("Порядок", "list", sorting, Modifier.weight(1f).selectable(sorting, role = Role.Tab) { sorting = true })
            }
            val scroll = key(sorting) { rememberScrollState() }
            Column(Modifier.weight(1f, fill = false).captureFade(sorting).verticalScroll(scroll).navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (!sorting) CollectionView.entries.forEach { option ->
                        HubSelectionRow(option.label, option == view, onClick = {
                            view = option
                            if (option == CollectionView.Wall) manual = false
                            showOptions = false
                        },
                            leading = { Glyph(option.icon, HubPalette.Accent, 20.dp) })
                    }
                    else filterSortOptions.forEach { option ->
                        HubSelectionRow(option, !manual && option == filters.sort,
                            onClick = { manual = false; appliedFilters = filters.copy(sort = option); showOptions = false })
                    }
                    if (sorting && onMoveMember != null) HubSelectionRow("Ручной порядок", manual,
                        supporting = "Доступен в списке или карточках", onClick = {
                            manual = true
                            if (view == CollectionView.Wall) view = CollectionView.List
                            showOptions = false
                        })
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
            onApply = { if (evaluation != null) { manual = draftManual; appliedFilters = draft; showFilters = false } },
            onClose = { showFilters = false },
            scopeLabel = "$name · $scope$quickFilter", today = filterDate.today, manualOrderActive = draftManual,
            onChangeSort = { sort -> draftManual = false; draftFilters = draftFilters.copy(sort = sort) },
            onResetFilters = { draftManual = false; draftFilters = MaterialFilters() })
    }
    if (framingTile != null) {
        ImageFramingSheet(framingTile.entry, framingTile.asset, framingTile.file, store,
            collectionRatio(framingTile), onDismiss = { framingTarget = null }, fillByDefault = false)
    }
    if (confirmRemove && onRemoveMembers != null) AlertDialog(onDismissRequest = { confirmRemove = false },
        title = { Text("Убрать из коллекции?") },
        text = { Text("Выбрано: ${selectedMembers.size}. Материалы сохранятся в профиле и останутся доступны через поиск и связанные заметки.") },
        dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("Отмена") } },
        confirmButton = { TextButton(onClick = {
            onRemoveMembers(selectedMembers)
            confirmRemove = false
            endSelection()
        }, enabled = selectedMembers.isNotEmpty()) { Text("Убрать") } })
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
