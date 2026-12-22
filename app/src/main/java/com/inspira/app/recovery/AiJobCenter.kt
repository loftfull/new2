package com.inspira.app.recovery

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal typealias OpenAiCitation = (String, String?, Long?) -> Unit

@Composable
internal fun AiJobCenter(store: LibraryStore, entries: List<LibraryEntry>, onBack: () -> Unit,
    onOpen: (String) -> Unit, onCitation: OpenAiCitation?,
    onReview: (List<AiJobRecord>) -> Unit,
    wholeProfile: Boolean = false,
    onOpenPage: ((String, String, Int) -> Unit)? = null,
) {
    val jobs by store.aiJobs.records.collectAsState()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val visibleIds = remember(entries) { entries.mapTo(hashSetOf(), LibraryEntry::id) }
    val visible = remember(jobs, visibleIds, wholeProfile) { jobs.filter { job ->
        job.input.materialIds.any(visibleIds::contains) || job.noteId in visibleIds ||
            wholeProfile && job.input.materialIds.isEmpty()
    } }
    var opening by rememberSaveable(store.projectId) { mutableStateOf<String?>(null) }
    var selecting by rememberSaveable(store.projectId) { mutableStateOf(false) }
    var selected by rememberSaveable(store.projectId) { mutableStateOf(listOf<String>()) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(store) { store.aiJobs.refresh() }
    val detail = visible.firstOrNull { it.id == opening }
    val availableRetries = visible.filter(AiJobRecord::canRetry)
    Column(Modifier.fillMaxSize().padding(horizontal = HubDimensions.PagePadding).testTag("ai-job-center")) {
        HubPageHeader(if (detail == null) "Задачи AI" else aiJobTitle(detail),
            back = { if (opening != null) opening = null else if (selecting) { selecting = false; selected = emptyList() } else onBack() },
            backLabel = if (detail == null) "К AI-центру" else "К задачам AI")
        androidx.activity.compose.BackHandler(opening != null || selecting) {
            if (opening != null) opening = null else { selecting = false; selected = emptyList() }
        }
        if (detail != null) {
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = HubDimensions.PagePadding),
                verticalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap)) {
                item { Text(aiJobMetadata(detail), style = HubType.Metadata, color = HubPalette.Muted) }
                if (detail.diagnostic.isNotBlank()) item {
                    Text(detail.diagnostic, Modifier.testTag("ai-job-diagnostic"), style = HubType.Body, color = HubPalette.Danger)
                }
                detail.result?.takeIf { it.text.isNotBlank() }?.let { output ->
                    item { AiResultDocument(output.text, Modifier.testTag("ai-job-result")) { openAiResultLink(context, it) } }
                    if (output.sources.isNotEmpty()) item {
                        AiResultCitations(output, output.text, entries, onOpen, onCitation, onOpenPage)
                    }
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = {
                                context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(
                                    ClipData.newPlainText("Результат AI", output.text))
                            }) { Text("Копировать") }
                            val note = detail.noteId?.takeIf(visibleIds::contains)
                            if (note != null) TextButton(onClick = { onOpen(note) }) { Text("Открыть заметку") }
                            else if (output.sources.isNotEmpty() && detail.input.kind != AiJobKind.Research) TextButton(onClick = {
                                scope.launch {
                                    error = null
                                    try {
                                        val id = withContext(Dispatchers.IO) { store.saveAiCenterResult(output, output.text) }
                                        store.aiJobs.attachNote(detail.id, id)
                                        onOpen(id)
                                    } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                                    catch (_: Exception) { error = "Не удалось сохранить заметку" }
                                }
                            }) { Text("Сохранить заметку") }
                        }
                    }
                }
                if (detail.result == null && detail.referenceTitles.isNotEmpty()) item {
                    Text(detail.referenceTitles.joinToString(" · "), style = HubType.Body)
                    detail.input.materialIds.firstOrNull(visibleIds::contains)?.let { id ->
                        TextButton(onClick = { onOpen(id) }) { Text("Открыть материал") }
                    }
                }
                if (detail.state.active) item {
                    TextButton(onClick = { scope.launch {
                        if (detail.input.kind == AiJobKind.Import) withContext(Dispatchers.IO) {
                            detail.input.materialIds.singleOrNull()?.let { id ->
                                synchronized(store) {
                                    if (store.find(id)?.importAiApproval?.id == detail.input.resumeData) {
                                        store.cancelMaterialImportAi(context, id)
                                    }
                                }
                            }
                        }
                        store.aiJobs.cancel(detail.id)
                    } },
                        modifier = Modifier.testTag("ai-job-cancel")) { Text("Отменить") }
                }
                if (detail.state.retryable && !detail.canRetry) item {
                    Text("Повторите запрос из исходного экрана.", style = HubType.Body)
                }
                if (detail.canRetry) item {
                    Button(onClick = { onReview(listOf(detail)) }, modifier = Modifier.testTag("ai-job-review")) {
                        Text(if (detail.input.kind == AiJobKind.Cloud) "Проверить и повторить" else "Повторить")
                    }
                }
                error?.let { item { Text(it, color = HubPalette.Danger) } }
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (availableRetries.size > 1) TextButton(onClick = {
                    selecting = !selecting
                    selected = emptyList()
                }, modifier = Modifier.testTag("ai-job-multi")) { Text(if (selecting) "Отмена" else "Повторить несколько") }
            }
            if (selecting) Button(onClick = { onReview(availableRetries.filter { it.id in selected }) },
                enabled = selected.isNotEmpty(), modifier = Modifier.fillMaxWidth().testTag("ai-job-multi-review")) {
                Text("Проверить выбранные · ${selected.size}")
            }
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = HubDimensions.PagePadding)) {
                if (visible.isEmpty()) item {
                    Text("В этом контексте пока нет задач", Modifier.padding(vertical = 12.dp), style = HubType.Body, color = HubPalette.Muted)
                }
                val groups = listOf(
                    "В работе" to visible.filter { it.state.active },
                    "Требуют внимания" to visible.filter { it.state.retryable },
                    "Готово" to visible.filter { it.state == AiJobState.Done },
                )
                groups.filter { (_, rows) -> rows.isNotEmpty() }.forEach { (label, rows) ->
                    item(label) { Text(label, Modifier.padding(top = 8.dp, bottom = 4.dp), style = HubType.Section) }
                    items(rows, key = AiJobRecord::id) { job ->
                        val title = job.referenceTitles.firstOrNull()?.let { "${aiJobTitle(job)} · $it" } ?: aiJobTitle(job)
                        if (selecting && job.canRetry) {
                            HubSelectionRow(title, job.id in selected, {
                                selected = if (job.id in selected) selected - job.id else selected + job.id
                            }, Modifier.testTag("ai-job-select-${job.id}"), multiple = true)
                            Text(aiJobMetadata(job), Modifier.padding(start = 12.dp), style = HubType.Metadata, color = HubPalette.Muted)
                        } else {
                            Box(Modifier.testTag("ai-job-${job.id}")) {
                                PostAction(if (job.state.active) "history" else "document", "$title\n${aiJobMetadata(job)}") {
                                    opening = job.id
                                }
                            }
                        }
                        HorizontalDivider(color = HubPalette.Border)
                    }
                }
            }
        }
    }
}

private fun aiJobTitle(job: AiJobRecord): String =
    if (job.input.kind.hasStoredRetry) job.input.task.label else job.input.kind.label

private fun aiJobMetadata(job: AiJobRecord): String = listOf(job.state.label, job.input.kind.label, job.input.destination)
    .filter(String::isNotBlank).joinToString(" · ")

@Composable
internal fun AiResearchMaterialRow(entry: LibraryEntry?, source: AiCenterSource, store: LibraryStore,
    selected: Boolean, enabled: Boolean, onSelect: () -> Unit,
) {
    val file = remember(entry, store) { entry?.cover?.let(store::localFile) }
    val information = listOfNotNull(source.kind, entry?.format, entry?.topic?.takeUnless { it == "Без темы" })
        .distinct().joinToString(" · ")
    HubSelectionRow(source.title, selected, onSelect, enabled = enabled, multiple = true, supporting = information,
        leading = {
            if (file == null) Glyph("document", HubPalette.Muted, 22.dp)
            else LocalPicture(file, "", Modifier.size(38.dp), target = 90)
        })
}

@Composable
internal fun CenterRetryReview(records: List<AiJobRecord>, store: LibraryStore, entries: List<LibraryEntry>,
    session: RecoveryAiChatSession, onClose: () -> Unit,
) {
    val app = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val ids = remember(entries) { entries.mapTo(hashSetOf(), LibraryEntry::id) }
    var position by remember(records) { mutableIntStateOf(0) }
    var cloud by remember(records) { mutableStateOf<CenterRequest?>(null) }
    var error by remember(records) { mutableStateOf<String?>(null) }
    var busy by remember(records) { mutableStateOf(false) }
    val next = records.getOrNull(position) ?: return
    fun advance() {
        if (position + 1 == records.size) onClose()
        else { position++; cloud = null; error = null; busy = false }
    }
    val approved = cloud
    LaunchedEffect(next.id) {
        if (next.input.kind == AiJobKind.Cloud) {
            busy = true
            try { cloud = prepareCenterRetry(app, store, next, session.config, ids) }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (failure: Exception) { error = failure.message ?: "Не удалось подготовить повтор" }
            finally { busy = false }
        }
    }
    androidx.compose.material3.AlertDialog(onDismissRequest = onClose,
        title = { Text(if (records.size == 1) "Повторить задачу" else "Повтор · ${position + 1} из ${records.size}") },
        text = {
            Column(Modifier.heightIn(max = 460.dp).fillMaxWidth()) {
                Text(next.input.task.label, style = HubType.Section)
                if (busy) androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { Text(it, color = HubPalette.Danger) }
                if (approved == null && !busy && error == null) {
                    Text("Задача будет выполнена на устройстве.", style = HubType.Body)
                }
                if (approved != null) LazyColumn(Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    item {
                        AiModelRouteConsent(approved.route)
                        if (!approved.route.automatic) Text(approved.config.provider.tariffFor(approved.config.model))
                        if (approved.parameter.isNotBlank()) Text(approved.parameter)
                        approved.photo?.let { LocalPicture(it.file, "Изображение для отправки", Modifier.fillMaxWidth().height(132.dp), fit = true) }
                    }
                    items(approved.sources, key = AiCenterSource::id) { source ->
                        Text(source.title, style = HubType.Section)
                        if (source.excerpt.isNotBlank()) SelectionContainer { Text(source.excerpt, style = HubType.Metadata) }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && error == null && (next.input.kind != AiJobKind.Cloud || approved != null),
                modifier = Modifier.testTag("ai-job-confirm-retry"), onClick = {
                    busy = true
                    scope.launch {
                        try {
                            if (approved == null) store.aiJobs.startWithId(next.input) { id -> runLocalRetry(app, store, next.copy(id = id), ids) }
                            else store.aiJobs.start(approved.jobInput()) { executeCenterRequest(app, store, approved) }
                            advance()
                        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                        catch (_: Exception) { error = "Не удалось добавить задачу в очередь"; busy = false }
                    }
                }) { Text(if (approved == null) "Повторить" else "Отправить в ${approved.config.provider.label}") }
        }, dismissButton = { TextButton(onClick = { if (records.size == 1) onClose() else advance() }) {
            Text(if (records.size == 1) "Отмена" else "Пропустить")
        } })
}

@Composable
internal fun AiResultCitations(output: AiCenterResult, text: String, entries: List<LibraryEntry>,
    onOpen: (String) -> Unit, onCitation: OpenAiCitation?, onOpenPage: ((String, String, Int) -> Unit)? = null,
) {
    val cited = remember(text, output.sources.size) { usedResearchCitations(text, output.sources.size) }
    val references = remember(output, entries) {
        output.sources.map { source ->
            val ref = source.reference()
            val target = resolveAiCenterReferenceTarget(ref, entries)
            val entry = entries.firstOrNull { it.id == target?.materialId }
            val asset = entry?.let { referencedAiAsset(it, source.attachmentId, source.sha256) }
            Triple(source, target, aiVideoReferenceMarks(ref, asset))
        }
    }
    if (output.task.usesResearchCitations && cited.isEmpty()) {
        Text("В выводе нет проверяемых ссылок на источники", style = HubType.Metadata, color = HubPalette.Muted)
    }
    references.forEachIndexed { index, (source, target, marks) ->
        val title = "[${index + 1}] ${source.label}"
        if (target == null) Text("$title · источник изменился или недоступен",
            Modifier.testTag("ai-citation-unavailable-$index"), color = HubPalette.Muted, style = HubType.Metadata)
        else {
            Box(Modifier.testTag("ai-citation-$index")) {
                PostAction("link", title) {
                    val attachment = target.attachmentId
                    val page = target.documentPage
                    if (attachment != null && page != null && onOpenPage != null) onOpenPage(target.materialId, attachment, page)
                    else if (attachment != null && onCitation != null) onCitation(target.materialId, attachment, null)
                    else onOpen(target.materialId)
                }
            }
            if (marks.isNotEmpty() && onCitation != null && target.attachmentId != null) {
                VideoReferenceMarks(marks) { mark -> onCitation(target.materialId, target.attachmentId, mark.timeMs) }
            }
        }
    }
}
