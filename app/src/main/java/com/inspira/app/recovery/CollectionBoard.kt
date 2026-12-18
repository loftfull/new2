@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.inspira.app.recovery

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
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

@Composable internal fun CollectionBoard(
    collections: List<LibraryCollection>, favoriteCount: Int, store: LibraryStore,
    onFavorite: () -> Unit, onOpen: (String) -> Unit, onCreate: () -> Unit, onEdit: (String) -> Unit,
    materialById: Map<String, LibraryEntry> = emptyMap(), childCounts: Map<String, Int> = emptyMap(),
    onSettings: (() -> Unit)? = null,
    onSearch: (() -> Unit)? = null,
) {
    Column(Modifier.fillMaxSize().testTag("collection-board")) {
        HubPageHeader("Мои коллекции", Modifier.padding(start = HubDimensions.PagePadding, end = 12.dp),
            leading = onSettings?.let { open -> { HubIcon("menu", "Настройки и архивы", open) } }) {
            onSearch?.let { HubIcon("search", "Поиск в библиотеке", it) }
            if (LocalDensity.current.fontScale >= 1.5f) HubIcon("add", "Создать коллекцию", onCreate)
            else FilledTonalButton(onClick = onCreate, modifier = Modifier.heightIn(min = 48.dp)
                .semantics { contentDescription = "Создать коллекцию" }, contentPadding = PaddingValues(horizontal = 12.dp)) {
                Glyph("add", MaterialTheme.colorScheme.onSecondaryContainer, 18.dp)
                Spacer(Modifier.width(5.dp))
                Text("Создать")
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = onFavorite)
            .padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Glyph("favorite", HubPalette.Accent, 18.dp)
            Text("Избранное", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
            Text(materialCount(favoriteCount), color = HubPalette.Muted, fontSize = 12.sp)
        }
        if (collections.isEmpty()) HubScreenState("folder", "У вас пока нет коллекций",
            Modifier.padding(horizontal = HubDimensions.PagePadding, vertical = HubDimensions.ItemGap),
            detail = "Создайте коллекцию, чтобы собрать связанные материалы.")
        else LazyVerticalGrid(
            if (LocalDensity.current.fontScale >= 1.5f) GridCells.Fixed(1) else GridCells.Adaptive(152.dp),
            contentPadding = PaddingValues(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize(),
        ) {
            items(collections, key = { it.id }) { item ->
                CollectionTile(item, store, item.visibleMembers.mapNotNull(materialById::get),
                    childCounts[item.id] ?: 0, onOpen, onEdit)
            }
        }
    }
}

@Composable internal fun CollectionTile(
    item: LibraryCollection, store: LibraryStore, entries: List<LibraryEntry>, childCount: Int,
    onOpen: (String) -> Unit, onEdit: (String) -> Unit,
) {
    val shape = RoundedCornerShape(18.dp)
    Box(Modifier.fillMaxWidth().clip(shape).background(HubPalette.Surface).border(1.dp, HubPalette.Border, shape)) {
        Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = { onOpen(item.id) })
            .testTag("collection-card-${item.id}")) {
            CollectionArtwork(item.name, item.cover, store.collectionCoverFile(item.cover), entries, store,
                Modifier.fillMaxWidth().aspectRatio(1.55f))
            Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(item.name, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    fontSize = 15.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, color = HubPalette.Ink)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Glyph(if (item.settings.rule != null) "tune" else "folder", HubPalette.Muted, 15.dp)
                    Text(materialCount(item.count), color = HubPalette.Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (childCount > 0) Text("Вложенные · $childCount", color = HubPalette.Muted, fontSize = 12.sp)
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
                Modifier.widthIn(max = 360.dp).fillMaxWidth().aspectRatio(1.55f).clip(RoundedCornerShape(14.dp)))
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
