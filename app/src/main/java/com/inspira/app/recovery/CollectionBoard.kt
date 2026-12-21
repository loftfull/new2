@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.inspira.app.recovery

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.BackHandler
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val CollectionCoverRatio = 1.7f

@Composable internal fun CollectionBoard(
    collections: List<LibraryCollection>, favoriteCount: Int, store: LibraryStore,
    onFavorite: () -> Unit, onOpen: (String) -> Unit, onCreate: () -> Unit, onEdit: (String) -> Unit,
    materialById: Map<String, LibraryEntry> = emptyMap(), childCounts: Map<String, Int> = emptyMap(),
    onSettings: (() -> Unit)? = null,
    onSearch: (() -> Unit)? = null,
    searchableCollections: List<LibraryCollection> = collections,
    recent: List<LibraryCollection> = emptyList(), showingRecent: Boolean = false,
    onRecent: ((Boolean) -> Unit)? = null,
) {
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    var listMode by rememberSaveable { mutableStateOf(false) }
    val boardGrid = rememberLazyGridState()
    val recentGrid = rememberLazyGridState()
    val searchGrid = rememberLazyGridState()
    val byId = remember(searchableCollections) { searchableCollections.associateBy(LibraryCollection::id) }
    val results = remember(collections, searchableCollections, query, searching, byId, showingRecent, recent) {
        if (!searching) if (showingRecent) recent else collections else searchableCollections.filter {
            collectionPath(it, byId).contains(query.trim(), ignoreCase = true)
        }
    }
    fun closeSearch() { searching = false; query = ""; searchGrid.requestScrollToItem(0) }
    BackHandler(searching || showingRecent) { if (searching) closeSearch() else onRecent?.invoke(false) }
    Column(Modifier.fillMaxSize().testTag("collection-board")) {
        HubPageHeader(if (showingRecent && !searching) "Недавние" else "Коллекции", Modifier.padding(horizontal = HubDimensions.PagePadding),
            back = if (showingRecent && !searching) ({ onRecent?.invoke(false) }) else null, backLabel = "Все коллекции") {
            HubIcon(if (searching) "close" else "search", if (searching) "Закрыть поиск коллекций" else "Поиск коллекций",
                { if (searching) closeSearch() else searching = true })
            HubIcon("add", "Создать коллекцию", onCreate)
            if (onSettings != null || onSearch != null) Box {
                HubIcon("more", "Действия с коллекциями", { menu = true })
                DropdownMenu(menu, onDismissRequest = { menu = false }) {
                    onSearch?.let { open -> DropdownMenuItem(text = { Text("Поиск в библиотеке") },
                        onClick = { menu = false; open() }) }
                    onSettings?.let { open -> DropdownMenuItem(text = { Text("Настройки и архивы") },
                        onClick = { menu = false; open() }) }
                }
            }
        }
        if (searching) HubSearchField(query, { query = it.take(120) }, "Поиск коллекций",
            Modifier.padding(horizontal = HubDimensions.PagePadding).fillMaxWidth().testTag("collection-board-query"))
        else if (!showingRecent) {
            FlowRow(Modifier.fillMaxWidth().padding(horizontal = HubDimensions.PagePadding), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                CollectionShortcut("Избранное", "favorite", onFavorite, Modifier.weight(1f), favoriteCount.takeIf { it > 0 })
                onRecent?.let { open -> CollectionShortcut("Недавние", "clock", { open(true) }, Modifier.weight(1f)) }
            }
            Row(Modifier.fillMaxWidth().padding(start = HubDimensions.PagePadding, end = HubDimensions.ItemGap, top = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("Мои коллекции", Modifier.weight(1f), style = HubType.Section)
                HubIcon("grid2", "Сетка коллекций", { listMode = false }, selected = !listMode)
                HubIcon("list", "Список коллекций", { listMode = true }, selected = listMode)
            }
        }
        if (results.isEmpty()) HubScreenState(if (searching) "search" else "folder",
            if (searching) "Коллекции не найдены" else if (showingRecent) "Здесь будут недавно открытые коллекции" else "У вас пока нет коллекций",
            Modifier.padding(horizontal = HubDimensions.PagePadding, vertical = HubDimensions.ItemGap),
            action = "Создать коллекцию".takeUnless { searching || showingRecent }, onAction = onCreate.takeUnless { searching || showingRecent })
        else LazyVerticalGrid(
            if (listMode || LocalDensity.current.fontScale >= 1.5f) GridCells.Fixed(1) else GridCells.Adaptive(138.dp),
            state = when {
                searching -> searchGrid
                showingRecent -> recentGrid
                else -> boardGrid
            },
            contentPadding = PaddingValues(horizontal = HubDimensions.PagePadding, vertical = HubDimensions.ItemGap),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize(),
        ) {
            items(results, key = { it.id }) { item ->
                CollectionTile(item, store, item.visibleMembers.mapNotNull(materialById::get),
                    childCounts[item.id] ?: 0, onOpen, onEdit,
                    path = if ((searching || showingRecent) && item.settings.parentId != null) collectionPath(item, byId).substringBeforeLast(" / ") else null,
                    compact = listMode)
            }
            if (!searching && !showingRecent) item(key = "create-collection", span = { GridItemSpan(maxLineSpan) }) {
                CollectionShortcut("Создать коллекцию", "add", onCreate, Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun CollectionShortcut(label: String, icon: String, action: () -> Unit, modifier: Modifier, count: Int? = null) {
    Row(modifier.heightIn(min = HubDimensions.TouchTarget).clip(RoundedCornerShape(HubDimensions.FieldRadius))
        .background(HubPalette.Surface).clickable(role = Role.Button, onClick = action).padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Glyph(icon, HubPalette.Accent, 19.dp)
        Text(label, Modifier.weight(1f), color = HubPalette.Ink, style = HubType.Body)
        count?.let { Text(it.toString(), style = HubType.Metadata, color = HubPalette.Muted) }
    }
}

@Composable internal fun CollectionTile(
    item: LibraryCollection, store: LibraryStore, entries: List<LibraryEntry>, childCount: Int,
    onOpen: (String) -> Unit, onEdit: (String) -> Unit, path: String? = null, compact: Boolean = false,
) {
    val shape = RoundedCornerShape(HubDimensions.CardRadius)
    if (compact) {
        Row(Modifier.fillMaxWidth().clip(shape).background(HubPalette.Surface)
            .clickable(role = Role.Button) { onOpen(item.id) }.testTag("collection-card-${item.id}").padding(start = 8.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CollectionArtwork(item.name, item.cover, store.collectionCoverFile(item.cover), entries, store,
                Modifier.size(52.dp).clip(RoundedCornerShape(8.dp)))
            Column(Modifier.weight(1f)) {
                Text(item.name, style = HubType.CardTitle, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(materialCount(item.count), "Вложенные: $childCount".takeIf { childCount > 0 },
                    "Умная".takeIf { item.settings.rule != null }, path).joinToString(" · "), style = HubType.Metadata, color = HubPalette.Muted)
            }
            if (item.settings.pinned) Box(Modifier.semantics { contentDescription = "Закреплена" }) { Glyph("pin", HubPalette.Accent, 16.dp) }
            CatalogBareIcon("more", "Действия коллекции ${item.name}", glyphSize = 16.dp) { onEdit(item.id) }
        }
        return
    }
    Box(Modifier.fillMaxWidth().clip(shape).background(HubPalette.Surface).border(1.dp, HubPalette.Border, shape)) {
        Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = { onOpen(item.id) })
            .testTag("collection-card-${item.id}")) {
            Box {
                CollectionArtwork(item.name, item.cover, store.collectionCoverFile(item.cover), entries, store,
                    Modifier.fillMaxWidth().aspectRatio(CollectionCoverRatio))
                val videoCount = remember(entries) { entries.count { it.filterFormat() in setOf("Видео", "Reels") } }
                if (videoCount > 0) Box(Modifier.align(Alignment.BottomEnd).padding(5.dp)
                    .background(HubPalette.Surface.copy(alpha = .94f), RoundedCornerShape(8.dp)).padding(horizontal = 6.dp, vertical = 2.dp)) {
                    Text("$videoCount видео", Modifier.semantics { contentDescription = "Видеоматериалы: $videoCount" },
                        color = HubPalette.Ink, style = HubType.Metadata)
                }
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(item.name, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    fontSize = 15.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, color = HubPalette.Ink)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Glyph(if (item.settings.rule != null) "tune" else "folder", HubPalette.Muted, 15.dp)
                    Text(materialCount(item.count), color = HubPalette.Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (childCount > 0) Text("Вложенные · $childCount", color = HubPalette.Muted, fontSize = 12.sp)
                if (path != null) Text(path, color = HubPalette.Muted, style = HubType.Metadata,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (item.settings.pinned) Box(Modifier.align(Alignment.TopStart).padding(8.dp)
            .size(28.dp).background(HubPalette.Surface.copy(alpha = .94f), RoundedCornerShape(14.dp))
            .semantics { contentDescription = "Закреплена" }, contentAlignment = Alignment.Center) {
            Glyph("pin", HubPalette.Accent, 16.dp)
        }
        Box(Modifier.align(Alignment.TopEnd), contentAlignment = Alignment.CenterEnd) {
            Box(Modifier.padding(end = 1.dp).size(30.dp)
                .background(HubPalette.Surface.copy(alpha = .94f), RoundedCornerShape(15.dp)))
            CatalogBareIcon("more", "Действия коллекции ${item.name}", glyphSize = 16.dp, glyphEndInset = 8.dp) {
                onEdit(item.id)
            }
        }
    }
}

@Composable internal fun CollectionCoverEditor(collection: LibraryCollection, store: LibraryStore, entries: List<LibraryEntry> = emptyList(), onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var preset by rememberSaveable(collection.id) { mutableStateOf(collection.cover.preset.name) }
    var style by rememberSaveable(collection.id) { mutableStateOf(collection.cover.style.name) }
    var keepPhoto by rememberSaveable(collection.id) { mutableStateOf(collection.cover.photoSha.isNotEmpty()) }
    var newPhotoPath by rememberSaveable(collection.id) { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val newPhoto = newPhotoPath?.let(::File)?.takeIf(File::isFile)
    val cover = CollectionCover(CoverPreset.valueOf(preset), CoverStyle.valueOf(style),
        collection.cover.photoSha.takeIf { keepPhoto }.orEmpty())
    fun releasePhoto() {
        newPhoto?.delete()
        newPhotoPath = null
    }
    fun close() {
        if (!busy) { releasePhoto(); onClose() }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            error = null
            try {
                val prepared = withContext(Dispatchers.IO) { prepareCollectionPhoto(context, uri) }
                releasePhoto()
                newPhotoPath = prepared.absolutePath
                keepPhoto = true
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e.message ?: "Не удалось открыть изображение" }
            finally { busy = false }
        }
    }
    RecoverySheet(onDismiss = ::close, busy = busy, containerColor = HubPalette.Background) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            RecoverySheetHeader("Изменить обложку", "Закрыть выбор обложки", ::close, busy)
            CollectionArtwork(collection.name, cover, newPhoto ?: store.collectionCoverFile(cover), entries, store,
                Modifier.widthIn(max = 360.dp).fillMaxWidth().aspectRatio(CollectionCoverRatio).clip(RoundedCornerShape(14.dp)))
            OutlinedButton(enabled = !busy, onClick = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                modifier = Modifier.fillMaxWidth()) { Text("Выбрать фото с телефона") }
            Text("Встроенные обложки", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                items(CoverPreset.entries) { option ->
                    CompactChip(option.label, !keepPhoto && preset == option.name) {
                        if (!busy) { releasePhoto(); keepPhoto = false; preset = option.name }
                    }
                }
            }
            Text("Стиль", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                items(CoverStyle.entries) { option ->
                    CompactChip(option.label, style == option.name) { if (!busy) style = option.name }
                }
            }
            error?.let { Text(it, color = HubPalette.Danger, fontSize = 13.sp) }
            Button(enabled = !busy, onClick = {
                scope.launch {
                    busy = true
                    error = null
                    try {
                        withContext(Dispatchers.IO) { store.setCollectionCover(collection.id, cover, newPhoto) }
                        releasePhoto()
                        onClose()
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { error = e.message ?: "Не удалось сохранить обложку" }
                    finally { busy = false }
                }
            }, modifier = Modifier.fillMaxWidth()) {
                if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary)
                else Text("Сохранить обложку")
            }
        }
    }
}
