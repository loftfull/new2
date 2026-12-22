package com.inspira.app.recovery

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal typealias OpenAiCitation = (String, String?, Long?) -> Unit

internal enum class AiJobFilter(val label: String) {
    All("Все"), Active("В работе"), Attention("Требуют внимания"), Done("Готово");

    fun shows(job: AiJobRecord): Boolean = when (this) {
        All -> true
        Active -> job.state.active
        Attention -> job.state.retryable
        Done -> job.state == AiJobState.Done
    }
}

internal fun AiJobRecord.visibleInAiContext(ids: Set<String>, wholeProfile: Boolean): Boolean =
    input.materialIds.any(ids::contains) || noteId in ids || wholeProfile && input.materialIds.isEmpty()

@OptIn(ExperimentalLayoutApi::class)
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
    val visible = remember(jobs, visibleIds, wholeProfile) { jobs.filter { it.visibleInAiContext(visibleIds, wholeProfile) } }
    val profileEntries by store.entries.collectAsState()
    var savingNote by remember(store) { mutableStateOf(false) }
    var opening by rememberSaveable(store.projectId) { mutableStateOf<String?>(null) }
    var selecting by rememberSaveable(store.projectId) { mutableStateOf(false) }
    var selected by rememberSaveable(store.projectId) { mutableStateOf(listOf<String>()) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(store) { store.aiJobs.refresh() }
    val detail = visible.firstOrNull { it.id == opening }
    var filter by rememberSaveable(store.projectId) { mutableStateOf(AiJobFilter.All) }
    val filtered = visible.filter(filter::shows)
    val availableRetries = filtered.filter(AiJobRecord::canRetry)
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
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        detail.referenceTitles.takeIf { it.isNotEmpty() }?.let {
                            Text(it.joinToString(" · "), style = HubType.Body)
                        }
                        Text(aiJobMetadata(detail), style = HubType.Metadata, color = HubPalette.Muted)
                        detail.durationMs?.let { ms ->
                            val duration = if (ms < 1_000L) "< 1 с" else playbackTime(ms)
                            Text("Время обработки · $duration", style = HubType.Metadata, color = HubPalette.Muted)
                        }
                        detail.executionInfo?.let { info ->
                            Text("Модель · ${info.model}", style = HubType.Metadata, color = HubPalette.Muted)
                            Text(if (info.zeroCost) "Стоимость запроса · 0 (лимит OpenRouter)" else "Стоимость запроса · данных нет",
                                style = HubType.Metadata, color = HubPalette.Muted)
                        }
                    }
                }
                if (detail.diagnostic.isNotBlank()) item {
                    Text(detail.diagnostic, Modifier.testTag("ai-job-diagnostic"), style = HubType.Body, color = HubPalette.Danger)
                }
                detail.result?.takeIf { it.text.isNotBlank() }?.let { output ->
                    item { AiResultView(output, output.text, entries, onOpen, onCitation, onOpenPage,
                        Modifier.testTag("ai-job-result")) { openAiResultLink(context, it) } }
                    val currentEntry = output.sources.singleOrNull()?.let { source -> profileEntries.find { it.id == source.id } }
                    if (detail.recoverableScan(currentEntry) != null) item {
                        TextButton(enabled = !savingNote, onClick = {
                            savingNote = true
                            error = null
                            scope.launch {
                                try {
                                    val material = store.confirmJournalScan(detail)
                                    onOpen(material)
                                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    error = "Не удалось привязать текст. Проверьте исходное изображение и текущую версию."
                                } finally { savingNote = false }
                            }
                        }) { Text("Использовать как распознанный текст") }
                    }
                    if (!output.task.usesResearchCitations && output.sources.isNotEmpty() && !output.hasOriginalView()) item {
                        AiResultCitations(output, output.text, entries, onOpen, onCitation, onOpenPage)
                    }
                    item {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap)) {
                            TextButton(onClick = {
                                context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(
                                    ClipData.newPlainText("Результат AI", output.text))
                            }) { Text("Копировать") }
                            val note = detail.noteId?.takeIf { id -> profileEntries.any { it.id == id } }
                            if (note != null) TextButton(onClick = { onOpen(note) }) { Text("Открыть заметку") }
                            else if (output.sources.isNotEmpty() && detail.input.kind != AiJobKind.Research) TextButton(enabled = !savingNote, onClick = {
                                if (!savingNote) {
                                    savingNote = true
                                    scope.launch {
                                        error = null
                                        try { onOpen(store.aiJobs.saveResultNote(detail.id)) }
                                        catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                                        catch (_: Exception) { error = "Не удалось сохранить заметку" }
                                        finally { savingNote = false }
                                    }
                                }
                            }) { Text("Сохранить заметку") }
                        }
                    }
                }
                if (detail.result == null && detail.referenceTitles.isNotEmpty()) item {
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
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                AiJobFilter.entries.forEach { option ->
                    CompactChip("${option.label} · ${visible.count(option::shows)}", filter == option,
                        modifier = Modifier.testTag("ai-job-filter-${option.name}")) {
                        filter = option
                        selecting = false
                        selected = emptyList()
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (selecting || availableRetries.size > 1) TextButton(onClick = {
                    selecting = !selecting
                    selected = emptyList()
                }, modifier = Modifier.testTag("ai-job-multi")) { Text(if (selecting) "Отмена" else "Повторить несколько") }
            }
            if (selecting) {
                val reviewItems = availableRetries.filter { it.id in selected }
                Button(onClick = { onReview(reviewItems) }, enabled = reviewItems.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth().testTag("ai-job-multi-review")) {
                    Text("Проверить выбранные · ${reviewItems.size}")
                }
            }
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = HubDimensions.PagePadding)) {
                if (filtered.isEmpty()) item {
                    Text(if (visible.isEmpty()) "В этом контексте пока нет задач" else "В этом разделе пока нет задач",
                        Modifier.padding(vertical = 12.dp), style = HubType.Body, color = HubPalette.Muted)
                }
                items(filtered, key = AiJobRecord::id) { job ->
                    val title = aiJobTitle(job)
                    val summary = job.referenceTitles.firstOrNull()
                    if (selecting && job.canRetry) {
                        HubSelectionRow(title, job.id in selected, {
                            selected = if (job.id in selected) selected - job.id else selected + job.id
                        }, Modifier.testTag("ai-job-select-${job.id}"), multiple = true,
                            supporting = listOfNotNull(summary, aiJobMetadata(job)).joinToString(" · "))
                    } else {
                        Row(Modifier.fillMaxWidth().heightIn(min = HubDimensions.TouchTarget)
                            .testTag("ai-job-${job.id}").clickable(role = Role.Button) { opening = job.id }
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap)) {
                            Glyph(if (job.state.active) "history" else "document", HubPalette.Accent, 20.dp)
                            Column(Modifier.weight(1f)) {
                                Text(title, style = HubType.CardTitle)
                                summary?.let { Text(it, style = HubType.Body, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                                Text(aiJobMetadata(job), style = HubType.Metadata, color = HubPalette.Muted)
                            }
                            Glyph("next", HubPalette.Muted, 16.dp)
                        }
                    }
                    HorizontalDivider(color = HubPalette.Border)
                }
            }
        }
    }
}

private fun aiJobTitle(job: AiJobRecord): String = when (job.input.kind) {
    AiJobKind.Cloud, AiJobKind.Research -> job.input.task.label
    else -> job.input.kind.label
}

private fun aiJobMetadata(job: AiJobRecord): String = buildList {
    add(job.state.label)
    if (job.input.destination.isNotBlank()) add(job.input.destination)
    else if (job.input.kind in setOf(AiJobKind.PhotoOcr, AiJobKind.CarouselOcr, AiJobKind.VideoLocal, AiJobKind.Research)) {
        add("На устройстве")
    }
}.joinToString(" · ")

@Composable
internal fun AiResearchMaterialRow(entry: LibraryEntry?, source: AiCenterSource, store: LibraryStore,
    selected: Boolean, enabled: Boolean, onSelect: () -> Unit,
) {
    val file = remember(entry, store) { entry?.cover?.let(store::localFile) }
    val information = listOfNotNull(source.kind, entry?.format, entry?.topic?.takeUnless { it == "Без темы" })
        .distinct().joinToString(" · ")
    val excerpt = source.excerpt.replace(Regex("\\s+"), " ").trim()
    val summary = listOf(information, recoveryAiPrefix(excerpt, 160) + if (excerpt.length > 160) "…" else "")
        .filter(String::isNotBlank).joinToString("\n")
    HubSelectionRow(source.label, selected, onSelect, enabled = enabled, multiple = true, supporting = summary,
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
    val cloudTask = next.input.kind == AiJobKind.Cloud
    val preparing = cloudTask && approved == null && error == null
    LaunchedEffect(next.id) {
        if (next.input.kind == AiJobKind.Cloud) {
            busy = true
            try { cloud = prepareCenterRetry(app, store, next, session.config, ids) }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (failure: Exception) { error = failure.message ?: "Не удалось подготовить повтор" }
            finally { busy = false }
        }
    }
    androidx.compose.material3.AlertDialog(onDismissRequest = { if (!busy) onClose() },
        title = { Text(if (records.size == 1) "Повторить задачу" else "Повтор · ${position + 1} из ${records.size}") },
        text = {
            Column(Modifier.heightIn(max = 460.dp).fillMaxWidth()) {
                Text(next.input.task.label, style = HubType.Section)
                if (preparing) HubLoadingState("Проверяем модель и источники")
                else if (busy) HubLoadingState("Добавляем задачу в очередь")
                error?.let { Text(it, color = HubPalette.Danger) }
                if (!cloudTask && !busy && error == null) {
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
        }, dismissButton = { TextButton(enabled = !busy, onClick = { if (records.size == 1) onClose() else advance() }) {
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
