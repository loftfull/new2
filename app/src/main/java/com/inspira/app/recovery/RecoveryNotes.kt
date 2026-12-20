@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.inspira.app.recovery

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

@Composable
internal fun RecoveryNotes(entries: List<LibraryEntry>, links: List<LibraryEntry>, store: LibraryStore,
    onSearch: () -> Unit, onOpen: (String, String?) -> Unit) {
    var newNote by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var showingLinks by rememberSaveable { mutableStateOf(false) }
    val notes = remember(entries, links) {
        val linkIds = links.mapTo(hashSetOf(), LibraryEntry::id)
        entries.filter { it.id !in linkIds && (it.savedInNotes || it.note.isNotBlank()) &&
            it.catalogProjectReason() != "Пустая заметка" }
            .sortedByDescending(LibraryEntry::savedAt)
    }
    val sortedLinks = remember(links) { links.sortedByDescending(LibraryEntry::savedAt) }
    val notesScroll = rememberLazyListState()
    val linksScroll = rememberLazyListState()
    Column(Modifier.fillMaxSize().testTag("notes-screen")) {
        HubPageHeader("Заметки", Modifier.padding(horizontal = HubDimensions.PagePadding),
            supporting = materialCount(if (showingLinks) links.size else notes.size)) {
            HubIcon("search", "Поиск в библиотеке", onSearch)
            HubIcon("add", "Новая заметка", { showingLinks = false; newNote = true })
        }
        PrimaryTabRow(selectedTabIndex = if (showingLinks) 1 else 0,
            containerColor = HubPalette.Background, contentColor = HubPalette.Accent) {
            Tab(selected = !showingLinks, onClick = { showingLinks = false }, modifier = Modifier.testTag("notes-text-tab"),
                text = { Text("Заметки", style = HubType.Body) })
            Tab(selected = showingLinks, onClick = { showingLinks = true }, modifier = Modifier.testTag("notes-links-tab"),
                text = { Text("Ссылки", style = HubType.Body) })
        }
        key(showingLinks) {
            LazyColumn(Modifier.weight(1f), state = if (showingLinks) linksScroll else notesScroll,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (showingLinks) {
                    if (sortedLinks.isEmpty()) item {
                        HubScreenState("link", "Пока нет ссылок", detail = "Здесь появятся ссылки MAX и VK без загруженного содержимого.")
                    }
                    items(sortedLinks, key = LibraryEntry::id) { entry ->
                        SavedLinkRow(entry) { onOpen(entry.id, null) }
                    }
                } else {
                    if (notes.isEmpty()) item {
                        HubScreenState("edit", "Пока нет заметок", detail = "Добавьте текст или изображения. Фрагменты из материалов можно сохранить сюда.",
                            action = "Новая заметка", onAction = { newNote = true })
                    }
                    items(notes, key = LibraryEntry::id) { entry ->
                        MaterialTile(entry, store, 1, feedView = entry.savedInNotes && entry.visualAttachments.isNotEmpty(),
                            searchExcerpt = (entry.note.ifBlank { entry.readerBody }).takeIf(String::isNotBlank)
                                ?.let { androidx.compose.ui.text.AnnotatedString(it.take(280)) },
                            onOpenSlide = { attachment -> onOpen(entry.id, attachment) },
                            editLabel = "Редактировать заметку", onEdit = { editingId = entry.id }) {
                            if (entry.noteMaterialIds.isNotEmpty()) editingId = entry.id else onOpen(entry.id, null)
                        }
                    }
                }
            }
        }
    }
    if (newNote) NewNoteSheet(store) { newNote = false }
    notes.firstOrNull { it.id == editingId }?.let { entry ->
        key(entry.id) { NewNoteSheet(store, entry, onOpenMaterial = { id ->
            editingId = null
            onOpen(id, null)
        }) { editingId = null } }
    }
}

@Composable
private fun SavedLinkRow(entry: LibraryEntry, onOpen: () -> Unit) {
    val handler = LocalUriHandler.current
    val isMax = maxMessagePath(entry.url) != null
    val source = entry.catalogSourceName()
    val title = catalogTitle(entry).takeUnless {
        isMax && entry.json.text("recoveryTitleOrigin") !in setOf("user", "import-ai")
    }.orEmpty().ifBlank { if (isMax) "Сообщение в MAX" else source }
    Row(Modifier.fillMaxWidth().catalogGlass(HubDimensions.CardRadius, 1.dp, HubPalette.Surface)
        .clickable(role = Role.Button, onClickLabel = "Открыть материал", onClick = onOpen)
        .testTag("notes-link-${entry.id}").padding(start = 12.dp, end = 4.dp, top = 7.dp, bottom = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        SourceIcon(entry.catalogSourceKey(), Modifier.size(24.dp), originUrl = entry.url)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = HubType.CardTitle, color = HubPalette.Ink, maxLines = 2,
                overflow = TextOverflow.Ellipsis)
            Text(entry.note.ifBlank { entry.url }, style = HubType.Metadata, color = HubPalette.Muted,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        HubIcon("link", if (isMax) "Открыть в MAX" else "Открыть источник",
            { runCatching { handler.openUri(entry.url) }.onFailure { onOpen() } }, color = HubPalette.Accent)
    }
}

@Composable
internal fun NewNoteSheet(store: LibraryStore, entry: LibraryEntry? = null,
    onOpenMaterial: ((String) -> Unit)? = null, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val authored = entry == null || entry.savedInNotes && entry.json.optBoolean("recoverySharedContent")
    val library by store.entries.collectAsState()
    val linkedMaterials = remember(entry, library) {
        val ids = entry?.noteMaterialIds.orEmpty()
        if (ids.isEmpty()) emptyList() else library.filter { it.id in ids }.let { found ->
            val byId = found.associateBy(LibraryEntry::id)
            ids.mapNotNull(byId::get)
        }
    }
    val editsBody = authored || entry?.json?.text("recoveryPartKind") in setOf("Текст", "Скан")
    var title by rememberSaveable { mutableStateOf(entry?.title.orEmpty()) }
    var body by rememberSaveable { mutableStateOf(if (editsBody) entry?.readerBody.orEmpty() else entry?.note.orEmpty()) }
    var files by rememberSaveable { mutableStateOf(ArrayList(entry?.attachments.orEmpty().map(JSONObject::toString))) }
    var busy by remember { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    val draftId = rememberSaveable { UUID.randomUUID().toString() }
    val draftRoot = remember(draftId) { File(context.cacheDir, "note-images-$draftId") }
    val canOpenLinked = !busy && title == entry?.title &&
        body == (if (editsBody) entry?.readerBody.orEmpty() else entry?.note.orEmpty()) &&
        files == entry?.attachments.orEmpty().map(JSONObject::toString)
    fun close() {
        busy = true
        scope.launch {
            withContext(Dispatchers.IO) { draftRoot.deleteRecursively() }
            onClose()
        }
    }
    fun localImage(asset: JSONObject): File? = store.localFile(asset)
        ?: asset.text("sha256").takeIf { it.matches(Regex("[a-f0-9]{64}")) }
            ?.let { draftRoot.resolve(it).takeIf(File::isFile) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { selected ->
        if (selected.isNotEmpty()) {
            if (files.size + selected.size > 40) error = "Можно добавить до 40 изображений"
            else {
                busy = true
                error = null
                scope.launch {
                    try {
                        val imported = withContext(Dispatchers.IO) {
                            check(draftRoot.isDirectory || draftRoot.mkdirs()) { "Не удалось подготовить изображения" }
                            readSharedAttachments(context, store, selected.distinct(),
                                checkActive = { ensureActive() }, imageOnly = true, draftMediaRoot = draftRoot).objects()
                        }
                        val ordered = (files.map(::JSONObject) + imported).distinctBy { it.text("sha256") }
                        files = ArrayList(ordered.map(JSONObject::toString))
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { error = e.message ?: "Не удалось прочитать изображения" }
                    finally { busy = false }
                }
            }
        }
    }
    RecoverySheet(onDismiss = ::close, busy = busy) {
        Column(Modifier.fillMaxWidth().imePadding().padding(horizontal = HubDimensions.PagePadding)) {
            RecoverySheetHeader(if (entry == null) "Новая заметка" else "Редактирование заметки", "Закрыть заметку", ::close, busy)
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap)) {
                OutlinedTextField(title, { title = it.take(140) }, Modifier.fillMaxWidth(), label = { Text("Название") },
                    singleLine = true, enabled = !busy)
                val bodyLimit = if (entry != null && editsBody) 200_000 else 32_000
                OutlinedTextField(body, { body = it.take(bodyLimit) }, Modifier.fillMaxWidth().testTag("notes-body-field"), label = { Text("Текст заметки") },
                    minLines = 3, maxLines = 8, enabled = !busy)
                MaterialNoteActions(body, { body = it.take(bodyLimit) }, enabled = !busy)
                if (onOpenMaterial != null && entry?.noteMaterialIds?.isNotEmpty() == true) {
                    Text("Прикреплённые материалы", style = HubType.CardTitle)
                    for (material in linkedMaterials) {
                        ImportActionRow("link", catalogTitle(material).ifBlank { material.catalogSourceName() },
                            modifier = Modifier.testTag("note-material-${material.id}"), enabled = canOpenLinked) { onOpenMaterial(material.id) }
                    }
                    if (!canOpenLinked && !busy) Text("Сохраните заметку, чтобы открыть прикреплённый материал", style = HubType.Metadata)
                    if (linkedMaterials.size < entry.noteMaterialIds.size) {
                        Text("Некоторые материалы недоступны", style = HubType.Metadata, color = HubPalette.Muted)
                    }
                }
                if (authored) TextButton({
                    runCatching { pick.launch(arrayOf("image/*")) }.onFailure { error = "Не удалось открыть выбор изображений" }
                }, enabled = !busy, modifier = Modifier.heightIn(min = HubDimensions.TouchTarget)) {
                    Text(if (files.isEmpty()) "Добавить изображения" else "Добавить ещё изображения")
                }
                if (authored) files.forEachIndexed { index, payload ->
                    val asset = remember(payload) { JSONObject(payload) }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        LocalPicture(localImage(asset), "", Modifier.size(44.dp), fit = true, target = 96)
                        Text(asset.text("displayName").ifBlank { "Изображение ${index + 1}" },
                            Modifier.weight(1f).padding(horizontal = 8.dp), style = HubType.Body, maxLines = 2,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        HubIcon("up", "Поднять изображение ${index + 1}", {
                            files = ArrayList(files).apply { add(index - 1, removeAt(index)) }
                        }, enabled = !busy && index > 0)
                        HubIcon("close", "Убрать изображение ${index + 1}", {
                            files = ArrayList(files).apply { removeAt(index) }
                        }, enabled = !busy)
                    }
                }
            }
            error?.let { Text(it, color = HubPalette.Danger, style = HubType.Metadata) }
            HubPrimaryButton("Сохранить заметку", enabled = body.isNotBlank() || title.isNotBlank() || files.isNotEmpty(),
                busy = busy, modifier = Modifier.padding(vertical = 8.dp), onClick = {
                    if (!busy) {
                        busy = true
                        error = null
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) {
                                    val assets = files.map(::JSONObject)
                                    check(!authored || assets.all { asset -> localImage(asset)?.let {
                                        it.isFile && it.length() > 0 && (!asset.has("byteSize") || it.length() == asset.optLong("byteSize"))
                                    } == true }) {
                                        "Одно из изображений недоступно. Добавьте его снова"
                                    }
                                    if (authored) assets.forEach { asset ->
                                        val local = checkNotNull(localImage(asset))
                                        if (local.parentFile == draftRoot) installVerifiedMediaDownload(local, store.mediaRoot)
                                    }
                                    val attachments = JSONArray(assets)
                                    if (entry == null) store.saveSharedContent(body.ifBlank { title }, attachments,
                                        importEdits = ImportEdits(title = title), saveInNotes = true)
                                    else store.edit(entry.id, requirePresent = true) { record ->
                                        if (title.isNotBlank() && title.trim() != entry.title) {
                                            record.put("title", title.trim()).put("recoveryTitleOrigin", "user")
                                        }
                                        if (authored) record.put("attachments", attachments)
                                        if (editsBody) {
                                            if (body.trim() != entry.readerBody) record.put("recoveryReadingText", body.trim())
                                                .put(READER_LITERAL_EDIT_KEY, true)
                                        } else record.put("note", body.trim().take(32_000))
                                    }
                                }
                                withContext(Dispatchers.IO) { draftRoot.deleteRecursively() }
                                onClose()
                            } catch (e: CancellationException) { throw e }
                            catch (e: Exception) { error = e.message ?: "Не удалось сохранить заметку" }
                            finally { busy = false }
                        }
                    }
                })
        }
    }
}
