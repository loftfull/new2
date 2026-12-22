package com.inspira.app.recovery

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Surface
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MaterialAiPanel(
    entry: LibraryEntry,
    store: LibraryStore,
    attachmentId: String?,
    onAsk: (MaterialAiAction?, String?) -> Unit,
    onOriginal: () -> Unit,
    onScan: (String) -> Unit,
    onSavedScan: (String) -> Unit,
    onPdfPage: ((String, Int) -> Unit)? = null,
    onCollection: () -> Unit = {},
    onRelated: (() -> Unit)? = null,
    onWorkspace: ((String?) -> Unit)? = null,
    chat: RecoveryAiChatSession? = null,
    openNote: ((String) -> Unit)? = null,
    sourceAlreadyOffered: Boolean = false,
    onQuestion: ((String, String?) -> Unit)? = null,
    onTime: ((String, String, Long) -> Unit)? = null,
) {
    val jobs by store.aiJobs.records.collectAsState()
    val latestVideoJob = jobs.firstOrNull { it.input.kind == AiJobKind.VideoLocal && entry.id in it.input.materialIds && !it.state.active }?.updatedAt
    val context by produceState<MaterialAiContext?>(null, entry, store, attachmentId, latestVideoJob) {
        value = null
        value = withContext(Dispatchers.IO) { resolveMaterialAiContext(entry, store, attachmentId) }
    }
    var more by rememberSaveable(entry.id, attachmentId) { mutableStateOf(false) }
    var reading by rememberSaveable(entry.id, attachmentId) { mutableStateOf(false) }
    var question by rememberSaveable(entry.id, attachmentId) { mutableStateOf("") }
    val current = context ?: run {
        Text("Подготовка материала…", style = HubType.Metadata, color = HubPalette.Muted)
        return
    }
    if (!current.canAsk && current.options.isEmpty()) {
        Text("Для анализа нужен текст или доступный файл.", style = HubType.Body)
        return
    }
    if (reading) VideoKnowledgeSheet(entry, current.attachmentId, onTime) { reading = false }
    fun runAction(action: MaterialAiAction) {
        when (action) {
            MaterialAiAction.SavedVideo -> reading = true
            MaterialAiAction.Original -> onOriginal()
            MaterialAiAction.PhotoText -> current.attachmentId?.let(onScan)
            MaterialAiAction.SavedPhotoText -> current.attachmentId?.let(onSavedScan)
            MaterialAiAction.SavedPdfText -> current.attachmentId?.let { id ->
                current.savedPdfPage?.let { page -> onPdfPage?.invoke(id, page) }
            }
            MaterialAiAction.Collection -> onCollection()
            MaterialAiAction.Related -> onRelated?.invoke()
            else -> onAsk(action, current.attachmentId)
        }
    }
    fun actionLabel(option: MaterialAiOption): String =
        when {
            option.action == MaterialAiAction.Slides -> if (current.slideCoverage?.let { it.first == it.second } == true)
                "Собрать текст слайдов" else "Распознать все слайды"
            option.action == MaterialAiAction.PhotoText && current.slideCoverage != null -> "Текст этого слайда"
            option.action == MaterialAiAction.Scenes && current.videoAnalysisSource == null &&
                current.sourceKind != "Транскрипция видео" -> "Разобрать кадры"
            else -> option.action.label
        }
    val actions = current.options.filter { option ->
        option.action !in setOf(MaterialAiAction.Attach, MaterialAiAction.Retry) &&
            (option.action != MaterialAiAction.SavedPdfText || onPdfPage != null) &&
            (option.action != MaterialAiAction.Related || onRelated != null) &&
            (option.action != MaterialAiAction.Original || !sourceAlreadyOffered)
    }
    val primary = actions.filter { it.unavailable == null }.take(3)
    val extras = actions - primary.toSet()
    if (!current.canAsk && primary.isEmpty() && extras.isEmpty()) return
    Surface(Modifier.fillMaxWidth().testTag("material-ai-panel"), shape = RoundedCornerShape(HubDimensions.CardRadius), color = HubPalette.Surface) {
        Column(Modifier.captureHeightMotion().padding(horizontal = 10.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AiToolMark("star", size = 32.dp)
                Column(Modifier.weight(1f)) {
                    Text(if (current.slideCoverage != null) "Текущий слайд" else current.sourceKind ?: "Инструменты",
                        style = HubType.CardTitle, color = HubPalette.Ink)
                    val status = current.slideCoverage?.let { (ready, total) -> "Распознано $ready из $total" } ?: current.localStatus
                    val detail = listOfNotNull(current.subject?.label ?: entry.format, status).joinToString(" · ")
                    if (detail.isNotBlank()) Text(detail, style = HubType.Metadata, color = HubPalette.Muted)
                }
                if (extras.isNotEmpty()) Row(
                    Modifier.heightIn(min = HubDimensions.TouchTarget).toggleable(more, role = Role.Button) { more = it }
                        .testTag("material-ai-all-tools").padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(if (more) "Свернуть" else "Ещё", color = HubPalette.Accent, style = HubType.Navigation,
                        modifier = Modifier.widthIn(max = 108.dp))
                    Glyph(if (more) "up" else "down", HubPalette.Accent, 16.dp)
                }
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val scale = LocalDensity.current.fontScale
                val columns = when {
                    scale >= 1.55f || maxWidth < 248.dp -> 1
                    scale > 1.15f || maxWidth < 288.dp -> 2
                    else -> 3
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
                    maxItemsInEachRow = columns) {
                    primary.forEach { option ->
                        val label = when (option.action) {
                            MaterialAiAction.SavedPhotoText -> "Открыть текст"
                            MaterialAiAction.SavedPdfText -> "Страница"
                            MaterialAiAction.SavedVideo -> "Речь и кадры"
                            MaterialAiAction.DocumentFields -> "Реквизиты"
                            MaterialAiAction.DocumentNote -> "В заметку"
                            MaterialAiAction.AnalyzeVideo -> "Разобрать видео"
                            else -> actionLabel(option)
                        }
                        Surface(onClick = { runAction(option.action) }, color = HubPalette.Selected,
                            shape = RoundedCornerShape(HubDimensions.FieldRadius),
                            modifier = Modifier.weight(1f).fillMaxRowHeight().heightIn(min = HubDimensions.TouchTarget)
                                .testTag("material-ai-${option.action.name}")) {
                            Column(Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)) {
                                Glyph(option.action.icon, HubPalette.Accent, 20.dp)
                                Text(label, color = HubPalette.Ink, style = HubType.Navigation, textAlign = TextAlign.Center)
                            }
                        }
                    }
                }
            }
            if (current.canAsk) {
                val hint = if (current.subject == MaterialAiSubject.Document) "Спросить о документе" else "Спросить о материале"
                if (onQuestion != null) OutlinedTextField(question, { question = recoveryAiPrefix(it, AiQuestionLimit) },
                    Modifier.fillMaxWidth().padding(top = 6.dp).testTag("material-ai-question"),
                    placeholder = { Text(hint, style = HubType.Body) }, maxLines = 4,
                    shape = RoundedCornerShape(HubDimensions.FieldRadius),
                    trailingIcon = {
                        HubIcon("send-up", "Открыть диалог", {
                            if (question.isBlank()) onAsk(null, current.attachmentId)
                            else onQuestion(question.trim(), current.attachmentId)
                            question = ""
                        }, color = HubPalette.Accent, modifier = Modifier.testTag("material-ai-ask"))
                    })
                else AiActionTile(hint, "text", { onAsk(null, current.attachmentId) },
                    Modifier.fillMaxWidth().testTag("material-ai-ask"))
            }
            if (chat != null) {
                val conversation = remember(current, entry.id) { materialConversationKey(store.projectId, entry.id, current) }
                val turns = chat.history.firstOrNull { it.scope == conversation }?.turns.orEmpty()
                if (turns.isNotEmpty()) {
                    var show by rememberSaveable(conversation) { mutableStateOf(false) }
                    TextButton(onClick = { show = !show }) { Text(if (show) "Свернуть диалог" else "Ответы · ${turns.size}") }
                    if (show) turns.asReversed().forEach { turn -> key(turn.id) {
                        Text(turn.question, style = HubType.CardTitle)
                        AiChatAnswer(turn, store, openNote, null, onTime, false,
                            onRate = { chat.rateTurn(turn.id, it) }, onRepeat = {})
                    } }
                }
            }
            if (more && extras.isNotEmpty()) {
                extras.forEach { option ->
                    AiActionTile(actionLabel(option), option.action.icon, { runAction(option.action) },
                        Modifier.fillMaxWidth().testTag("material-ai-${option.action.name}"),
                        detail = option.unavailable, enabled = option.unavailable == null)
                }
            }
            if (onWorkspace != null && (more || extras.isEmpty())) TextButton(
                onClick = { onWorkspace(current.attachmentId) }, modifier = Modifier.heightIn(min = HubDimensions.TouchTarget),
            ) { Text("Все инструменты материала", style = HubType.Navigation) }
        }
    }
}

@Composable
private fun VideoKnowledgeSheet(entry: LibraryEntry, id: String?, open: ((String, String, Long) -> Unit)?, dismiss: () -> Unit) {
    var query by rememberSaveable(entry.id, id) { mutableStateOf("") }
    val fragments by produceState<List<VideoFragment>?>(null, entry, id) {
        value = withContext(Dispatchers.Default) {
            val saved = entry.content.firstOrNull { it.text("id") == id }?.let(entry::videoKnowledge)
            val transcript = entry.availableVideoTranscript(id)
            (saved?.fragments.orEmpty() + transcript?.cues.orEmpty().map { VideoFragment(it.startMs, false, it.text) })
                .sortedBy { it.time ?: Long.MAX_VALUE }
        }
    }
    val matches = remember(fragments, query) { fragments?.filter { it.text.contains(query.trim(), ignoreCase = true) } }
    RecoverySheet(dismiss) {
        Column(Modifier.fillMaxWidth().imePadding().padding(horizontal = HubDimensions.PagePadding),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Текст видео", style = HubType.Section, modifier = Modifier.weight(1f))
                HubIcon("close", "Закрыть", dismiss)
            }
            OutlinedTextField(query, { query = it.take(180) }, Modifier.fillMaxWidth(),
                label = { Text("Поиск по речи и кадрам") }, singleLine = true)
            if (matches != null && matches.isEmpty()) Text(if (query.isBlank()) "Нет доступного текста" else "Нет совпадений")
            LazyColumn(Modifier.weight(1f, fill = false), contentPadding = PaddingValues(bottom = 16.dp)) {
                items(matches.orEmpty()) { part ->
                    val time = part.time
                    val label = listOfNotNull(time?.let(::playbackTime), if (part.frame) "Кадр" else "Речь").joinToString(" · ")
                    if (time != null && id != null && open != null)
                        TextButton({ dismiss(); open(entry.id, id, time) }) { Text(label) }
                    else Text(label, style = HubType.Metadata, color = HubPalette.Muted)
                    Text(part.text, style = HubType.Body, modifier = Modifier.padding(bottom = 8.dp))
                }
            }
        }
    }
}
