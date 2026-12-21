@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.inspira.app.recovery

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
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
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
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
    onSearch: () -> Unit, onOpen: (String, String?) -> Unit, onEdit: (String) -> Unit,
    onCompose: (String) -> Unit, resetSelection: Int = 0) {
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
    val availableViews = remember(notes, byId, view, folder) {
        val scoped = if (folder == null) notes else notes.filter { noteFolderKey(it.noteFolder) == noteFolderKey(folder.orEmpty()) }
        NoteView.entries.filter { option -> option == NoteView.All || option == NoteView.Links || option == view ||
            scoped.any { matchesNoteView(it, option, byId) } }
    }
    BackHandler((folder != null || noteSearch) && mode == null) {
        if (noteSearch) { noteSearch = false; noteQuery = "" } else folder = null
    }
    fun editFolder(next: FolderDialog) {
        folderInput = if (next == FolderDialog.Rename) folder.orEmpty() else ""
        menu = false
        mode = next
    }
    Column(Modifier.fillMaxSize().testTag("notes-screen")) {
        HubPageHeader(folder ?: "Заметки", Modifier.padding(horizontal = HubDimensions.PagePadding),
            back = if (folder != null) ({ folder = null }) else null, backLabel = "Все заметки") {
            HubIcon(if (noteSearch) "close" else "search", if (noteSearch) "Закрыть поиск заметок" else "Поиск в заметках", {
                noteSearch = !noteSearch
                if (!noteSearch) noteQuery = ""
            })
            HubIcon("add", "Новая заметка", {
                if (view == NoteView.Links) view = NoteView.All
                onCompose(folder.orEmpty())
            })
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
            Modifier.padding(horizontal = HubDimensions.PagePadding).testTag("notes-query"))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = HubDimensions.PagePadding).testTag("notes-categories"),
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (option in availableViews) {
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
                contentPadding = PaddingValues(horizontal = HubDimensions.PagePadding, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap)) {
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
                        action = "Создать заметку", onAction = { onCompose(folder.orEmpty()) })
                    else HubScreenState(view.glyph, "В этой категории пока нет записей")
                }
                if (view == NoteView.Links) {
                    items(displayed, key = LibraryEntry::id) { entry -> SavedLinkRow(entry) { onOpen(entry.id, null) } }
                } else {
                    if (pinned.isNotEmpty()) item("pinned") { Text("Закреплённые", style = HubType.Section) }
                    val unpinned = displayed.filterNot { it.notePinned }
                    items(pinned, key = LibraryEntry::id) { entry ->
                        NoteWorkspaceRow(entry, byId, store, { onEdit(entry.id) }, onOpen) { failure = it }
                    }
                    if (unpinned.isNotEmpty() && view == NoteView.All && noteQuery.isBlank()) item("recent") {
                        Text("Недавние", style = HubType.Section)
                    }
                    items(unpinned, key = LibraryEntry::id) { entry ->
                        NoteWorkspaceRow(entry, byId, store, { onEdit(entry.id) }, onOpen) { failure = it }
                    }
                }
            }
        }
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
    val body = entry.note.ifBlank { entry.readerBody }
    val snippet = remember(body, title, entry.json.optBoolean(NoteMarkdownKey)) {
        val text = if (entry.json.optBoolean(NoteMarkdownKey)) {
            val heading = Regex("^#{1,3} ")
            body.lineSequence().map { line ->
                line.trim().removePrefix("- [ ] ").removePrefix("- [x] ").removePrefix("- [X] ")
                    .removePrefix("- ").replaceFirst(heading, "").trim()
            }.firstOrNull { it.isNotEmpty() && it != title }.orEmpty()
        } else body.takeUnless { it.trim() == title }.orEmpty()
        text.take(300)
    }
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
internal fun NoteEditor(store: LibraryStore, entry: LibraryEntry? = null, initialFolder: String = "",
    fullscreen: Boolean, onExpand: (() -> Unit)? = null,
    onOpenMaterial: ((String) -> Unit)? = null, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val authored = entry == null || entry.authoredNote
    val library by store.entries.collectAsState()
    val latestAiNote = entry?.id?.let { id -> library.firstOrNull { it.id == id } ?: entry }?.takeIf(LibraryEntry::isAiResultNote)
    val noteVersions = remember(latestAiNote) { latestAiNote?.aiNoteVersions().orEmpty() }
    var showVersions by rememberSaveable { mutableStateOf(false) }
    var confirmClearVersions by rememberSaveable { mutableStateOf(false) }
    val knownFolders by store.noteFolders.collectAsState()
    val editsBody = authored || entry?.json?.text("recoveryPartKind") in setOf("Текст", "Скан")
    val bodyLimit = if (entry != null && editsBody) 200_000 else 32_000
    val storage = remember(store, entry?.id) { NoteDraftStorage(context.applicationContext, store.projectId, entry?.id) }
    var title by rememberSaveable { mutableStateOf(entry?.title.orEmpty()) }
    var bodyValue by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(formattedNoteText(if (editsBody) entry?.readerBody.orEmpty() else entry?.note.orEmpty(),
            entry?.json?.text(NoteFormattingKey).orEmpty())))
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
    var actions by remember { mutableStateOf(false) }
    var attachmentsMenu by remember { mutableStateOf(false) }
    var formatting by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var corrections by remember { mutableStateOf<AnnotatedString?>(null) }
    var beforeCorrections by remember { mutableStateOf<TextFieldValue?>(null) }
    var correctionOptions by rememberSaveable { mutableStateOf(false) }
    var correctGrammar by rememberSaveable { mutableStateOf(true) }
    var correctPunctuation by rememberSaveable { mutableStateOf(true) }
    var correctSpacing by rememberSaveable { mutableStateOf(true) }
    var correctCase by rememberSaveable { mutableStateOf(true) }
    val propertiesPosition = remember { BringIntoViewRequester() }
    LaunchedEffect(properties, chooser) {
        if (properties && !chooser) {
            withFrameNanos { }
            propertiesPosition.bringIntoView()
        }
    }
    val draftRoot = storage.mediaRoot
    val initial = remember(entry?.id, initialFolder) {
        NoteEditorDraft(entry?.title.orEmpty(), if (editsBody) entry?.readerBody.orEmpty() else entry?.note.orEmpty(),
            entry?.noteFolder ?: initialFolder, entry?.notePinned ?: false, startingKind,
            entry?.json?.optBoolean(NoteMarkdownKey) ?: false,
            entry?.attachments.orEmpty().map(JSONObject::toString), entry?.noteMaterialIds.orEmpty(),
            formatting = entry?.json?.text(NoteFormattingKey).orEmpty(),
            baseAiTextFingerprint = entry?.takeIf(LibraryEntry::isAiResultNote)?.aiNoteText()?.fingerprint())
    }
    var baseAiTextFingerprint by rememberSaveable { mutableStateOf(initial.baseAiTextFingerprint) }
    val richFormatting = remember(bodyValue.annotatedString) { noteFormatting(bodyValue.annotatedString) }
    val draft = NoteEditorDraft(title, body, folder, pinned, kind, markdown, files.toList(), materialIds.toList(),
        baseMaterialIds, initial.folder, initial.pinned, richFormatting, baseAiTextFingerprint)
    val linkedMaterials = remember(library, materialIds) {
        val byId = library.associateBy(LibraryEntry::id)
        materialIds.mapNotNull(byId::get)
    }
    LaunchedEffect(storage) {
        if (authored) {
            withContext(Dispatchers.IO) { storage.read() }?.let { restored ->
                title = restored.title
                bodyValue = TextFieldValue(formattedNoteText(restored.body, restored.formatting))
                folder = if (restored.folder == restored.baseFolder) initial.folder else restored.folder
                pinned = if (restored.pinned == restored.basePinned) initial.pinned else restored.pinned
                kind = restored.kind
                markdown = restored.markdown
                files = ArrayList(restored.attachments)
                materialIds = ArrayList(restored.materialsAgainst(initial.materialIds))
                baseMaterialIds = initial.materialIds
                baseAiTextFingerprint = restored.baseAiTextFingerprint ?: baseAiTextFingerprint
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
    fun leave(after: () -> Unit) {
        if (busy || !ready) return
        if (chooser) { chooser = false; return }
        busy = true
        scope.launch {
            try {
                if (authored) withContext(Dispatchers.IO) {
                    if (draft == initial) storage.complete() else storage.write(draft)
                }
                after()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = "Не удалось сохранить черновик" }
            finally { busy = false }
        }
    }
    fun close() = leave(onClose)
    fun changeBody(next: String) {
        val bounded = next.take(bodyLimit)
        bodyValue = retainNoteFormatting(bodyValue, TextFieldValue(bounded, TextRange(bounded.length)))
    }
    fun pasteFormatted() {
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        val clip = runCatching { clipboard?.primaryClip }.getOrNull()
        busy = true
        scope.launch {
            try {
                val pasted = withContext(Dispatchers.Default) { clipboardNoteText(clip) }
                require(pasted != null && pasted.isNotEmpty()) { "В буфере обмена нет текста" }
                val next = bodyValue.insertNoteText(pasted)
                require(next.text.length <= bodyLimit) { "Вставка превышает предел заметки" }
                require(noteFormatting(next.annotatedString).length <= 192_000) { "В заметке слишком много форматирования" }
                preview = false
                error = null
                beforeCorrections = null
                bodyValue = next
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { error = failure.message ?: "Не удалось вставить текст" }
            finally { busy = false }
        }
    }
    fun checkText(options: ProofreadingOptions) {
        val source = bodyValue.annotatedString
        busy = true
        error = null
        scope.launch {
            try {
                val result = withContext(Dispatchers.Default) {
                    reviseNoteFormatting(source, OcrProofreader.load(context), options)
                }
                if (result.text == source.text) error = "Правки не найдены"
                else if (result.length > bodyLimit) error = "Исправленный текст слишком длинный"
                else corrections = result
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { error = "Не удалось проверить текст" }
            finally { busy = false }
        }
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
    val content: @Composable () -> Unit = {
        Column(Modifier.then(if (fullscreen) Modifier.fillMaxSize().testTag("note-editor-screen") else Modifier.fillMaxWidth())
            .navigationBarsPadding().imePadding().padding(horizontal = HubDimensions.PagePadding)) {
            val screenTitle = if (chooser) "Прикрепить материал" else if (entry == null) "Новая заметка" else "Заметка"
            if (fullscreen) {
                HubPageHeader(screenTitle, leading = {
                    HubIcon("back", if (chooser) "Назад к заметке" else "Закрыть заметку", ::close, enabled = ready && !busy)
                }, supporting = folder.takeIf { authored && it.isNotBlank() && !chooser }) {
                    if (ready && !chooser) Box {
                        HubIcon("more", "Действия редактора", { actions = true }, enabled = !busy)
                        DropdownMenu(actions, onDismissRequest = { actions = false }) {
                            if (noteVersions.isNotEmpty()) DropdownMenuItem(text = { Text("История версий") }, onClick = {
                                actions = false
                                showVersions = true
                            })
                            DropdownMenuItem(text = { Text("Вставить с форматированием") }, onClick = {
                                actions = false
                                pasteFormatted()
                            })
                            DropdownMenuItem(text = { Text("Автоматическая правка") }, enabled = body.isNotBlank(), onClick = {
                                actions = false
                                correctionOptions = true
                            })
                            if (beforeCorrections != null) DropdownMenuItem(text = { Text("Отменить автоматическую правку") }, onClick = {
                                actions = false
                                beforeCorrections?.let { bodyValue = it }
                                beforeCorrections = null
                            })
                            if (body.isNotBlank()) DropdownMenuItem(text = { Text("Копировать текст") }, onClick = {
                                actions = false
                                runCatching { checkNotNull(context.getSystemService(ClipboardManager::class.java))
                                    .setPrimaryClip(ClipData.newPlainText("Заметка", body)) }
                                    .onFailure { error = "Не удалось скопировать текст" }
                            })
                            if (exportText.isNotBlank()) {
                                DropdownMenuItem(text = { Text("Поделиться текстом") }, onClick = {
                                    actions = false
                                    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, exportText)
                                    runCatching { context.startActivity(Intent.createChooser(send, "Поделиться заметкой")) }
                                        .onFailure { error = "Не удалось открыть меню «Поделиться»" }
                                })
                                if (authored) DropdownMenuItem(text = { Text("Экспорт текста") }, onClick = {
                                    actions = false
                                    runCatching { export.launch("knowledge-hub-note.md") }
                                        .onFailure { error = "Не удалось открыть экспорт" }
                                })
                            }
                            if (authored) DropdownMenuItem(text = { Text("Папка и категория") }, onClick = {
                                actions = false
                                properties = !properties
                            })
                            if (authored) DropdownMenuItem(
                                text = { Text(if (markdown) "Обычный текст" else "Включить Markdown") },
                                onClick = {
                                    actions = false
                                    markdown = !markdown
                                    preview = false
                                })
                            if (authored && entry != null) DropdownMenuItem(text = { Text("В корзину", color = HubPalette.Danger) }, onClick = {
                                actions = false
                                confirmDelete = true
                            })
                        }
                    }
                }
            } else RecoverySheetHeader(screenTitle, "Закрыть заметку", ::close, busy || !ready)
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
                LazyColumn(Modifier.weight(1f, fill = fullscreen),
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
            Column(Modifier.weight(1f, fill = fullscreen).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap)) {
                if (fullscreen) BasicTextField(title, { title = it.take(140) },
                    Modifier.fillMaxWidth().semantics { contentDescription = "Название" },
                    textStyle = HubType.ReaderTitle.copy(color = HubPalette.Ink), cursorBrush = SolidColor(HubPalette.Accent),
                    maxLines = 3, enabled = !busy, decorationBox = { field ->
                        Box(Modifier.fillMaxWidth().heightIn(min = HubDimensions.TouchTarget), contentAlignment = Alignment.CenterStart) {
                            if (title.isEmpty()) Text("Название", style = HubType.ReaderTitle, color = HubPalette.Muted)
                            field()
                        }
                    })
                else OutlinedTextField(title, { title = it.take(140) }, Modifier.fillMaxWidth(), label = { Text("Название") },
                    singleLine = true, enabled = !busy)
                if (fullscreen && preview && markdown) {
                    NoteMarkdownPreview(bodyValue.annotatedString, enabled = !busy, onChange = ::changeBody)
                } else if (fullscreen && preview && richFormatting.isNotBlank()) {
                    androidx.compose.foundation.text.selection.SelectionContainer {
                        Text(notePreview(bodyValue.annotatedString), style = HubType.Body, color = HubPalette.Ink)
                    }
                } else if (fullscreen) BasicTextField(bodyValue, {
                    if (it.text.length <= bodyLimit) {
                        if (it.text != body) beforeCorrections = null
                        bodyValue = retainNoteFormatting(bodyValue, it)
                    }
                },
                    Modifier.fillMaxWidth().testTag("notes-body-field").semantics { contentDescription = "Текст заметки" },
                    textStyle = HubType.Body.copy(color = HubPalette.Ink), cursorBrush = SolidColor(HubPalette.Accent),
                    minLines = 5, enabled = !busy, decorationBox = { field ->
                        Box { if (body.isEmpty()) Text("Текст заметки", style = HubType.Body, color = HubPalette.Muted); field() }
                    })
                else OutlinedTextField(bodyValue, { next ->
                    if (next.text.length <= bodyLimit) bodyValue = retainNoteFormatting(bodyValue, next)
                }, Modifier.fillMaxWidth().testTag("notes-body-field"), label = { Text("Текст заметки") },
                    minLines = 2, maxLines = 5, enabled = !busy)
                if (!fullscreen) TextButton(onClick = ::pasteFormatted, enabled = !busy) { Text("Вставить с форматированием") }
                if (fullscreen && authored && properties) {
                    Text("Папка и категория", Modifier.bringIntoViewRequester(propertiesPosition), style = HubType.CardTitle)
                    OutlinedTextField(folder, { folder = it.take(80) }, Modifier.fillMaxWidth().testTag("note-folder-field"),
                        label = { Text("Папка") }, singleLine = true, enabled = !busy)
                    if (knownFolders.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        rowItems(knownFolders, key = ::noteFolderKey) { name ->
                            CompactChip(name, noteFolderKey(name) == noteFolderKey(folder)) { folder = name }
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
                if (fullscreen && (materialIds.isNotEmpty() || authored && files.isNotEmpty())) {
                    Text("Вложения · ${materialIds.size + if (authored) files.size else 0}", style = HubType.CardTitle)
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
                if (fullscreen && authored) files.forEachIndexed { index, payload ->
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
            val attachmentCount = files.size + materialIds.size
            if (fullscreen && authored) {
                HorizontalDivider(color = HubPalette.Border)
                if (formatting && !preview) FlowRow(Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for ((label, prefix) in listOf("Заголовок" to "## ", "Список" to "- ", "Чек-лист" to "- [ ] ")) {
                        TextButton(enabled = !busy, onClick = {
                            val (next, offset) = insertNotePrefix(body, bodyValue.selection.start, prefix)
                            if (next.length <= bodyLimit) {
                                markdown = true
                                bodyValue = retainNoteFormatting(bodyValue, TextFieldValue(next, TextRange(offset)))
                                beforeCorrections = null
                            }
                        }, modifier = Modifier.heightIn(min = HubDimensions.TouchTarget)) { Text(label) }
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box {
                        HubIcon("attach", "Добавить вложение", { attachmentsMenu = true }, enabled = !busy)
                        DropdownMenu(attachmentsMenu, onDismissRequest = { attachmentsMenu = false }) {
                            DropdownMenuItem(text = { Text("Файлы с устройства") }, onClick = {
                                attachmentsMenu = false
                                runCatching { pick.launch(arrayOf("image/*", "video/*", "application/pdf")) }
                                    .onFailure { error = "Не удалось открыть выбор файлов" }
                            })
                            DropdownMenuItem(text = { Text("Материал из библиотеки") }, onClick = {
                                attachmentsMenu = false
                                search = ""
                                chooser = true
                            })
                        }
                    }
                    HubIcon("article", "Форматирование", { formatting = !formatting; preview = false }, enabled = !busy,
                        selected = formatting)
                    if (markdown || richFormatting.isNotBlank()) HubIcon(if (preview) "edit" else "document",
                        if (preview) "Редактировать текст" else "Предпросмотр", { preview = !preview }, enabled = !busy,
                        selected = preview)
                    Spacer(Modifier.weight(1f))
                    HubIcon("pin", if (pinned) "Открепить заметку" else "Закрепить заметку",
                        { pinned = !pinned }, enabled = !busy, selected = pinned)
                }
            }
            if (!fullscreen && onExpand != null) TextButton(onClick = { leave(onExpand) }, enabled = !busy,
                modifier = Modifier.heightIn(min = HubDimensions.TouchTarget)) {
                Text(if (attachmentCount == 0) "Открыть редактор" else "Вложения · $attachmentCount · Открыть редактор")
            }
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
                                    fun organize(record: JSONObject, current: LibraryEntry? = null, updateMarkdown: Boolean = true) {
                                        val latestFolder = if (current != null && folder == initial.folder) current.noteFolder else folder
                                        val latestPin = if (current != null && pinned == initial.pinned) current.notePinned else pinned
                                        record.applyNoteOrganization(latestFolder, latestPin, NoteView.entries.firstOrNull { it.name == kind })
                                        if (updateMarkdown) {
                                            if (markdown) record.put(NoteMarkdownKey, true) else record.remove(NoteMarkdownKey)
                                        }
                                        if (materialIds.isEmpty()) record.remove(NoteMaterialsKey) else record.putNoteMaterials(materialIds)
                                    }
                                    if (entry == null) store.saveSharedContent(body.ifBlank { title },
                                        attachments, importEdits = ImportEdits(title = title), saveInNotes = true,
                                        configureNote = {
                                            organize(it)
                                            if (body.isNotBlank()) it.put("originalText", body)
                                            if (richFormatting.isNotBlank()) it.put(NoteFormattingKey, richFormatting)
                                        })
                                    else store.edit(entry.id, requirePresent = true) { record ->
                                        val latest = LibraryEntry(record)
                                        var updateAiText = true
                                        if (latest.isAiResultNote) {
                                            val workingText = AiNoteText(body, richFormatting, markdown)
                                            val savedText = latest.aiNoteText()
                                            updateAiText = workingText.fingerprint() != baseAiTextFingerprint
                                            check(!updateAiText || workingText == savedText || savedText.fingerprint() == baseAiTextFingerprint) {
                                                "Текст заметки уже изменён. Ваш черновик сохранён."
                                            }
                                            if (updateAiText) record.preserveAiNoteVersion(latest, workingText)
                                        }
                                        if (authored) {
                                            val mergedIds = draft.materialsAgainst(latest.noteMaterialIds)
                                            organize(record, latest, updateMarkdown = updateAiText)
                                            if (mergedIds.isEmpty()) record.remove(NoteMaterialsKey) else record.putNoteMaterials(mergedIds)
                                        }
                                        if (title.isNotBlank() && title.trim() != entry.title) {
                                            record.put("title", title.trim()).put("recoveryTitleOrigin", "user")
                                        }
                                        if (authored) record.put("attachments", attachments)
                                        if (updateAiText) {
                                            if (richFormatting.isBlank()) record.remove(NoteFormattingKey)
                                            else record.put(NoteFormattingKey, richFormatting)
                                        }
                                        if (editsBody) {
                                            if (updateAiText && body != latest.readerBody) record.put("recoveryReadingText", body)
                                                .put(READER_LITERAL_EDIT_KEY, true)
                                        } else record.put("note", body)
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
    if (fullscreen) {
        BackHandler(onBack = ::close)
        content()
    } else RecoverySheet(onDismiss = ::close, busy = busy) { content() }
    if (showVersions && latestAiNote != null) AiNoteVersionSheet(noteVersions, AiNoteText(body, richFormatting, markdown),
        onClose = { showVersions = false }, onClear = {
            showVersions = false
            confirmClearVersions = true
        }, onUse = { version ->
            bodyValue = TextFieldValue(formattedNoteText(version.body, version.formatting))
            markdown = version.markdown
            beforeCorrections = null
            preview = false
            showVersions = false
        })
    if (confirmClearVersions && latestAiNote != null) AlertDialog(
        onDismissRequest = { confirmClearVersions = false },
        title = { Text("Удалить сохранённые версии?") },
        text = { Text("Будет удалена история версий на устройстве.") },
        confirmButton = { TextButton(onClick = {
            confirmClearVersions = false
            busy = true
            scope.launch {
                try { withContext(Dispatchers.IO) { store.clearAiNoteVersions(latestAiNote.id) } }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { error = "Не удалось удалить версии" }
                finally { busy = false }
            }
        }) { Text("Удалить версии") } },
        dismissButton = { TextButton(onClick = { confirmClearVersions = false }) { Text("Отмена") } },
    )
    if (correctionOptions) KnowledgeBottomSheet(onDismiss = { correctionOptions = false }, busy = false, page = "note-proofreading-options") {
        RecoverySheetHeader("Автоматическая правка", "Закрыть настройки правки", { correctionOptions = false })
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap)) {
            HubSelectionRow("Орфография и грамматика", correctGrammar, { correctGrammar = !correctGrammar }, multiple = true)
            HubSelectionRow("Пунктуация", correctPunctuation, { correctPunctuation = !correctPunctuation }, multiple = true)
            HubSelectionRow("Пробелы", correctSpacing, { correctSpacing = !correctSpacing }, multiple = true)
            HubSelectionRow("Регистр букв", correctCase, { correctCase = !correctCase }, multiple = true)
        }
        val options = ProofreadingOptions(correctGrammar, correctPunctuation, correctSpacing, correctCase)
        HubPrimaryButton("Проверить текст", {
            correctionOptions = false
            checkText(options)
        }, Modifier.padding(vertical = 8.dp), enabled = options.any)
    }
    corrections?.let { revised ->
        KnowledgeBottomSheet(onDismiss = { corrections = null }, busy = false, page = "note-proofreading") {
            RecoverySheetHeader("Предлагаемые правки", "Закрыть правки", { corrections = null })
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap)) {
                Text("Исходный текст", style = HubType.CardTitle)
                Text(bodyValue.annotatedString, style = HubType.Body, color = HubPalette.Muted)
                Text("После правки", style = HubType.CardTitle)
                Text(revised, style = HubType.Body)
            }
            HubPrimaryButton("Применить правки", {
                beforeCorrections = bodyValue
                bodyValue = TextFieldValue(revised, TextRange(revised.length))
                corrections = null
            }, Modifier.padding(vertical = 8.dp))
        }
    }
    if (confirmDelete && authored && entry != null) AlertDialog(
        onDismissRequest = { if (!busy) confirmDelete = false },
        title = { Text("Переместить заметку в корзину?") },
        text = {
            Text(if (draft == initial) "Заметку можно восстановить из корзины. Связанные материалы останутся в библиотеке."
                else "Из корзины можно восстановить сохранённую версию. Несохранённые изменения и вложения черновика будут удалены.")
        },
        dismissButton = { TextButton(onClick = { confirmDelete = false }, enabled = !busy) { Text("Отмена") } },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            check(store.find(entry.id) != null) { "Заметка больше недоступна" }
                            store.setDeleted(entry.id, true)
                            storage.complete()
                        }
                        onClose()
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { error = "Не удалось переместить заметку в корзину" }
                    finally { busy = false; confirmDelete = false }
                }
            }) { Text("В корзину", color = HubPalette.Danger) }
        },
    )
}

@Composable
private fun AiNoteVersionSheet(
    versions: List<AiNoteVersion>,
    current: AiNoteText,
    onClose: () -> Unit,
    onClear: () -> Unit,
    onUse: (AiNoteText) -> Unit,
) {
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    val date = remember { java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT) }
    val selected = versions.firstOrNull { it.id == selectedId }
    KnowledgeBottomSheet(onDismiss = onClose, busy = false, page = "ai-note-versions") {
        RecoverySheetHeader("История версий", "Закрыть историю версий", onClose)
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap)) {
            for ((index, version) in versions.withIndex()) {
                HubSelectionRow("${date.format(java.util.Date(version.savedAt))} · ${version.text.body.length} симв.",
                    version.id == selectedId, { selectedId = version.id },
                    modifier = Modifier.testTag("ai-note-version-$index"))
            }
            if (selected != null) {
                Text("Текущий черновик", style = HubType.CardTitle)
                Text(formattedNoteText(current.body, current.formatting), style = HubType.Body)
                HorizontalDivider()
                Text("Выбранная версия", style = HubType.CardTitle)
                Text(formattedNoteText(selected.text.body, selected.text.formatting), style = HubType.Body)
            }
        }
        HubPrimaryButton("Восстановить в черновик", { selected?.let { onUse(it.text) } },
            Modifier.padding(vertical = 8.dp), enabled = selected != null && selected.text != current)
        if (versions.isNotEmpty()) TextButton(onClick = onClear) { Text("Очистить историю") }
    }
}

internal const val MaxNoteLinks = 100

@Composable
private fun NoteMarkdownPreview(body: AnnotatedString, enabled: Boolean, onChange: (String) -> Unit) {
    val lines = remember(body) {
        var start = 0
        body.text.split('\n').map { line ->
            body.subSequence(start, start + line.length).also { start += line.length + 1 }
        }
    }
    Column(Modifier.fillMaxWidth().testTag("note-markdown-preview"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for ((index, formatted) in lines.take(500).withIndex()) {
            val line = formatted.text
            val checked = line.startsWith("- [x] ", ignoreCase = true)
            if (checked || line.startsWith("- [ ] ")) {
                HubSelectionRow(line.drop(6).ifBlank { "Задача" }, checked, onClick = {
                    val updated = lines.map { it.text }.toMutableList()
                    updated[index] = (if (checked) "- [ ] " else "- [x] ") + line.drop(6)
                    onChange(updated.joinToString("\n"))
                }, multiple = true, enabled = enabled)
                continue
            }
            val heading = line.startsWith("# ") || line.startsWith("## ") || line.startsWith("### ")
            val text = if (heading) formatted.subSequence(line.indexOf(' ') + 1, line.length)
                else if (line.startsWith("- ")) AnnotatedString("•  ") + formatted.subSequence(2, line.length) else formatted
            Text(notePreview(text), style = if (heading) HubType.Section else HubType.Body)
        }
        if (lines.size > 500) Text("Показаны первые 500 строк", style = HubType.Metadata)
    }
}
