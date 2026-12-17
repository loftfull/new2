package com.inspira.app.recovery

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

internal enum class LibraryManagement(val title: String) {
    Imports("История загрузок"),
    Trash("Корзина"),
}

@Composable
private fun LibraryManagementScreen(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().background(HubPalette.Background).navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            HubIcon("back", "Назад", onBack)
            Text(title, Modifier.weight(1f).semantics { heading() }, color = HubPalette.Ink,
                fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold)
        }
        content()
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
) {
    var queue by rememberSaveable { mutableStateOf(false) }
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
    val pending = remember(entries) { entries.filter { !it.collectionOnly && it.needsImport } }
    BackHandler(queue) { queue = false }
    if (queue) {
        ActiveImportQueue(pending, fileJobs.filter { it.pending }, onBack = { queue = false }, onOpen = onOpen,
            onSource = onSource, onCancel = onCancel, onStopFiles = ::stop)
        return
    }
    val history by produceState<List<DownloadHistoryRow>?>(null, entries, store) {
        value = withContext(Dispatchers.IO) { downloadHistoryRows(entries, store) }
    }
    val date = remember { DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT).withZone(ZoneId.systemDefault()) }
    LibraryManagementScreen(LibraryManagement.Imports.title, onBack) {
        OutlinedButton(onClick = { queue = true }, modifier = Modifier.align(Alignment.End)
            .padding(horizontal = 12.dp).heightIn(min = 48.dp).testTag("open-import-queue")) {
            Glyph("list", HubPalette.Accent, 16.dp)
            Spacer(Modifier.width(6.dp))
            val count = pending.size + fileJobs.count(ImportFileJob::pending)
            Text(if (count == 0) "Очередь" else "Очередь · $count")
        }
        when {
            history == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
            history.orEmpty().isEmpty() && fileJobs.none { !it.pending } -> Text("Здесь будут результаты загрузок", Modifier.padding(16.dp), color = HubPalette.Muted)
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f).testTag("import-history"),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(fileJobs.filterNot(ImportFileJob::pending), key = { "local-${it.id}" }) { job ->
                FileImportRow(job, onOpen, ::stop, ::retry)
            }
            items(history.orEmpty(), key = { "${it.entry.id}:${it.event.id}" }) { row ->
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
                val retryable = !row.entry.needsImport && row.entry.state in setOf("PARTIAL", "FAILED", "ERROR", "CANCELLED")
                DownloadRow(row.entry, row.event.outcome.label, details, label, open, asset?.let(store::localFile), video) {
                    if (retryable) HubIcon("reset", "Повторить загрузку", { onRetry(id) })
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
    LibraryManagementScreen("Очередь загрузок", onBack) {
        if (entries.isEmpty() && fileJobs.isEmpty()) Text("Активных загрузок нет", Modifier.padding(16.dp), color = HubPalette.Muted)
        LazyColumn(Modifier.fillMaxWidth().weight(1f).testTag("import-queue"),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(fileJobs, key = { "local-${it.id}" }) { job -> FileImportRow(job, onOpen, onStopFiles, {}) }
            items(entries, key = LibraryEntry::id) { entry ->
                val status = if (entry.state == "PROCESSING") "Загружается" else "В очереди"
                DownloadRow(entry, status, "", "Открыть материал", { onOpen(entry.id) }) {
                    HubIcon("link", "Открыть источник", { onSource(entry.url) })
                    HubIcon("close", "Отменить загрузку", { onCancel(entry.id) })
                }
            }
        }
    }
}

@Composable
private fun FileImportRow(job: ImportFileJob, onOpen: (String) -> Unit, onStop: (ImportFileJob) -> Unit,
    onRetry: (ImportFileJob) -> Unit) {
    Surface(Modifier.fillMaxWidth().testTag("file-import-${job.id}"), shape = RoundedCornerShape(12.dp), color = HubPalette.Surface) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 10.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Glyph("document", HubPalette.Accent, 22.dp)
            Column(Modifier.weight(1f)) {
                Text(job.draft.name.ifBlank { "Файлы с устройства" }, style = HubType.CardTitle, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val status = if (job.state == ImportFileState.COPYING) "${job.state.label} · ${job.copied}/${job.draft.uris.size}" else job.state.label
                Text(job.error ?: status, style = HubType.Metadata,
                    color = if (job.error == null) HubPalette.Muted else HubPalette.Danger)
            }
            if (job.state == ImportFileState.FAILED) HubIcon("reset", "Повторить сохранение", { onRetry(job) })
            if (job.pending || job.state == ImportFileState.FAILED) HubIcon("close", "Отменить сохранение", { onStop(job) })
            job.materialId?.let { id -> HubIcon("next", "Открыть материал", { onOpen(id) }) }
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
                        fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("${entry.sourceLabel()} · $status", color = HubPalette.Muted, fontSize = 12.sp,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (details.isNotBlank()) Text(details, color = HubPalette.Muted, fontSize = 11.sp,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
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
    onRestore: (Set<String>) -> Unit,
) {
    val entries = result?.getOrNull().orEmpty()
    val format = remember { DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT).withZone(ZoneId.systemDefault()) }
    LibraryManagementScreen(LibraryManagement.Trash.title, onBack) {
        when {
            result == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
            result.isFailure -> Column(Modifier.padding(16.dp)) {
                Text("Не удалось открыть корзину", color = HubPalette.Ink)
                TextButton(onClick = onReload) { Text("Повторить") }
            }
            entries.isEmpty() -> Text("Корзина пуста", Modifier.padding(16.dp), color = HubPalette.Muted)
            else -> {
                if (entries.size > 1) TextButton(
                    onClick = { onRestore(entries.mapTo(mutableSetOf()) { it.entry.id }) },
                    modifier = Modifier.padding(horizontal = 8.dp).heightIn(min = 48.dp),
                ) { Text("Восстановить все") }
                LazyColumn(Modifier.fillMaxWidth().weight(1f).testTag("deleted-materials"),
                    contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(entries, key = { it.entry.id }) { deleted ->
                        ManagementCard(deleted.entry, "Удалён ${format.format(Instant.ofEpochMilli(deleted.deletedAt))}") {
                            TextButton(onClick = { onRestore(setOf(deleted.entry.id)) },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("restore-${deleted.entry.id}")) {
                                Text("Восстановить")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ManagementCard(entry: LibraryEntry, status: String, actions: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = HubPalette.Surface) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(entry.readerTitle.ifBlank { entry.format }, color = HubPalette.Ink, fontSize = 16.sp,
                lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (entry.url.isNotBlank()) Text(entry.sourceLabel(), color = HubPalette.Muted, fontSize = 13.sp)
            Text(status, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = HubPalette.Muted, fontSize = 14.sp)
            actions()
        }
    }
}
