package com.inspira.app.recovery

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.findViewTreeViewModelStoreOwner
import androidx.lifecycle.viewModelScope
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal enum class LibraryManagement(val title: String) {
    Imports("История загрузок"),
    ImportQueue("Очередь загрузок"),
    Trash("Корзина"),
    Backup("Резервная копия и перенос"),
}

internal fun List<LibraryEntry>.pendingPublicationImports(): List<LibraryEntry> =
    filter { !it.collectionOnly && it.needsImport }

@Composable
private fun LibraryManagementScreen(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().background(HubPalette.Background).navigationBarsPadding()) {
        HubPageHeader(title, Modifier.padding(horizontal = HubDimensions.ItemGap), back = onBack)
        content()
    }
}

internal enum class ArchiveOperation(val status: String) {
    Preparing("Проверяем материалы для экспорта"),
    Writing("Записываем резервную копию"),
    Restoring("Проверяем и объединяем архив"),
}

internal sealed interface ArchiveCompletion {
    data class Prepared(val archive: LibraryStore.ArchiveExport) : ArchiveCompletion
    data object Written : ArchiveCompletion
    data class Restored(val target: LibraryProject, val report: ArchiveImportReport, val created: Boolean) : ArchiveCompletion
    data class Conflict(val uri: Uri, val target: LibraryProject, val report: ArchiveImportReport) : ArchiveCompletion
    data class Failure(val message: String) : ArchiveCompletion
}

internal class ArchiveWork(private val scope: CoroutineScope) {
    var operation by mutableStateOf<ArchiveOperation?>(null)
        private set
    var completion by mutableStateOf<ArchiveCompletion?>(null)
        private set
    var conflict by mutableStateOf<ArchiveCompletion.Conflict?>(null)
        private set

    fun start(stage: ArchiveOperation, failureMessage: String, run: () -> ArchiveCompletion) {
        if (operation != null || completion != null) return
        operation = stage
        scope.launch {
            try {
                completion = withContext(Dispatchers.IO) { run() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                completion = ArchiveCompletion.Failure(failure.message?.take(250) ?: failureMessage)
            } finally {
                operation = null
            }
        }
    }

    fun showConflict(result: ArchiveCompletion.Conflict) { conflict = result }

    fun dismissConflict() { conflict = null }

    fun acknowledge(result: ArchiveCompletion) {
        if (completion === result) completion = null
    }
}

internal class LibraryArchiveWork : ViewModel() {
    private val byProject = mutableMapOf<String, ArchiveWork>()
    fun forProject(id: String): ArchiveWork = byProject.getOrPut(id) { ArchiveWork(viewModelScope) }
}

@Composable
internal fun rememberArchiveWork(projectId: String): ArchiveWork {
    val owner = LocalView.current.findViewTreeViewModelStoreOwner()
    val scope = rememberCoroutineScope()
    return remember(projectId, owner, scope) {
        owner?.let { ViewModelProvider(it)[LibraryArchiveWork::class.java].forProject(projectId) } ?: ArchiveWork(scope)
    }
}

@Composable
internal fun LibraryBackupScreen(
    project: LibraryProject, operation: ArchiveOperation?, busy: Boolean,
    onBack: () -> Unit, onExport: () -> Unit, onImport: () -> Unit, onRestoreVersion: (Uri) -> Unit,
) {
    LibraryManagementScreen(LibraryManagement.Backup.title, onBack) {
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())
            .padding(HubDimensions.PagePadding).testTag("library-backup"),
            verticalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap)) {
            Text("Текущий проект · ${project.name}", style = HubType.Section)
            if (operation != null) {
                HubLoadingState(operation.status)
            } else if (!busy) {
                PostAction("download", "Сохранить копию проекта", onExport)
                PostAction("folder", "Восстановить или объединить из ZIP", onImport)
            }
            Text("В ZIP войдут материалы, файлы, коллекции, заметки, корзина и оформление тем. Ключи ИИ не включены.",
                style = HubType.Body, color = HubPalette.Muted)
            Text("Архив без пароля, храните его в защищённом месте. При объединении сохранённое оформление имеет приоритет.",
                style = HubType.Body, color = HubPalette.Muted)
            Text("До 2 ГиБ распакованных данных. Архивы больше 512 МиБ требуют эту или более новую сборку.",
                style = HubType.Metadata, color = HubPalette.Muted)
            ManagedBackupPanel(project, busy, onRestoreVersion)
        }
    }
}

private sealed interface HistoryItem {
    val key: String
    val time: Long

    data class Local(val job: ImportFileJob) : HistoryItem {
        override val key = "local-${job.id}"
        override val time = job.createdAt
    }

    data class Remote(val row: DownloadHistoryRow) : HistoryItem {
        override val key = "${row.entry.id}:${row.event.id}"
        override val time = row.event.at
    }
}

@Composable
internal fun DownloadHistoryScreen(
    entries: List<LibraryEntry>,
    store: LibraryStore,
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
    onOpenMedia: (String, String) -> Unit,
    onSource: (String) -> Unit,
    onCancel: (String) -> Unit,
    onRetry: (String) -> Unit,
    queue: Boolean,
    onQueueChange: (Boolean) -> Unit,
) {
    val historyList = rememberLazyListState()
    val fileJobs by store.fileJobs.collectAsState()
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    fun stop(job: ImportFileJob) {
        scope.launch {
            withContext(Dispatchers.IO) {
                val previous = store.stopFileJob(job.id) ?: return@withContext
                runCatching { cancelFileImport(context, store.projectId, previous) }
                store.getFileJob(job.id)?.let { releaseCompletedFileGrants(context, store, it) }
            }
        }
    }
    fun retry(job: ImportFileJob) {
        scope.launch {
            withContext(Dispatchers.IO) {
                store.restartFileJob(job.id)?.let { runCatching { scheduleFileImport(context, store.projectId, it) } }
            }
        }
    }
    val pending = remember(entries) { entries.pendingPublicationImports() }
    BackHandler(queue) { onQueueChange(false) }
    if (queue) {
        ActiveImportQueue(pending, fileJobs.filter { it.pending }, onBack = { onQueueChange(false) }, onOpen = onOpen,
            onSource = onSource, onCancel = onCancel, onStopFiles = ::stop)
        return
    }
    var reload by remember { mutableIntStateOf(0) }
    val history by produceState<Result<List<DownloadHistoryRow>>?>(null, entries, store, reload) {
        value = withContext(Dispatchers.IO) {
            try { Result.success(downloadHistoryRows(entries, store)) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { Result.failure(e) }
        }
    }
    val currentEntries = remember(entries) { entries.associateBy(LibraryEntry::id) }
    val timeline = remember(history, fileJobs) {
        (fileJobs.filterNot(ImportFileJob::pending).map(HistoryItem::Local) +
            history?.getOrNull().orEmpty().map(HistoryItem::Remote)).sortedByDescending(HistoryItem::time)
    }
    val date = remember { DateTimeFormatter.ofPattern("d MMM uuuu · HH:mm", Locale.forLanguageTag("ru-RU")).withZone(ZoneId.systemDefault()) }
    LibraryManagementScreen(LibraryManagement.Imports.title, onBack) {
        OutlinedButton(onClick = { onQueueChange(true) }, modifier = Modifier.align(Alignment.End)
            .padding(horizontal = 12.dp).heightIn(min = 48.dp).testTag("open-import-queue")) {
            Glyph("list", HubPalette.Accent, 16.dp)
            Spacer(Modifier.width(6.dp))
            val count = pending.size + fileJobs.count(ImportFileJob::pending)
            Text(if (count == 0) "Очередь" else "Очередь · $count")
        }
        if (history == null) {
            HubLoadingState("Открываем историю загрузок",
                Modifier.fillMaxSize().testTag("import-history").padding(HubDimensions.PagePadding))
        } else LazyColumn(Modifier.fillMaxWidth().weight(1f).testTag("import-history"), state = historyList,
            contentPadding = PaddingValues(horizontal = HubDimensions.PagePadding, vertical = HubDimensions.ItemGap),
            verticalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap)) {
            when {
                history?.isFailure == true -> item("error") {
                    HubScreenState("info", "Не удалось открыть историю", error = true,
                        action = "Повторить", onAction = { reload++ })
                }
                timeline.isEmpty() -> item("empty") {
                    HubScreenState("history", "Здесь будут результаты загрузок",
                        detail = "Текущие операции доступны в очереди.")
                }
            }
            items(timeline, key = HistoryItem::key) { event ->
                when (event) {
                    is HistoryItem.Local -> {
                        val job = event.job
                        FileImportRow(job, job.materialId?.let(currentEntries::get), onOpen, ::stop, ::retry,
                            job.createdAt.takeIf { it > 0 }?.let { date.format(Instant.ofEpochMilli(it)) })
                    }
                    is HistoryItem.Remote -> {
                        val row = event.row
                        val asset = remember(row.entry, store) { downloadOpenableMedia(row.entry, store) }
                        val id = row.entry.id
                        val open = {
                            val current = downloadOpenableMedia(row.entry, store)
                            if (current == null) onOpen(id) else onOpenMedia(id, current.text("id"))
                        }
                        val video = asset?.text("mimeType")?.startsWith("video/") == true
                        val label = if (asset == null) "Открыть материал" else if (video) "Смотреть видео" else "Открыть фото"
                        val time = row.event.at.takeIf { it > 0 }?.let { date.format(Instant.ofEpochMilli(it)) }
                        val details = listOfNotNull(time, downloadContentLabel(row.event.contents)).joinToString(" · ")
                        val retryable = row.event.revision == row.entry.importRevision &&
                            row.event.outcome != DownloadOutcome.Ready &&
                            row.entry.state in setOf("PARTIAL", "FAILED", "ERROR", "CANCELLED")
                        val status = when (row.event.outcome) {
                            DownloadOutcome.Ready -> HubPalette.Success
                            DownloadOutcome.Failed -> HubPalette.Danger
                            else -> HubPalette.Muted
                        }
                        DownloadRow(row.entry, row.event.outcome.label, details, label, open,
                            asset?.let(store::localFile), video, statusTint = status) {
                            if (retryable) HubIcon("reset", "Повторить загрузку", { onRetry(id) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ActiveImportQueue(
    entries: List<LibraryEntry>,
    fileJobs: List<ImportFileJob>,
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
    onSource: (String) -> Unit,
    onCancel: (String) -> Unit,
    onStopFiles: (ImportFileJob) -> Unit,
) {
    LibraryManagementScreen(LibraryManagement.ImportQueue.title, onBack) {
        LazyColumn(Modifier.fillMaxWidth().weight(1f).testTag("import-queue"),
            contentPadding = PaddingValues(horizontal = HubDimensions.PagePadding, vertical = HubDimensions.ItemGap),
            verticalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap)) {
            if (entries.isEmpty() && fileJobs.isEmpty()) item("empty") {
                HubScreenState("list", "Активных загрузок нет")
            }
            items(fileJobs, key = { "local-${it.id}" }) { job -> FileImportRow(job, null, onOpen, onStopFiles, {}) }
            items(entries, key = LibraryEntry::id) { entry ->
                val status = if (entry.state == "PROCESSING") "Загружается" else "В очереди"
                DownloadRow(entry, status, "", "Открыть материал", { onOpen(entry.id) }) {
                    if (entry.url.isNotBlank()) HubIcon("link", "Открыть источник", { onSource(entry.url) })
                    HubIcon("close", "Отменить загрузку", { onCancel(entry.id) })
                }
            }
        }
    }
}

@Composable
private fun FileImportRow(job: ImportFileJob, material: LibraryEntry?, onOpen: (String) -> Unit, onStop: (ImportFileJob) -> Unit,
    onRetry: (ImportFileJob) -> Unit, date: String? = null) {
    Surface(Modifier.fillMaxWidth().testTag("file-import-${job.id}"), shape = RoundedCornerShape(12.dp), color = HubPalette.Surface) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 10.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Glyph("document", HubPalette.Accent, 22.dp)
            Column(Modifier.weight(1f)) {
                Text(job.draft.name.ifBlank { "Файлы с устройства" }, style = HubType.CardTitle, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val status = if (job.state == ImportFileState.COPYING) "${job.state.label} · ${job.copied}/${job.draft.uris.size}" else job.state.label
                Text(status, style = HubType.Metadata, color = when (job.state) {
                    ImportFileState.READY -> HubPalette.Success
                    ImportFileState.FAILED -> HubPalette.Danger
                    else -> HubPalette.Muted
                })
                job.error?.takeIf { it != status }?.let { Text(it, style = HubType.Metadata, color = HubPalette.Danger) }
                if (job.materialId != null && material == null) Text("Материал недоступен", style = HubType.Metadata,
                    color = HubPalette.Muted)
                if (date != null) Text(date, style = HubType.Metadata, color = HubPalette.Muted)
            }
            if (job.state == ImportFileState.FAILED) HubIcon("reset", "Повторить сохранение", { onRetry(job) })
            if (job.pending || job.state == ImportFileState.FAILED) HubIcon("close", "Отменить сохранение", { onStop(job) })
            material?.let { HubIcon("next", "Открыть материал", { onOpen(it.id) }) }
        }
    }
}

@Composable
private fun DownloadRow(
    entry: LibraryEntry,
    status: String,
    details: String,
    openLabel: String,
    onOpen: () -> Unit,
    preview: java.io.File? = null,
    video: Boolean = false,
    statusTint: androidx.compose.ui.graphics.Color = HubPalette.Muted,
    actions: @Composable RowScope.() -> Unit,
) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), color = HubPalette.Surface) {
        Row(Modifier.fillMaxWidth().padding(end = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).heightIn(min = 56.dp).clickable(onClickLabel = openLabel,
                role = Role.Button, onClick = onOpen).padding(horizontal = 9.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) {
                    if (preview != null && !video) LocalPicture(preview, "", Modifier.fillMaxSize(), target = 96)
                    else Glyph(if (video) "play" else "article", HubPalette.Accent, 18.dp)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(entry.readerTitle.ifBlank { entry.format }, color = HubPalette.Ink,
                        style = HubType.CardTitle, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Text(entry.sourceLabel(), style = HubType.Metadata, color = HubPalette.Muted)
                    Text(status, style = HubType.Metadata, color = statusTint)
                    if (details.isNotBlank()) Text(details, color = HubPalette.Muted, style = HubType.Metadata)
                }
                Glyph("next", HubPalette.Muted, 15.dp)
            }
            actions()
        }
    }
}

private fun downloadContentLabel(contents: DownloadContents): String? = buildList {
    if (contents.images > 0) add("Фото: ${contents.images}")
    if (contents.videos > 0) add("Видео: ${contents.videos}")
    if (contents.files > 0) add("Файлы: ${contents.files}")
    if (contents.text) add("Текст")
}.joinToString(" · ").takeIf(String::isNotBlank)

@Composable
internal fun LibraryTrashScreen(
    result: Result<List<DeletedMaterial>>?,
    onBack: () -> Unit,
    onReload: () -> Unit,
    onRestore: (Set<String>) -> Int,
) {
    val entries = result?.getOrNull().orEmpty()
    val format = remember { DateTimeFormatter.ofPattern("d MMM uuuu · HH:mm", Locale.forLanguageTag("ru-RU")).withZone(ZoneId.systemDefault()) }
    val scope = rememberCoroutineScope()
    var confirmIds by remember { mutableStateOf(emptyList<String>()) }
    var busy by remember { mutableStateOf(false) }
    var notice by rememberSaveable { mutableStateOf<String?>(null) }
    var failure by rememberSaveable { mutableStateOf(false) }

    fun restore(ids: Set<String>) {
        if (busy) return
        busy = true
        notice = null
        scope.launch {
            try {
                val restored = withContext(Dispatchers.IO) { onRestore(ids) }
                failure = false
                notice = if (restored == 0) "Выбранных материалов уже нет в корзине"
                    else "Восстановлено: ${materialCount(restored)}"
                onReload()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failure = true
                notice = "Не удалось восстановить материалы"
            } finally {
                busy = false
            }
        }
    }

    LibraryManagementScreen(LibraryManagement.Trash.title, onBack) {
        notice?.let { text ->
            HubScreenState(if (failure) "info" else "check", text,
                Modifier.padding(horizontal = HubDimensions.PagePadding), error = failure)
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f).testTag("deleted-materials"),
            contentPadding = PaddingValues(horizontal = HubDimensions.PagePadding, vertical = HubDimensions.ItemGap),
            verticalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap)) {
            when {
                result == null -> item("loading") { HubLoadingState("Открываем корзину") }
                result.isFailure -> item("error") { HubScreenState("info", "Не удалось открыть корзину", error = true,
                    action = "Повторить", onAction = onReload) }
                entries.isEmpty() -> item("empty") { HubScreenState("trash", "Корзина пуста") }
            }
            items(entries, key = { it.entry.id }) { deleted ->
                ManagementCard(deleted.entry, "Удалён ${format.format(Instant.ofEpochMilli(deleted.deletedAt))}") {
                    TextButton(onClick = { restore(setOf(deleted.entry.id)) }, enabled = !busy,
                        modifier = Modifier.heightIn(min = HubDimensions.TouchTarget).testTag("restore-${deleted.entry.id}")) {
                        Text("Восстановить")
                    }
                }
            }
        }
        if (entries.size > 1) {
            HubPrimaryButton("Восстановить все", { confirmIds = entries.map { it.entry.id } }, busy = busy,
                modifier = Modifier.padding(horizontal = HubDimensions.PagePadding, vertical = HubDimensions.ItemGap), glyph = "reset")
        }
    }

    if (confirmIds.isNotEmpty()) AlertDialog(onDismissRequest = { confirmIds = emptyList() },
        title = { Text("Восстановить все материалы?") },
        text = { Text("В библиотеку вернутся ${materialCount(confirmIds.size)}. Незавершённые загрузки могут возобновиться.") },
        confirmButton = { TextButton(onClick = {
            val ids = confirmIds.toSet()
            confirmIds = emptyList()
            restore(ids)
        }) { Text("Восстановить") } },
        dismissButton = { TextButton(onClick = { confirmIds = emptyList() }) { Text("Отмена") } })
}

@Composable
private fun ManagementCard(entry: LibraryEntry, status: String, actions: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(HubDimensions.CardRadius), color = HubPalette.Surface) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(entry.readerTitle.ifBlank { entry.format }, color = HubPalette.Ink, style = HubType.CardTitle,
                maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (entry.url.isNotBlank()) Text(entry.sourceLabel(), color = HubPalette.Muted, style = HubType.Metadata)
            Text(status, color = HubPalette.Muted, style = HubType.Metadata)
            actions()
        }
    }
}
