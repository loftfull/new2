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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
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
    Wall("Мозаика", "grid2"), Cards("Карточки", "stack"), List("Список", "list"),
}

private enum class CollectionSort(val label: String) {
    Recent("Сначала новое"), Oldest("Сначала старое"), Title("По названию"),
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
        val candidates = (galleryAssets(entry, null) + entry.visualAttachments.filter {
            it.text("id") in embedded
        }).distinctBy { it.text("id").ifBlank { it.text("sha256") } }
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
        val sourceVideo = entry.isReel() || youtubeVideoId(entry.url) != null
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
) {
    var view by rememberSaveable { mutableStateOf(CollectionView.Wall) }
    var sort by rememberSaveable { mutableStateOf(CollectionSort.Recent) }
    var showOptions by rememberSaveable { mutableStateOf(false) }
    val scopeEntries = remember(folders, entries, children, collectionsByParent, materialById) {
        if (folders) entries else combinedCollectionEntries(entries, children, collectionsByParent, materialById)
    }
    val ordered = remember(scopeEntries, sort) { when (sort) {
        CollectionSort.Recent -> scopeEntries.sortedByDescending(LibraryEntry::savedAt)
        CollectionSort.Oldest -> scopeEntries.sortedBy(LibraryEntry::savedAt)
        CollectionSort.Title -> {
            val collator = java.text.Collator.getInstance(java.util.Locale.forLanguageTag("ru"))
            scopeEntries.sortedWith { left, right -> collator.compare(left.readerTitle, right.readerTitle) }
        }
    } }
    val wall = view == CollectionView.Wall
    val content by key(ordered, folders, wall, store) {
        produceState<CollectionGalleryContent?>(null) {
            value = withContext(Dispatchers.IO) { collectionGalleryContent(ordered, store, acrossFolders = wall && !folders) }
        }
    }
    val current = content
    val shownMedia = remember(current, filter) { current?.tiles.orEmpty().filter(filter::matches) }
    val shownText = remember(current, filter, folders, shownMedia) {
        when {
            filter == CollectionMediaFilter.Other -> current?.otherMaterials.orEmpty()
            filter == CollectionMediaFilter.Articles -> current?.otherMaterials.orEmpty().filter { it.format == "Статья" }
            (folders || shownMedia.isEmpty()) && filter == CollectionMediaFilter.All -> {
                val mediaEntryIds = shownMedia.mapTo(hashSetOf()) { it.entry.id }
                current?.otherMaterials.orEmpty().filterNot { it.id in mediaEntryIds }
            }
            else -> emptyList()
        }
    }
    val showChildFolders = folders && filter == CollectionMediaFilter.All
    val shownMaterials = remember(ordered, current, filter) { current?.let { collectionMaterials(ordered, it, filter) }.orEmpty() }
    val ids = remember(shownMedia, shownText) {
        (shownMedia.map { it.entry.id } + shownText.map(LibraryEntry::id)).distinct()
    }
    var framingTarget by rememberSaveable { mutableStateOf<MediaTarget?>(null) }
    val framingTile = current?.tiles?.firstOrNull { tile ->
        tile.entry.id == framingTarget?.entryId && tile.asset.text("id") == framingTarget?.attachmentId
    }
    val gridState = key(folders, filter, sort) { rememberLazyStaggeredGridState() }
    val cardsState = key(folders, filter, view, sort) { rememberLazyGridState() }
    val singleColumn = LocalDensity.current.fontScale >= 1.5f
    val empty = when {
        error != null -> error
        filter == CollectionMediaFilter.Photos -> "Здесь пока нет фото"
        filter == CollectionMediaFilter.Videos -> "Здесь пока нет видео"
        filter == CollectionMediaFilter.Other -> "Здесь пока нет других материалов"
        filter == CollectionMediaFilter.Articles -> "Здесь пока нет статей"
        wall && !folders && (scopeEntries.isNotEmpty() || children.isNotEmpty()) -> "Здесь пока нет фото и видео. Текст, статьи и ссылки доступны в разделе «Другие»."
        rule != null -> "Пока нет материалов по этим правилам"
        else -> "В коллекции пока нет материалов"
    }
    Column(Modifier.fillMaxSize().background(HubPalette.Background).testTag("collection-gallery")) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            HubIcon("back", "К коллекциям", onBack)
            Column(Modifier.weight(1f)) {
                Text(name, Modifier.semantics { heading() }, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 2,
                    overflow = TextOverflow.Ellipsis)
                if (scopeEntries.isNotEmpty()) Text(materialCount(scopeEntries.size), color = HubPalette.Muted, fontSize = 12.sp)
            }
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
        if (loading || (current == null && error == null)) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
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
                    Text(empty, Modifier.padding(vertical = 12.dp), color = HubPalette.Muted)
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
            val columns = if (singleColumn || view == CollectionView.List) 1 else 2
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
                    item(span = { GridItemSpan(maxLineSpan) }) { Text(empty, Modifier.padding(vertical = 12.dp), color = HubPalette.Muted) }
                }
                items(shownMaterials, key = { it.id }) { entry ->
                    MaterialTile(entry, store, columns, feedView = view == CollectionView.Cards && columns == 1,
                        compactList = view == CollectionView.List, showTypeLabel = true) { onOpen(entry.id, null, materialIds) }
                }
            }
        }
    }
    if (showOptions) RecoverySheet(onDismiss = { showOptions = false }) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 16.dp)) {
            RecoverySheetHeader("Вид коллекции", "Закрыть вид коллекции", { showOptions = false })
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                CollectionView.entries.forEach { option ->
                    MediaControlIcon(option.icon, option.label, { view = option; showOptions = false },
                        selected = option == view, caption = option.label)
                }
            }
            Text("Сортировка", Modifier.padding(top = 10.dp), fontWeight = FontWeight.SemiBold)
            Column(Modifier.selectableGroup()) {
                CollectionSort.entries.forEach { option ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(option == sort, role = Role.RadioButton) {
                        sort = option
                        showOptions = false
                    }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        RadioButton(option == sort, onClick = null)
                        Text(option.label)
                    }
                }
            }
        }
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
