package com.inspira.app.recovery

import android.net.Uri
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun ManagedBackupPanel(project: LibraryProject, busy: Boolean, onRestore: (Uri) -> Unit) {
    val context = LocalContext.current
    val backup = remember(context, project.id) { ManagedLibraryBackup(context, project.id) }
    val scope = rememberCoroutineScope()
    var selecting by rememberSaveable { mutableStateOf<String?>(null) }
    var restoreOnly by rememberSaveable { mutableStateOf(false) }
    var versions by remember { mutableStateOf<List<BackupVersion>?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    var sharing by remember { mutableStateOf(false) }
    var readingVersions by remember { mutableStateOf(false) }
    fun shareZip() {
        sharing = true
        scope.launch {
            try {
                val file = withContext(Dispatchers.IO) {
                    val directory = context.cacheDir.resolve("backup-share")
                    check(directory.isDirectory || directory.mkdirs())
                    val output = File.createTempFile("Knowledge-Hub-${System.currentTimeMillis()}-", ".zip", directory)
                    try {
                        LibraryStore.get(context, project.id).prepareArchiveExport().writeTo { output.outputStream() }
                        directory.listFiles().orEmpty().filter {
                            it != output && it.lastModified() < System.currentTimeMillis() - 86_400_000
                        }.forEach { it.delete() }
                        output
                    } catch (failure: Exception) {
                        output.delete()
                        throw failure
                    }
                }
                val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
                val request = Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                context.startActivity(Intent.createChooser(request, "Отправить копию ZIP"))
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                status = failure.localizedMessage ?: "Не удалось отправить копию"
            } finally { sharing = false }
        }
    }
    fun change(action: () -> Unit) {
        scope.launch {
            try {
                withContext(Dispatchers.IO) { action() }
                revision++
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                status = failure.localizedMessage?.take(120) ?: "Не удалось обновить настройку"
            }
        }
    }
    fun listVersions(uri: Uri, latest: Boolean = false) {
        if (readingVersions) return
        readingVersions = true
        scope.launch {
            try {
                if (latest) {
                    val version = withContext(Dispatchers.IO) {
                        backup.latestVersion(uri).also(backup::verifyVersion)
                    }
                    onRestore(version.uri)
                } else versions = withContext(Dispatchers.IO) { backup.versions(uri) }
                status = null
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                status = failure.localizedMessage?.take(140) ?: "Не удалось прочитать папку"
            } finally { readingVersions = false }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        val disk = BackupDisk.entries.firstOrNull { it.name == selecting }
        val reading = restoreOnly
        selecting = null
        restoreOnly = false
        if (uri != null && reading) listVersions(uri)
        else if (uri != null && disk != null) change { backup.connect(disk, uri) }
    }
    fun choose(disk: BackupDisk? = null) {
        selecting = disk?.name
        restoreOnly = disk == null
        runCatching { picker.launch(null) }.onFailure {
            selecting = null
            restoreOnly = false
            status = "Системный выбор папки недоступен"
        }
    }
    LaunchedEffect(backup) {
        while (true) { delay(2000); revision++ }
    }
    HorizontalDivider()
    Text("Копии на дисках", style = HubType.Section)
    Text("Выберите папку проекта. Диск должен быть доступен в системном меню Android.", style = HubType.Body, color = HubPalette.Muted)
    for (disk in BackupDisk.entries) {
        val folder = remember(revision, backup, disk) { backup.destination(disk) }
        val auto = remember(revision, backup, disk) { backup.automatic(disk) }
        val last = remember(revision, backup, disk) { backup.status(disk) }
        val label by produceState<String?>(null, folder) {
            value = folder?.let { uri -> withContext(Dispatchers.IO) {
                runCatching { backup.folderLabel(uri) }.getOrDefault(uri.authority.orEmpty())
            } }
        }
        Text(disk.label, style = HubType.CardTitle, modifier = Modifier.padding(top = 6.dp))
        if (!label.isNullOrBlank()) Text(label.orEmpty(), style = HubType.Metadata, color = HubPalette.Muted)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TextButton(onClick = { choose(disk) }, enabled = !busy) { Text(if (folder == null) "Выбрать папку" else "Сменить папку") }
            if (folder != null) {
                TextButton(onClick = {
                    status = "Копирование поставлено в очередь"
                    change { backup.backupNow(disk) }
                }, enabled = !busy) { Text("Создать копию") }
                TextButton(onClick = { listVersions(folder, latest = true) }, enabled = !busy && !readingVersions) {
                    Text("Последняя копия")
                }
                TextButton(onClick = { listVersions(folder) }, enabled = !busy && !readingVersions) { Text("Найти версии") }
                TextButton(onClick = { change { backup.disconnect(disk) } }, enabled = !busy) { Text("Отключить папку") }
            }
        }
        if (folder != null) {
            HubSelectionRow("Копировать раз в неделю", auto, { change { backup.setAutomatic(disk, !auto) } }, multiple = true, enabled = !busy)
            last?.let { Text(it, style = HubType.Metadata, color = HubPalette.Muted) }
        }
    }
    if (readingVersions) HubLoadingState("Читаем копии")
    TextButton(onClick = { choose() }, enabled = !busy && !readingVersions) { Text("Найти копии в другой папке") }
    TextButton(onClick = ::shareZip, enabled = !busy && !sharing) { Text("Отправить ZIP через меню Android") }
    if (sharing) HubLoadingState("Подготавливаем ZIP")

    if (project.id.isEmpty() && deviceBackupSupported()) {
        HorizontalDivider()
        Text("Восстановление через Android", style = HubType.Section)
        val enabled = remember(revision) { deviceBackupEnabled(context) }
        HubSelectionRow("Готовить копию для переустановки", enabled,
            { change { configureDeviceBackup(context, !enabled) } }, multiple = true, enabled = !busy)
        Text("Android переносит копию домашнего профиля до 24 МБ, если включено системное резервирование. После переноса включите обновление копии заново.",
            style = HubType.Metadata, color = HubPalette.Muted)
        if (enabled) {
            TextButton(onClick = {
                status = "Обновление поставлено в очередь"
                change { refreshDeviceBackup(context) }
            }, enabled = !busy) { Text("Обновить копию для Android") }
            remember(revision) { deviceBackupStatus(context) }?.let { Text(it, style = HubType.Metadata) }
        }
    }
    status?.let { Text(it, style = HubType.Metadata, color = HubPalette.Muted) }
    versions?.let { found ->
        KnowledgeBottomSheet(onDismiss = { versions = null }, busy = false, page = "backup-versions") {
            RecoverySheetHeader("Версии копий", "Закрыть версии копий", { versions = null })
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                if (found.isEmpty()) HubScreenState("folder", "В этой папке нет копий Knowledge Hub")
                for (version in found) PostAction("download", version.name) {
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { backup.verifyVersion(version) }
                            versions = null
                            onRestore(version.uri)
                        } catch (failure: Exception) {
                            if (failure is CancellationException) throw failure
                            status = failure.localizedMessage ?: "Копия недоступна"
                        }
                    }
                }
                status?.let { Text(it, style = HubType.Metadata, color = HubPalette.Muted) }
            }
        }
    }
}
