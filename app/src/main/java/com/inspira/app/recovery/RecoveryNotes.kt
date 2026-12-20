@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.inspira.app.recovery

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items as rowItems
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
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

@Composable
internal fun RecoveryNotes(entries: List<LibraryEntry>, links: List<LibraryEntry>, store: LibraryStore,
    onSearch: () -> Unit, onOpen: (String, String?) -> Unit, resetSelection: Int = 0) {
    var newNote by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var view by rememberSaveable { mutableStateOf(NoteView.All) }
    var folder by rememberSaveable { mutableStateOf<String?>(null) }
    var noteSearch by rememberSaveable { mutableStateOf(false) }
    var noteQuery by rememberSaveable { mutableStateOf("") }
    var appliedReset by rememberSaveable { mutableStateOf(resetSelection) }
    LaunchedEffect(resetSelection) {
        if (appliedReset != resetSelection) {
            view = NoteView.All
            folder = null
            noteSearch = false
            noteQuery = ""
            appliedReset = resetSelection
        }
    }
    var menu by remember { mutableStateOf(false) }
    var mode by rememberSaveable { mutableStateOf<FolderDialog?>(null) }
    var folderInput by rememberSaveable { mutableStateOf("") }
    var failure by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val storedFolders by store.noteFolders.collectAsState()
    val byId = remember(entries) { entries.associateBy(LibraryEntry::id) }
    val notes = remember(entries, links) {
        val linkIds = links.mapTo(hashSetOf(), LibraryEntry::id)
        entries.filter { it.id !in linkIds && (it.savedInNotes || it.note.isNotBlank()) &&
            it.catalogProjectReason() != "Пустая заметка" }
            .sortedWith(compareByDescending<LibraryEntry> { it.noteModified }.thenBy { it.id })
    }
    val folders = remember(storedFolders, notes) {
        (storedFolders + notes.map(LibraryEntry::noteFolder)).filter(String::isNotBlank).distinctBy(::noteFolderKey)
            .sortedBy(::noteFolderKey)
    }
    val displayed = remember(notes, links, view, folder, byId, noteQuery) {
        if (view == NoteView.Links) links.filter { matchesNoteSearch(it, noteQuery, byId) }.sortedByDescending(LibraryEntry::savedAt)
        else notes.filter { note ->
            (folder == null || noteFolderKey(note.noteFolder) == noteFolderKey(folder.orEmpty())) &&
                matchesNoteView(note, view, byId) && matchesNoteSearch(note, noteQuery, byId)
        }
    }
    val pinned = remember(displayed, view) { displayed.filter { it.notePinned && view != NoteView.Links } }
    BackHandler((folder != null || noteSearch) && editingId == null && !newNote && mode == null) {
        if (noteSearch) { noteSearch = false; noteQuery = "" } else folder = null
    }
    fun editFolder(next: FolderDialog) {
        folderInput = if (next == FolderDialog.Rename) folder.orEmpty() else ""
        menu = false
        mode = next
    }
    Column(Modifier.fillMaxSize().testTag("notes-screen")) {
        HubPageHeader(folder ?: "Заметки", Modifier.padding(horizontal = HubDimensions.PagePadding),
            leading = if (folder != null) ({ HubIcon("back", "Все заметки", { folder = null }) }) else null) {
            HubIcon(if (noteSearch) "close" else "search", if (noteSearch) "Закрыть поиск заметок" else "Поиск в заметках", {
                noteSearch = !noteSearch
                if (!noteSearch) noteQuery = ""
            })
            HubIcon("add", "Новая заметка", { if (view == NoteView.Links) view = NoteView.All; newNote = true })
            Box {
                HubIcon("more", "Действия с заметками", { menu = true })
                DropdownMenu(menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Поиск в библиотеке") }, onClick = { menu = false; onSearch() })
                    DropdownMenuItem(text = { Text("Новая папка") }, onClick = { editFolder(FolderDialog.Create) })
                    if (folder != null) {
                        DropdownMenuItem(text = { Text("Переименовать папку") }, onClick = { editFolder(FolderDialog.Rename) })
                        DropdownMenuItem(text = { Text("Удалить папку") }, onClick = { editFolder(FolderDialog.Remove) })
                    }
                }
            }
        }
        if (noteSearch) HubSearchField(noteQuery, { noteQuery = it.take(120) }, "Найти заметку",
            Modifier.padding(horizontal = 12.dp).testTag("notes-query"))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp).testTag("notes-categories"),
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (option in NoteView.entries) {
                val tag = when (option) {
                    NoteView.All -> "notes-text-tab"
                    NoteView.Links -> "notes-links-tab"
                    else -> "notes-category-${option.name}"
                }
                CompactChip(option.label, option == view, option.glyph, modifier = Modifier.testTag(tag)) {
                    view = option
                    if (option == NoteView.Links) folder = null
                }
            }
        }
        key(view, folder) {
            LazyColumn(Modifier.weight(1f), state = rememberLazyListState(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!noteSearch && view == NoteView.All && folder == null && folders.isNotEmpty()) item("folders") {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Папки", style = HubType.Section)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            rowItems(folders, key = ::noteFolderKey) { name ->
                                CompactChip(name, icon = "folder", modifier = Modifier.testTag("note-folder-${noteFolderKey(name)}")) {
                                    folder = name
                                }
                            }
                        }
                    }
                }
                if (displayed.isEmpty()) item("empty") {
                    if (noteQuery.isNotBlank()) HubScreenState("search", "Заметки не найдены")
                    else if (view == NoteView.Links) HubScreenState("link", "Пока нет ссылок",
                        detail = "Здесь появятся ссылки MAX и VK без загруженного содержимого.")
                    else if (view == NoteView.All) HubScreenState("edit", "Пока нет заметок",
                        action = "Создать заметку", onAction = { newNote = true })
                    else HubScreenState(view.glyph, "В этой категории пока нет записей")
                }
                if (view == NoteView.Links) {
                    items(displayed, key = LibraryEntry::id) { entry -> SavedLinkRow(entry) { onOpen(entry.id, null) } }
                } else {
                    if (pinned.isNotEmpty()) item("pinned") { Text("Закреплённые", style = HubType.Section) }
                    val unpinned = displayed.filterNot { it.notePinned }
                    items(pinned, key = LibraryEntry::id) { entry ->
                        NoteWorkspaceRow(entry, byId, store, { editingId = entry.id }, onOpen) { failure = it }
                    }
                    if (unpinned.isNotEmpty() && pinned.isNotEmpty()) item("recent") {
                        Text("Последние записи", style = HubType.Section)
                    }
                    items(unpinned, key = LibraryEntry::id) { entry ->
                        NoteWorkspaceRow(entry, byId, store, { editingId = entry.id }, onOpen) { failure = it }
                    }
                }
            }
        }
    }
    if (newNote) NewNoteSheet(store, initialFolder = folder.orEmpty(), onOpenMaterial = { onOpen(it, null) }) { newNote = false }
    notes.firstOrNull { it.id == editingId }?.let { entry ->
        key(entry.id) { NewNoteSheet(store, entry, onOpenMaterial = { id ->
            editingId = null
            onOpen(id, null)
        }) { editingId = null } }
    }
    mode?.let { action ->
        AlertDialog(onDismissRequest = { mode = null },
            title = { Text(action.label) },
            text = {
                if (action == FolderDialog.Remove) Text("Записи из «$folder» останутся в разделе «Все».")
                else OutlinedTextField(folderInput, { folderInput = it.take(80) }, label = { Text("Название папки") }, singleLine = true)
            },
            confirmButton = {
                TextButton(enabled = action == FolderDialog.Remove || cleanNoteFolder(folderInput).isNotEmpty(), onClick = {
                    val current = folder
                    val name = cleanNoteFolder(folderInput)
                    mode = null
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                if (action == FolderDialog.Create) store.createNoteFolder(name)
                                else if (current != null) store.changeNoteFolder(current, name.takeIf { action == FolderDialog.Rename })
                            }
                            view = NoteView.All
                            folder = name.takeUnless { action == FolderDialog.Remove }
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { failure = e.message ?: "Не удалось сохранить папку" }
                    }
                }) { Text(if (action == FolderDialog.Remove) "Удалить папку" else "Сохранить") }
            },
            dismissButton = { TextButton(onClick = { mode = null }) { Text("Отмена") } })
    }
    failure?.let { message ->
        AlertDialog(onDismissRequest = { failure = null }, text = { Text(message) },
            confirmButton = { TextButton(onClick = { failure = null }) { Text("Закрыть") } })
    }
}

private enum class FolderDialog(val label: String) {
    Create("Новая папка"), Rename("Переименовать папку"), Remove("Удалить папку"),
}

@Composable
private fun NoteWorkspaceRow(entry: LibraryEntry, byId: Map<String, LibraryEntry>, store: LibraryStore,
    onEdit: () -> Unit, onOpen: (String, String?) -> Unit, onError: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    val linked = entry.noteMaterialIds.mapNotNull(byId::get)
    val cover = entry.visualAttachments.firstOrNull { it.text("mimeType").startsWith("image/") }
        ?: linked.firstNotNullOfOrNull { material ->
            material.visualAttachments.firstOrNull { it.text("mimeType").startsWith("image/") }
        }
    val title = catalogTitle(entry).ifBlank { entry.title.ifBlank { "Заметка" } }
    val snippet = entry.note.ifBlank { entry.readerBody }.take(300).takeUnless { it.trim() == title }.orEmpty()
    val count = entry.attachments.size + entry.noteMaterialIds.size
    val metadata = listOfNotNull(entry.noteFolder.takeIf(String::isNotBlank), count.takeIf { it > 0 }?.let { "Вложения: $it" },
        entry.noteModified.takeIf { it > 0 }?.let {
            java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
                .format(java.time.format.DateTimeFormatter.ofPattern("d MMM", java.util.Locale.forLanguageTag("ru")))
        }).joinToString(" · ")
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(HubDimensions.CardRadius)).background(HubPalette.Surface)
        .clickable(role = Role.Button) { if (entry.authoredNote || entry.noteMaterialIds.isNotEmpty()) onEdit() else onOpen(entry.id, null) }
        .testTag("material-${entry.id}").padding(start = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (cover != null) LocalPicture(store.localFile(cover), "", Modifier.size(52.dp)
            .clip(RoundedCornerShape(8.dp)), target = 120)
        else Glyph(if (matchesNoteView(entry, NoteView.Documents, byId)) "document" else "edit", HubPalette.Accent, 24.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = HubType.CardTitle, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (snippet.isNotBlank()) Text(snippet, style = HubType.Body, color = HubPalette.Muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (metadata.isNotBlank()) Text(metadata, style = HubType.Metadata, color = HubPalette.Muted)
        }
        if (entry.notePinned) Glyph("pin", HubPalette.Accent, 16.dp)
        Box {
            HubIcon("more", "Действия с записью «$title»", { menu = true }, modifier = Modifier.testTag("material-edit-${entry.id}"))
            DropdownMenu(menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("Редактировать заметку") }, onClick = { menu = false; onEdit() })
                if (entry.authoredNote) DropdownMenuItem(text = { Text("Открыть материал") },
                    onClick = { menu = false; onOpen(entry.id, null) })
                DropdownMenuItem(text = { Text(if (entry.notePinned) "Открепить" else "Закрепить") }, onClick = {
                    menu = false
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { store.edit(entry.id, true) { record ->
                                if (record.optBoolean(NotePinnedKey)) record.remove(NotePinnedKey) else record.put(NotePinnedKey, true)
                            } }
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { onError(e.message ?: "Не удалось обновить заметку") }
                    }
                })
            }
        }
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
internal fun NewNoteSheet(store: LibraryStore, entry: LibraryEntry? = null, initialFolder: String = "",
    onOpenMaterial: ((String) -> Unit)? = null, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val authored = entry == null || entry.authoredNote
    val library by store.entries.collectAsState()
    val knownFolders by store.noteFolders.collectAsState()
    val editsBody = authored || entry?.json?.text("recoveryPartKind") in setOf("Текст", "Скан")
    val bodyLimit = if (entry != null && editsBody) 200_000 else 32_000
    val storage = remember(store, entry?.id) { NoteDraftStorage(context.applicationContext, store.projectId, entry?.id) }
    var title by rememberSaveable { mutableStateOf(entry?.title.orEmpty()) }
    var bodyValue by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(if (editsBody) entry?.readerBody.orEmpty() else entry?.note.orEmpty()))
    }
    val body = bodyValue.text
    var folder by rememberSaveable { mutableStateOf(entry?.noteFolder ?: initialFolder) }
    var pinned by rememberSaveable { mutableStateOf(entry?.notePinned ?: false) }
    val startingKind = entry?.json?.text(NoteKindKey)
    var kind by rememberSaveable { mutableStateOf(startingKind) }
    var markdown by rememberSaveable { mutableStateOf(entry?.json?.optBoolean(NoteMarkdownKey) ?: false) }
    var files by rememberSaveable { mutableStateOf(ArrayList(entry?.attachments.orEmpty().map(JSONObject::toString))) }
    var materialIds by rememberSaveable { mutableStateOf(ArrayList(entry?.noteMaterialIds.orEmpty())) }
    var busy by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(!authored) }
    var baseMaterialIds by remember { mutableStateOf(entry?.noteMaterialIds.orEmpty()) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var chooser by rememberSaveable { mutableStateOf(false) }
    var search by rememberSaveable { mutableStateOf("") }
    var properties by rememberSaveable { mutableStateOf(false) }
    var preview by rememberSaveable { mutableStateOf(false) }
    val draftRoot = storage.mediaRoot
    val initial = remember(entry?.id, initialFolder) {
        NoteEditorDraft(entry?.title.orEmpty(), if (editsBody) entry?.readerBody.orEmpty() else entry?.note.orEmpty(),
            entry?.noteFolder ?: initialFolder, entry?.notePinned ?: false, startingKind,
            entry?.json?.optBoolean(NoteMarkdownKey) ?: false,
            entry?.attachments.orEmpty().map(JSONObject::toString), entry?.noteMaterialIds.orEmpty())
    }
    val draft = NoteEditorDraft(title, body, folder, pinned, kind, markdown, files.toList(), materialIds.toList(), baseMaterialIds, initial.folder, initial.pinned)
    val linkedMaterials = remember(library, materialIds) {
        val byId = library.associateBy(LibraryEntry::id)
        materialIds.mapNotNull(byId::get)
    }
    LaunchedEffect(storage) {
        if (authored) {
            withContext(Dispatchers.IO) { storage.read() }?.let { restored ->
                title = restored.title
                bodyValue = TextFieldValue(restored.body)
                folder = if (restored.folder == restored.baseFolder) initial.folder else restored.folder
                pinned = if (restored.pinned == restored.basePinned) initial.pinned else restored.pinned
                kind = restored.kind
                markdown = restored.markdown
                files = ArrayList(restored.attachments)
                materialIds = ArrayList(restored.materialsAgainst(initial.materialIds))
                baseMaterialIds = initial.materialIds
            }
            ready = true
        }
    }
    LaunchedEffect(draft, ready, busy) {
        if (authored && ready && !busy) {
            try {
                withContext(Dispatchers.IO) {
                    if (draft == initial) storage.clearMetadata() else storage.write(draft)
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = "Не удалось обновить черновик" }
        }
    }
    fun close() {
        if (busy || !ready) return
        if (chooser) { chooser = false; return }
        busy = true
        scope.launch {
            try {
                if (authored) withContext(Dispatchers.IO) {
                    if (draft == initial) storage.complete() else storage.write(draft)
                }
                onClose()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = "Не удалось сохранить черновик" }
            finally { busy = false }
        }
    }
    fun changeBody(next: String) {
        val bounded = next.take(bodyLimit)
        bodyValue = TextFieldValue(bounded, TextRange(bounded.length))
    }
    val exportText = remember(title, body) { listOf(title.takeIf(String::isNotBlank)?.let { "# $it" }, body)
        .filterNotNull().filter(String::isNotBlank).joinToString("\n\n") }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { uri ->
        if (uri != null) scope.launch {
            busy = true
            try {
                withContext(Dispatchers.IO) {
                    val stream = checkNotNull(context.contentResolver.openOutputStream(uri, "wt"))
                    stream.bufferedWriter(Charsets.UTF_8).use { it.write(exportText) }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = "Не удалось экспортировать текст" }
            finally { busy = false }
        }
    }
    fun localImage(asset: JSONObject): File? = store.localFile(asset)
        ?: asset.text("sha256").takeIf { it.matches(Regex("[a-f0-9]{64}")) }
            ?.let { draftRoot.resolve(it).takeIf(File::isFile) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { selected ->
        if (selected.isNotEmpty()) {
            if (files.size + selected.size > 40) error = "Можно прикрепить до 40 файлов"
            else {
                busy = true
                error = null
                scope.launch {
                    try {
                        val imported = withContext(Dispatchers.IO) {
                            check(draftRoot.isDirectory || draftRoot.mkdirs()) { "Не удалось подготовить файлы" }
                            readSharedAttachments(context, store, selected.distinct(),
                                checkActive = { ensureActive() }, draftMediaRoot = draftRoot).objects()
                        }
                        val ordered = (files.map(::JSONObject) + imported).distinctBy { it.text("sha256") }
                        files = ArrayList(ordered.map(JSONObject::toString))
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { error = e.message ?: "Не удалось прочитать файлы" }
                    finally { busy = false }
                }
            }
        }
    }
    RecoverySheet(onDismiss = ::close, busy = busy, nestedPage = chooser) {
        Column(Modifier.fillMaxWidth().imePadding().padding(horizontal = HubDimensions.PagePadding)) {
            RecoverySheetHeader(if (chooser) "Прикрепить материал" else if (entry == null) "Новая заметка" else "Редактирование заметки",
                if (chooser) "Назад к заметке" else "Закрыть заметку", ::close, busy || !ready)
            if (!ready) {
                Text("Открываем черновик", Modifier.padding(vertical = 12.dp), style = HubType.Metadata)
                return@Column
            }
            if (chooser) {
                HubSearchField(search, { search = it.take(120) }, "Поиск материалов")
                val options = remember(library, search) { library.asSequence()
                    .filter { !it.savedInNotes && !it.collectionOnly && it.catalogProjectReason() == null }
                    .filter { search.isBlank() || it.title.contains(search.trim(), true) || it.url.contains(search.trim(), true) }
                    .toList() }
                LazyColumn(Modifier.weight(1f, fill = false).heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (options.isEmpty()) item { Text("Материалы не найдены", Modifier.padding(8.dp), style = HubType.Body) }
                    items(options, key = LibraryEntry::id) { material ->
                        HubSelectionRow(material.title.ifBlank { material.catalogSourceName() }, material.id in materialIds,
                            multiple = true, onClick = {
                                when {
                                    material.id in materialIds -> materialIds = ArrayList(materialIds - material.id)
                                    materialIds.size < MaxNoteLinks -> materialIds = ArrayList(materialIds + material.id)
                                    else -> error = "В редакторе можно прикрепить до $MaxNoteLinks материалов"
                                }
                            })
                    }
                }
                error?.let { Text(it, color = HubPalette.Danger, style = HubType.Metadata) }
                HubPrimaryButton("Готово", { chooser = false; error = null }, Modifier.padding(vertical = 8.dp))
                return@Column
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap)) {
                OutlinedTextField(title, { title = it.take(140) }, Modifier.fillMaxWidth(), label = { Text("Название") },
                    singleLine = true, enabled = !busy)
                if (preview && markdown) NoteMarkdownPreview(body, enabled = !busy, onChange = ::changeBody)
                else OutlinedTextField(bodyValue, { next ->
                    if (next.text.length <= bodyLimit) bodyValue = next
                }, Modifier.fillMaxWidth().testTag("notes-body-field"), label = { Text("Текст заметки") },
                    minLines = 3, maxLines = 8, enabled = !busy)
                if (authored && markdown && !preview) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for ((label, prefix) in listOf("Заголовок" to "## ", "Список" to "- ", "Чек-лист" to "- [ ] ")) {
                        TextButton(enabled = !busy, onClick = {
                            val (next, offset) = insertNotePrefix(body, bodyValue.selection.start, prefix)
                            if (next.length <= bodyLimit) bodyValue = TextFieldValue(next, TextRange(offset))
                        }, modifier = Modifier.heightIn(min = HubDimensions.TouchTarget)) { Text(label) }
                    }
                }
                MaterialNoteActions(body, ::changeBody, enabled = !busy)
                if (authored) {
                    TextButton(onClick = { properties = !properties }, enabled = !busy) { Text("Папка и оформление") }
                    if (properties) {
                        OutlinedTextField(folder, { folder = it.take(80) }, Modifier.fillMaxWidth().testTag("note-folder-field"),
                            label = { Text("Папка") }, singleLine = true, enabled = !busy)
                        if (knownFolders.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            rowItems(knownFolders, key = ::noteFolderKey) { name ->
                                CompactChip(name, noteFolderKey(name) == noteFolderKey(folder)) { folder = name }
                            }
                        }
                        HubSelectionRow("Закрепить запись", pinned, { pinned = !pinned }, multiple = true, enabled = !busy)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(enabled = !busy, onClick = { markdown = !markdown; preview = false }) {
                                Text(if (markdown) "Обычный текст" else "Форматировать")
                            }
                            if (markdown) TextButton(enabled = !busy, onClick = { preview = !preview }) {
                                Text(if (preview) "Редактировать текст" else "Предпросмотр")
                            }
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            rowItems(listOf(NoteView.Documents, NoteView.Scans, NoteView.Instructions)) { option ->
                                CompactChip(option.label, kind == option.name, option.glyph) {
                                    kind = option.name.takeUnless { it == kind }
                                }
                            }
                        }
                    }
                    if (exportText.isNotBlank()) TextButton(enabled = !busy, onClick = {
                        runCatching { export.launch("knowledge-hub-note.md") }.onFailure { error = "Не удалось открыть экспорт" }
                    }) { Text("Экспорт текста") }
                    TextButton(enabled = !busy, onClick = {
                        search = ""
                        chooser = true
                    }) { Text("Прикрепить материал библиотеки") }
                }
                if (materialIds.isNotEmpty()) {
                    Text("Прикреплённые материалы", style = HubType.CardTitle)
                    for (material in linkedMaterials) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.weight(1f)) {
                                ImportActionRow("link", catalogTitle(material).ifBlank { material.catalogSourceName() },
                                    modifier = Modifier.testTag("note-material-${material.id}"),
                                    enabled = !busy && onOpenMaterial != null) {
                                    if (draft == initial) onOpenMaterial?.invoke(material.id)
                                    else error = "Сохраните заметку, чтобы открыть материал"
                                }
                            }
                            if (authored) HubIcon("close", "Отвязать ${material.title}", {
                                materialIds = ArrayList(materialIds - material.id)
                            }, enabled = !busy)
                        }
                    }
                    if (linkedMaterials.size < materialIds.size) Text("Некоторые материалы недоступны", style = HubType.Metadata)
                }
                if (authored) TextButton({
                    runCatching { pick.launch(arrayOf("image/*", "video/*", "application/pdf")) }
                        .onFailure { error = "Не удалось открыть выбор файлов" }
                }, enabled = !busy, modifier = Modifier.heightIn(min = HubDimensions.TouchTarget)) { Text("Добавить файлы") }
                if (authored) files.forEachIndexed { index, payload ->
                    val asset = remember(payload) { JSONObject(payload) }
                    val mime = asset.text("mimeType")
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        if (mime.startsWith("image/")) LocalPicture(localImage(asset), "", Modifier.size(44.dp), fit = true, target = 96)
                        else Glyph(if (mime.startsWith("video/")) "video" else "document", HubPalette.Accent, 24.dp)
                        Text(asset.text("displayName").ifBlank { "Файл ${index + 1}" },
                            Modifier.weight(1f).padding(horizontal = 8.dp), style = HubType.Body, maxLines = 2,
                            overflow = TextOverflow.Ellipsis)
                        HubIcon("up", "Поднять файл ${index + 1}", {
                            files = ArrayList(files).apply { add(index - 1, removeAt(index)) }
                        }, enabled = !busy && index > 0)
                        HubIcon("close", "Убрать файл ${index + 1}", {
                            files = ArrayList(files).apply { removeAt(index) }
                        }, enabled = !busy)
                    }
                }
            }
            error?.let { Text(it, color = HubPalette.Danger, style = HubType.Metadata) }
            HubPrimaryButton("Сохранить заметку", enabled = body.isNotBlank() || title.isNotBlank() || files.isNotEmpty() || materialIds.isNotEmpty(),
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
                                        "Одно из вложений недоступно. Добавьте его снова"
                                    }
                                    if (authored) assets.forEach { asset ->
                                        val local = checkNotNull(localImage(asset))
                                        if (local.parentFile == draftRoot) {
                                            check(hash(local) == asset.text("sha256")) { "Вложение повреждено" }
                                            val temp = File.createTempFile(".note-", ".part", store.mediaRoot)
                                            try {
                                                local.copyTo(temp, overwrite = true)
                                                installVerifiedMediaDownload(temp, store.mediaRoot)
                                            } finally { temp.delete() }
                                        }
                                    }
                                    val attachments = JSONArray(assets)
                                    fun organize(record: JSONObject, current: LibraryEntry? = null) {
                                        val latestFolder = if (current != null && folder == initial.folder) current.noteFolder else folder
                                        val latestPin = if (current != null && pinned == initial.pinned) current.notePinned else pinned
                                        record.applyNoteOrganization(latestFolder, latestPin, NoteView.entries.firstOrNull { it.name == kind })
                                        if (markdown) record.put(NoteMarkdownKey, true) else record.remove(NoteMarkdownKey)
                                        if (materialIds.isEmpty()) record.remove(NoteMaterialsKey) else record.putNoteMaterials(materialIds)
                                    }
                                    if (entry == null) store.saveSharedContent(body.ifBlank { title },
                                        attachments, importEdits = ImportEdits(title = title), saveInNotes = true,
                                        configureNote = { organize(it) })
                                    else store.edit(entry.id, requirePresent = true) { record ->
                                        if (authored) {
                                            val latest = LibraryEntry(record)
                                            val mergedIds = draft.materialsAgainst(latest.noteMaterialIds)
                                            organize(record, latest)
                                            if (mergedIds.isEmpty()) record.remove(NoteMaterialsKey) else record.putNoteMaterials(mergedIds)
                                        }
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
                                if (authored) withContext(Dispatchers.IO) { storage.complete() }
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

internal const val MaxNoteLinks = 100

@Composable
private fun NoteMarkdownPreview(body: String, enabled: Boolean, onChange: (String) -> Unit) {
    val lines = remember(body) { body.split('\n') }
    Column(Modifier.fillMaxWidth().testTag("note-markdown-preview"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for ((index, line) in lines.take(500).withIndex()) {
            val checked = line.startsWith("- [x] ", ignoreCase = true)
            if (checked || line.startsWith("- [ ] ")) {
                HubSelectionRow(line.drop(6).ifBlank { "Задача" }, checked, onClick = {
                    val updated = lines.toMutableList()
                    updated[index] = (if (checked) "- [ ] " else "- [x] ") + line.drop(6)
                    onChange(updated.joinToString("\n"))
                }, multiple = true, enabled = enabled)
                continue
            }
            val heading = line.startsWith("# ") || line.startsWith("## ") || line.startsWith("### ")
            val text = if (heading) line.substringAfter(' ') else if (line.startsWith("- ")) "•  " + line.drop(2) else line
            Text(text, style = if (heading) HubType.Section else HubType.Body)
        }
        if (lines.size > 500) Text("Показаны первые 500 строк", style = HubType.Metadata)
    }
}
