package com.inspira.app.recovery

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.findViewTreeViewModelStoreOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File

internal data class CenterMedia(val entry: LibraryEntry, val asset: JSONObject, val file: File)
internal data class CenterRequest(
    val task: AiCenterTask,
    val route: AiModelRoute,
    val sources: List<AiCenterSource>,
    val parameter: String,
    val photo: CenterMedia? = null,
) {
    val config: RecoveryAiConfig get() = route.primary
}

internal class AiWorkspaceDraft {
    val transcripts = mutableStateMapOf<Pair<String, String?>, String>()
    val transcriptEdits = mutableStateMapOf<Pair<String, String?>, ParsedTranscript>()
    val answers = mutableStateMapOf<AiAnswerKey, AiAnswerDraft>()
    private val answerOrder = ArrayDeque<AiAnswerKey>()

    fun rememberAnswer(key: AiAnswerKey, draft: AiAnswerDraft) {
        answerOrder.remove(key)
        answerOrder.addLast(key)
        answers[key] = draft
        while (answerOrder.size > 12) {
            val oldest = answerOrder.firstOrNull { it != key && answers[it]?.hasUnsavedEdits != true } ?: break
            answerOrder.remove(oldest)
            answers.remove(oldest)
        }
    }

    val researchSelections = mutableStateMapOf<AiCenterTask, StudioSourceSelection>()
    val videoScans = mutableStateMapOf<Pair<String, String?>, AiFrameScan>()
}

internal data class AiAnswerKey(
    val task: AiCenterTask,
    val materialIds: List<String>,
    val sourceRevision: String?,
    val parameter: String,
) {
    fun normalized() = copy(parameter = parameter.trim().takeIf { task.acceptsParameter }.orEmpty())
}

internal data class StudioSourceSelection(
    val question: String,
    val sources: List<AiCenterSource>,
    val excludedIds: Set<String> = emptySet(),
)

internal class AiAnswerDraft {
    var result by mutableStateOf<AiCenterResult?>(null)
    var answer by mutableStateOf("")
    var savedId by mutableStateOf<String?>(null)
    var savedAnswer by mutableStateOf<String?>(null)
    var savedAiText by mutableStateOf<AiNoteText?>(null)
    var jobId by mutableStateOf<String?>(null)
    var scanRevision by mutableStateOf<String?>(null)

    val hasUnsavedEdits: Boolean
        get() = result != null && answer != recoveryAiPrefix(result?.text.orEmpty(), AiCenterAnswerLimit) && answer != savedAnswer
}

internal class AiWorkspaceDrafts : ViewModel() {
    private val drafts = mutableMapOf<Triple<String, String, AiCenterMode>, AiWorkspaceDraft>()

    fun get(project: String, scope: String, mode: AiCenterMode): AiWorkspaceDraft =
        drafts.getOrPut(Triple(project, scope, mode)) { AiWorkspaceDraft() }
}

@Composable
internal fun RecoveryAiCenter(
    entries: List<LibraryEntry>,
    store: LibraryStore,
    session: RecoveryAiChatSession,
    origin: LibraryEntry? = null,
    onBack: (() -> Unit)? = null,
    onOpenSaved: (String) -> Unit,
    initialMode: AiCenterMode? = null,
    scopeName: String? = null,
    collectionId: String? = null,
    onSearch: (() -> Unit)? = null,
    onImportSettings: (() -> Unit)? = null,
    onOpenVideoMark: ((String, String, Long) -> Unit)? = null,
    onOpenCitation: OpenAiCitation? = null,
    initialMaterialAttachment: String? = null,
    initialMaterialAction: MaterialAiAction? = null,
    onOpenPage: ((String, String, Int) -> Unit)? = null,
) {
    val owner = LocalView.current.findViewTreeViewModelStoreOwner()
    val drafts = remember(owner, session) { owner?.let { ViewModelProvider(it)[AiWorkspaceDrafts::class.java] } ?: session.workspaceDrafts }
    var mode by rememberSaveable(origin?.id, initialMode) { mutableStateOf(initialMode) }
    var chat by rememberSaveable(origin?.id) { mutableStateOf(false) }
    var settings by rememberSaveable { mutableStateOf(false) }
    var settingsRules by rememberSaveable { mutableStateOf(false) }
    var librarian by rememberSaveable { mutableStateOf(false) }
    var importActivity by rememberSaveable { mutableStateOf(false) }
    var jobHistory by rememberSaveable(store.projectId) { mutableStateOf(false) }
    var chatHistory by rememberSaveable(store.projectId) { mutableStateOf(false) }
    val useHistory = session.historyRecommendationsEnabled
    var retryJobs by remember(store) { mutableStateOf<List<AiJobRecord>>(emptyList()) }
    var related by rememberSaveable { mutableStateOf(false) }
    var choosingContext by remember { mutableStateOf(false) }
    var contextFilter by rememberSaveable { mutableStateOf("library") }
    var selectedIds by rememberSaveable { mutableStateOf(listOf<String>()) }
    var focusedMaterialId by rememberSaveable { mutableStateOf<String?>(null) }
    var graphChatIds by rememberSaveable { mutableStateOf(listOf<String>()) }
    var question by rememberSaveable(store.projectId, origin?.id, collectionId, stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue())
    }
    var chatBlocked by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val collections by store.collections.collectAsState()
    val selectedCollection = collections.firstOrNull { contextFilter == "collection:${it.id}" }
    val collectionContext = selectedCollection?.visibleMembers.orEmpty()
    val selectedSection = remember(contextFilter) {
        if (contextFilter.startsWith("section:")) runCatching { org.json.JSONArray(contextFilter.removePrefix("section:")).strings() }.getOrNull()
        else null
    }
    val scoped = remember(entries, origin, contextFilter, selectedIds, collectionContext, selectedSection) {
        when {
            origin != null -> entries.filter { it.id == origin.id }
            contextFilter == "notes" -> entries.filter(LibraryEntry::savedInNotes)
            contextFilter == "selection" -> entries.filter { it.id in selectedIds }
            contextFilter.startsWith("topic:") -> entries.filter { it.topic == contextFilter.removePrefix("topic:") }
            contextFilter.startsWith("section:") -> entries.filter { entry ->
                selectedSection == listOf(entry.topic, entry.topicSection)
            }
            contextFilter.startsWith("collection:") -> entries.filter { it.id in collectionContext }
            else -> entries
        }
    }
    val originContext by produceState<MaterialAiContext?>(null, scoped, initialMaterialAttachment, origin?.id) {
        value = if (origin == null) null else withContext(Dispatchers.IO) {
            scoped.singleOrNull()?.let { resolveMaterialAiContext(it, store, initialMaterialAttachment, audio = { MaterialAudio.Unknown }) }
        }
    }
    val contextLabel = originContext?.title ?: origin?.readerTitle ?: scopeName ?: when {
        contextFilter == "notes" -> "Заметки"
        contextFilter == "selection" -> "Выбрано ${scoped.size}"
        contextFilter.startsWith("topic:") -> contextFilter.removePrefix("topic:")
        contextFilter.startsWith("section:") -> selectedSection?.getOrNull(1) ?: "Подраздел"
        contextFilter.startsWith("collection:") -> selectedCollection?.name ?: "Коллекция"
        else -> "Вся медиатека"
    }
    fun openChat(initialQuestion: String? = null, focusMaterial: LibraryEntry? = null, graphIds: List<String> = emptyList()) {
        val conversation = when {
            focusMaterial != null -> "material:${focusMaterial.id}"
            graphIds.isNotEmpty() -> "graph:${graphIds.sorted().joinToString(",")}"
            origin != null -> "material:${origin.id}"
            collectionId != null -> "collection:$collectionId"
            contextFilter == "selection" -> "selection:${selectedIds.sorted().joinToString(",")}"
            else -> contextFilter
        }
        if (session.pending != null && !session.isConversationScope(conversation)) {
            chatBlocked = true
            return
        }
        chatBlocked = false
        focusedMaterialId = focusMaterial?.id
        graphChatIds = graphIds
        session.selectConversationScope(conversation, carryDraft = false)
        if (initialQuestion != null) session.draft = TextFieldValue(initialQuestion)
        chat = true
    }
    fun closeChat() {
        question = session.draft
        chat = false
    }
    val activeMode = mode
    val workspaceState = rememberSaveableStateHolder()
    val wholeProfile = origin == null && collectionId == null && scopeName == null && contextFilter == "library"
    LaunchedEffect(store) { store.aiJobs.refresh() }
    fun closeMode() {
        if (initialMode != null && onBack != null) onBack() else mode = null
    }
    BackHandler(chat || activeMode != null || librarian || importActivity || related || jobHistory) {
        if (importActivity) importActivity = false else if (jobHistory) jobHistory = false else if (related) related = false
        else if (librarian) librarian = false else if (chat) closeChat() else closeMode()
    }
    when {
        importActivity -> AiImportActivity(scoped, { importActivity = false }, onOpenSaved)
        jobHistory -> AiJobCenter(store, scoped, { jobHistory = false }, onOpenSaved,
            onOpenCitation, onReview = { retryJobs = it },
            wholeProfile = wholeProfile,
            onOpenPage = onOpenPage)
        related -> DashboardConnections(scoped, store, { related = false }, onOpenSaved) { ids ->
            related = false
            openChat("Составь план действий по связанным материалам.", graphIds = ids)
        }
        librarian -> LibraryLibrarian(scoped, store, { librarian = false }, onOpenSaved)
        chat -> {
            val focused = scoped.firstOrNull { it.id == focusedMaterialId }
            val chatEntries = when {
                graphChatIds.isNotEmpty() -> scoped.filter { it.id in graphChatIds }
                focusedMaterialId != null -> listOfNotNull(focused)
                else -> scoped
            }
            val chatLabel = when {
                graphChatIds.isNotEmpty() -> "Связи · ${materialCount(chatEntries.size)}"
                else -> focused?.readerTitle ?: contextLabel
            }
            RecoveryAiChat(
            context = origin?.let { RecoveryAiContext(it.readerTitle, it.url, it.readerBody) },
            session = session,
            entries = chatEntries,
            onBack = ::closeChat,
            scopeLabel = chatLabel,
            requiresResearchSources = graphChatIds.isNotEmpty(),
            libraryScope = true,
            resultStore = store, onOpenResultNote = onOpenSaved,
            onOpenResultSource = { source ->
                val target = resolveAiCenterReferenceTarget(source.reference(), scoped)
                if (target?.documentPage != null && target.attachmentId != null && onOpenPage != null) {
                    onOpenPage(target.materialId, target.attachmentId, target.documentPage)
                } else if (target != null && target.attachmentId != null && onOpenCitation != null) {
                    onOpenCitation(target.materialId, target.attachmentId, null)
                } else if (target != null) onOpenSaved(target.materialId)
            },
            onOpenVideoMark = onOpenVideoMark,
            researchSources = { question ->
                withContext(Dispatchers.IO) {
                    val co = coroutineContext
                    store.chatResearchContext(question, chatLabel, chatEntries.mapTo(hashSetOf(), LibraryEntry::id),
                        explicitSelection = focused != null || origin != null || contextFilter == "selection", orderedSources = graphChatIds,
                        checkCancelled = { co.ensureActive() })
                }
            },
            )
        }
        activeMode != null -> {
            val draftScope = collectionId?.let { "collection:$it" }
                ?: origin?.let { "material:${it.id}:$initialMaterialAttachment" }
                ?: if (contextFilter == "selection") "selection:${aiCenterHash(selectedIds.sorted().joinToString(","))}" else contextFilter
            val workspaceKey = "${store.projectId}:$draftScope:${activeMode.name}"
            workspaceState.SaveableStateProvider(workspaceKey) {
                val draft = remember(drafts, workspaceKey) { drafts.get(store.projectId, draftScope, activeMode) }
                val workspaceEntries = if (origin != null && activeMode in setOf(AiCenterMode.Research, AiCenterMode.Editor, AiCenterMode.Assistant)) entries else scoped
                AiCenterWorkspace(activeMode, workspaceEntries, store, session, origin, ::closeMode, { settings = true }, onOpenSaved,
                    draft, scopeName, onOpenVideoMark, onOpenCitation, onHistory = { jobHistory = true },
                    initialAttachment = initialMaterialAttachment, initialAction = initialMaterialAction, onOpenPage = onOpenPage)
            }
        }
        else -> CenterPage("AI-центр", Modifier.testTag("ai-center"), onBack, { settings = true },
            backLabel = "К материалу", onSearch = onSearch, historyLabel = "История диалогов", onHistory = { chatHistory = true }) {
            val ready = session.config.error == null && (session.hasCredential || session.config.provider == RecoveryAiProvider.Custom)
            val status = when {
                !session.executionRules.allowsCloud -> "Локальный режим"
                !ready || session.acrossConnectionsEnabled -> null
                else -> when (val checked = session.lastConnectionCheck(session.config.provider)?.status) {
                    AiConnectionCheckStatus.Verified -> null
                    null -> "Подключение ещё не проверено"
                    else -> checked.label
                }
            }
            DashboardScope(contextLabel, if (session.executionRules.mode == AiExecutionMode.Automatic) "Авто" else session.executionRules.mode.label,
                onContext = if (origin == null && scopeName == null && session.pending == null) ({ choosingContext = true }) else null,
                onRules = { settingsRules = true; settings = true })
            DashboardQuestion(question, { question = it }, session.pending != null) {
                openChat(question.text.takeIf(String::isNotBlank))
                if (chat) question = TextFieldValue()
            }
            if (session.executionRules.allowsCloud && !ready && !session.acrossConnectionsEnabled) {
                TextButton(onClick = { settings = true }, contentPadding = PaddingValues(horizontal = HubDimensions.ItemGap),
                    modifier = Modifier.heightIn(min = HubDimensions.TouchTarget)) { Text("Подключить модель", style = HubType.Body) }
            } else if (status != null) {
                Text(status, Modifier.padding(horizontal = HubDimensions.ItemGap), style = HubType.Metadata, color = HubPalette.Muted)
            }
            if (chatBlocked) Text("В другом диалоге выполняется запрос", style = HubType.Metadata, color = HubPalette.Muted)
            val aliases by store.tagAliases.collectAsState()
            val hidden by store.hiddenLegacyTagKeys.collectAsState()
            val history = session.history
            val dismissed = session.dismissedRecommendations
            val focusMaterial by produceState<AiHistoryRecommendation?>(null, scoped, origin, useHistory, history, aliases, hidden, dismissed) {
                value = null
                value = withContext(Dispatchers.Default) {
                    (if (useHistory && origin == null) historyRecommendation(scoped, history, aliases, hidden, dismissed = dismissed) else null)
                        ?: (origin ?: dashboardFocus(scoped.filter { it.id !in dismissed }))?.let { AiHistoryRecommendation(it, "Выделить главное") }
                }
            }
            focusMaterial?.takeIf { origin == null }?.let { suggestion ->
                val item = suggestion.entry
                val title = recoveryAiPrefix(item.readerTitle, 100)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    DashboardResult(title, suggestion.reason, item, store, "star", modifier = Modifier.weight(1f)) {
                        openChat("Выдели главное из материала «$title».", item)
                    }
                    if (origin == null) HubIcon("close", "Скрыть рекомендацию", { session.dismissRecommendation(item.id) })
                }
            }
            val count = remember(scoped) { scoped.count(LibraryEntry::canApplyLibrarianSuggestion) }
            if (count > 0) DashboardResult("AI-библиотекарь", "${materialCount(count)} к распределению", null, store, "folder") { librarian = true }
            val targetPdf = originContext?.takeIf { context ->
                onOpenPage != null && context.options.any { it.unavailable == null &&
                    it.action in setOf(MaterialAiAction.DocumentText, MaterialAiAction.SavedPdfText) }
            }
            val tools = listOf(
                DashboardTool("Распознать", "scan", "ai-mode-Recognition", "Текст и таблицы") {
                    val pdfId = targetPdf?.attachmentId
                    if (origin != null && pdfId != null && onOpenPage != null) {
                        onOpenPage(origin.id, pdfId, targetPdf.savedPdfPage ?: 1)
                    } else mode = AiCenterMode.Recognition
                },
                DashboardTool("Видео", "play", "ai-mode-Video",
                    if (originContext?.videoAvailable == false) "Добавить транскрипцию" else "Речь, кадры, главы") { mode = AiCenterMode.Video },
                DashboardTool("Создать", "edit", "ai-mode-Editor", "Заметка или план") { mode = AiCenterMode.Editor },
                DashboardTool("Исследовать", "search", "ai-mode-Research", "Ответ с источниками") { mode = AiCenterMode.Research },
                DashboardTool("Связи", "link", "ai-dashboard-connections", "Похожие материалы") { related = true },
            ).filter { tool ->
                val current = scoped.singleOrNull().takeIf { origin != null } ?: return@filter origin == null
                when (tool.tag) {
                    "ai-mode-Recognition" -> targetPdf != null || originContext?.photo != null ||
                        originContext?.options?.any { it.action == MaterialAiAction.Slides && it.unavailable == null } == true
                    "ai-mode-Video" -> originContext?.video == true
                    "ai-mode-Editor" -> current.hasAiEditorSource()
                    "ai-mode-Research" -> current.hasResearchEvidence()
                    else -> true
                }
            } + listOfNotNull(onImportSettings?.takeIf { origin == null }?.let {
                DashboardTool("Автообработка", "tune", "ai-dashboard-scenarios", "Правила при импорте", it)
            })
            Text("Инструменты", style = HubType.Section, color = HubPalette.Ink)
            DashboardTools(tools)
            val activeImports = remember(scoped) { scoped.count { it.importAiState in activeImportAiStates } }
            val jobs by store.aiJobs.records.collectAsState()
            val activeJobs = remember(scoped, jobs, wholeProfile) {
                val ids = scoped.mapTo(hashSetOf(), LibraryEntry::id)
                jobs.count { it.state.active && it.visibleInAiContext(ids, wholeProfile) }
            }
            DashboardResult("Задачи AI", if (activeJobs > 0) "Активных задач: $activeJobs" else null,
                null, store, "list") { jobHistory = true }
            PostAction("history", if (activeImports == 0) "AI-анализ при импорте" else "AI-анализ при импорте · активных $activeImports") {
                importActivity = true
            }
            val recent = remember(entries, scoped) {
                val ids = scoped.mapTo(hashSetOf(), LibraryEntry::id)
                entries.asSequence().filter { result ->
                    result.json.text("recoveryAiTask").isNotBlank() && result.aiCenterReferences().let { refs ->
                        refs.isNotEmpty() && (result.id in ids || refs.any { it.text("materialId") in ids })
                    }
                }.sortedByDescending(LibraryEntry::savedAt).take(3).toList()
            }
            if (recent.isNotEmpty()) {
                Text("Последние результаты", style = HubType.Section)
                val byId = remember(entries) { entries.associateBy(LibraryEntry::id) }
                recent.forEach { result ->
                    val source = result.aiCenterReferences().firstOrNull()?.text("materialId")?.let(byId::get)
                    DashboardResult(result.readerTitle, null, source, store, "document") { onOpenSaved(result.id) }
                }
            }
        }
    }
    if (choosingContext) AiContextPicker(entries, collections, store, selectedIds, { choosingContext = false }) { filter, ids ->
        selectedIds = ids
        contextFilter = filter
        choosingContext = false
    }
    if (settings) RecoveryAiSettingsSheet(session, openRules = settingsRules) {
        settings = false
        settingsRules = false
    }
    if (chatHistory) AiChatHistoryPanel(session.history, useHistory, session::toggleHistoryRecommendations) { chatHistory = false }
    if (retryJobs.isNotEmpty()) CenterRetryReview(retryJobs, store, scoped, session) { retryJobs = emptyList() }
}

private val activeImportAiStates = setOf(ImportAiState.QUEUED, ImportAiState.ANALYZING)

@Composable
private fun AiImportActivity(entries: List<LibraryEntry>, onBack: () -> Unit, onOpen: (String) -> Unit) {
    val tasks = remember(entries) {
        entries.mapNotNull { entry -> importAiResultLabel(entry)?.let { entry to it } }
            .sortedWith(compareByDescending<Pair<LibraryEntry, String>> { it.first.importAiState in activeImportAiStates }
                .thenByDescending { it.first.noteModified }.thenBy { it.first.id })
    }
    Column(Modifier.fillMaxSize().padding(horizontal = HubDimensions.PagePadding).testTag("ai-import-activity")) {
        HubPageHeader("AI-анализ при импорте", back = onBack, backLabel = "К AI-центру")
        if (tasks.isEmpty()) {
            Text("Задач AI-анализа при импорте пока нет", style = HubType.Body,
                color = HubPalette.Muted, modifier = Modifier.padding(vertical = 16.dp))
        } else LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = HubDimensions.PagePadding)) {
            items(tasks, key = { it.first.id }) { (entry, status) ->
                PostAction("document", "${entry.readerTitle}\n$status") { onOpen(entry.id) }
            }
        }
    }
}

@Composable
private fun CenterPage(title: String, modifier: Modifier, onBack: (() -> Unit)?, onSettings: () -> Unit,
    backLabel: String = "К AI-центру", onSearch: (() -> Unit)? = null, onHistory: (() -> Unit)? = null,
    historyLabel: String = "Задачи AI",
    scrollKey: Any? = null,
    navigation: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxSize().padding(horizontal = HubDimensions.PagePadding)) {
        HubPageHeader(title, back = onBack, backLabel = backLabel) {
            onSearch?.let { HubIcon("search", "Поиск в библиотеке", it) }
            onHistory?.let { HubIcon("history", historyLabel, it) }
            HubIcon("settings", "Настройки AI", onSettings)
        }
        navigation?.invoke()
        val scrollStates = rememberSaveableStateHolder()
        scrollStates.SaveableStateProvider(scrollKey ?: "default") {
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(bottom = HubDimensions.PagePadding).screenEntrance(scrollKey ?: "default"),
                verticalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap), content = content)
        }
    }
}

@Composable
private fun AiCenterWorkspace(
    mode: AiCenterMode,
    entries: List<LibraryEntry>,
    store: LibraryStore,
    session: RecoveryAiChatSession,
    origin: LibraryEntry?,
    onBack: () -> Unit,
    onSettings: () -> Unit,
    onOpenSaved: (String) -> Unit,
    workspace: AiWorkspaceDraft,
    scopeName: String? = null,
    onOpenVideoMark: ((String, String, Long) -> Unit)? = null,
    onOpenCitation: OpenAiCitation? = null,
    onHistory: (() -> Unit)? = null,
    initialAttachment: String? = null,
    initialAction: MaterialAiAction? = null,
    onOpenPage: ((String, String, Int) -> Unit)? = null,
) {
    val app = LocalContext.current
    val scope = rememberCoroutineScope()
    val projectEntries by store.entries.collectAsState()
    var importedImageIds by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    val visibleEntries = remember(entries, projectEntries, importedImageIds) {
        val current = projectEntries.associateBy(LibraryEntry::id)
        (entries.map { current[it.id] ?: it } + importedImageIds.mapNotNull(current::get)).distinctBy(LibraryEntry::id)
    }
    val byId = remember(visibleEntries) { visibleEntries.associateBy(LibraryEntry::id) }
    val available = remember(visibleEntries, mode) { visibleEntries.filter { entry ->
        when (mode) {
            AiCenterMode.Recognition -> entry.visualAttachments.any { it.text("mimeType").startsWith("image/") }
            AiCenterMode.Video -> centerVideo(entry) != null || videoLink(entry)
            AiCenterMode.Research -> entry.hasResearchEvidence()
            AiCenterMode.Editor, AiCenterMode.Assistant -> entry.hasAiEditorSource()
        }
    } }
    var selected by rememberSaveable { mutableStateOf(listOfNotNull(origin?.id?.takeIf { id -> available.any { it.id == id } })) }
    var task by rememberSaveable { mutableStateOf(mode.tasks.first()) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var parameter by rememberSaveable(task) { mutableStateOf("") }
    val preparedResearch = workspace.researchSelections[task]
    val researchNeedsRefresh = preparedResearch != null && preparedResearch.question != parameter.trim()
    val researchSelection = preparedResearch != null
    val excludedResearchIds = preparedResearch?.excludedIds.orEmpty()
    val researchSources = remember(preparedResearch, byId, researchNeedsRefresh) {
        if (researchNeedsRefresh) emptyList() else preparedResearch?.sources.orEmpty().filter { source ->
            byId[source.id]?.let { currentAiReferenceExcerpt(source.reference(), it) == source.excerpt } == true
        }
    }
    var photoId by rememberSaveable { mutableStateOf(initialAttachment.takeIf { mode == AiCenterMode.Recognition }) }
    var videoId by rememberSaveable { mutableStateOf(initialAttachment.takeIf { mode == AiCenterMode.Video }) }
    var addTranscript by rememberSaveable { mutableStateOf(false) }
    var videoTab by rememberSaveable { mutableStateOf(when (initialAction) {
        MaterialAiAction.Frames -> "Кадры"
        MaterialAiAction.Speech -> "Текст"
        else -> "Главное"
    }) }
    var videoLevel by rememberSaveable { mutableStateOf(AiVideoLevel.Standard) }
    var speechOptions by rememberSaveable { mutableStateOf(initialAction == MaterialAiAction.Speech) }
    var combinedVideo by rememberSaveable { mutableStateOf(false) }
    var pendingCamera by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingCameraOwner by rememberSaveable { mutableStateOf<String?>(null) }
    var filePickerOwner by rememberSaveable { mutableStateOf<String?>(null) }
    var speechLanguage by rememberSaveable { mutableStateOf(LocalSpeechLanguage.Russian) }
    val speechPrefs = remember(app, store.projectId) { topicCatalogPreferences(app, store.projectId) }
    var speechAuto by remember(speechPrefs) { mutableStateOf(speechPrefs.getString("instagram-speech-language", null)) }
    var request by remember { mutableStateOf<CenterRequest?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var operation by remember { mutableStateOf<Job?>(null) }
    var activeAiJob by remember { mutableStateOf<String?>(null) }
    var action by remember { mutableStateOf("") }
    val busy = operation != null
    val config = session.config
    val canSend = config.error == null && (session.acrossConnectionsEnabled ||
        config.provider == RecoveryAiProvider.Custom || session.hasCredential)
    val scopedResearch = researchSources.filter { it.id in byId && it.id !in excludedResearchIds }
    val visibleSelection = selected.mapNotNull(byId::get)
    val selection = if (researchSelection) scopedResearch.mapNotNull { byId[it.id] } else visibleSelection
    val oversizedResearchSelection = mode == AiCenterMode.Research && !researchSelection && selection.size > AiResearchSourceLimit
    val only = selection.singleOrNull()
    val carouselSlides = remember(only, store) {
        only?.let { carouselOcrSlides(it, store::localFile) }.orEmpty()
    }
    val photos = remember(only, store) {
        only?.visualAttachments.orEmpty().mapNotNull { asset ->
            if (only == null || !asset.text("mimeType").startsWith("image/")) return@mapNotNull null
            store.localFile(asset)?.takeIf { it.length() > 0 }?.let { CenterMedia(only, asset, it) }
        }
    }
    var carouselProgress by remember { mutableStateOf<CarouselOcrProgress?>(null) }
    val photo = remember(photos, photoId) {
        photos.find { it.asset.text("id") == photoId }
            ?: photos.firstOrNull { photoId == null && it.entry.researchScanText(it.asset) != null }
            ?: photos.firstOrNull()
    }
    val savedPhotoOcr = remember(photo) { photo?.let { it.entry.researchScanText(it.asset) } != null }
    val videos = remember(only) { only?.content.orEmpty().filter { it.text("mimeType").startsWith("video/") } }
    val video = videos.find { it.text("id") == videoId } ?: videos.firstOrNull()
    val answerAttachment = when (mode) {
        AiCenterMode.Recognition -> photo?.asset?.let { "${it.text("id")}:${it.text("sha256")}" }
        AiCenterMode.Video -> video?.let { "${it.text("id")}:${it.text("sha256")}" }
        else -> null
    }
    val textSources = remember(mode, selection, scopedResearch, researchSelection) {
        when (mode) {
            AiCenterMode.Research -> if (researchSelection) scopedResearch else selection.mapNotNull(LibraryEntry::defaultResearchSource)
            AiCenterMode.Editor, AiCenterMode.Assistant -> selection.mapNotNull(LibraryEntry::aiEditorSource)
            else -> emptyList()
        }
    }
    val sourceRevision = remember(textSources) {
        textSources.takeIf { it.isNotEmpty() }?.let { sources ->
            aiCenterHash(org.json.JSONArray(sources.map(AiCenterSource::reference)).toString())
        }
    }
    val answerKey = AiAnswerKey(task, selection.map(LibraryEntry::id), answerAttachment ?: sourceRevision, parameter).normalized()
    val emptyDraft = remember(workspace, answerKey) { AiAnswerDraft() }
    val draft = workspace.answers[answerKey] ?: emptyDraft
    val result = draft.result
    val answer = draft.answer
    val editedAnswer = draft.hasUnsavedEdits
    var discardAnswer by remember(answerKey) { mutableStateOf(false) }
    val jobs by store.aiJobs.records.collectAsState()
    val journalJob = jobs.firstOrNull { it.id == draft.jobId }
    val journalNote = journalJob?.noteId?.let { id -> projectEntries.firstOrNull { it.id == id } }
    val previousNote = draft.savedId?.let { id -> projectEntries.firstOrNull { it.id == id } }
    val canUpdateNote = previousNote != null && !previousNote.hasReaderBodyOverride && previousNote.aiNoteText() == draft.savedAiText
    val transcriptKey = only?.id.orEmpty() to video?.let { "${it.text("id")}:${it.text("sha256")}" }
    val transcriptDraft = workspace.transcripts[transcriptKey].orEmpty()
    val transcriptEdit = workspace.transcriptEdits[transcriptKey]
    val transcript = remember(only, video) { only?.availableVideoTranscript(video?.text("id")) }
    val localVideo = remember(video, store) { video?.let { store.usableVideoFile(it) } }
    val audioTrack by produceState(MaterialAudio.Unknown, localVideo, initialAction) {
        value = if (initialAction != null && localVideo != null) {
            withContext(Dispatchers.IO) { inspectMaterialAudio(localVideo) }
        } else MaterialAudio.Unknown
    }
    val videoDuration by produceState(video?.optLong("durationMs")?.takeIf { it > 0 }, video, localVideo) {
        value = video?.optLong("durationMs")?.takeIf { it > 0 } ?: withContext(Dispatchers.IO) { localVideo?.let(::readAiVideoDuration) }
    }
    val videoWindows = aiVideoWindowCount(videoDuration ?: 0)
    var windowIndex by rememberSaveable(only?.id, video?.text("id"), video?.text("sha256")) { mutableLongStateOf(0) }
    val analysisIndex = windowIndex.coerceIn(0, (videoWindows - 1).coerceAtLeast(0))
    val videoEvidenceKey = only?.id.orEmpty() to video?.let { "${it.text("id")}:${it.text("sha256")}:$analysisIndex:${videoLevel.name}" }
    val storedVideo = remember(jobs, only, video) {
        if (only != null && video != null) store.aiJobs.completedVideoAnalyses(only, video).firstOrNull()?.result else null
    }
    val index = remember(only, video) { video?.let { only?.videoKnowledge(it) } }
    val parts = storedVideo?.videoEvidence.orEmpty()
    val storedFrames = parts.mapNotNull(AiVideoEvidence::frames)
    val sampledFrames = workspace.videoScans[videoEvidenceKey]?.let(::listOf) ?: storedFrames
    val preparedVideo = remember(jobs, only, video) {
        if (only != null && video != null) store.preparedVideoSource(only, video) else null
    }
    var editResult by rememberSaveable(answerKey) { mutableStateOf(false) }
    var studioTab by rememberSaveable { mutableStateOf(KnowledgeStudioTab.Sources) }
    val researchMode = mode == AiCenterMode.Research
    val showSources = !researchMode || studioTab == KnowledgeStudioTab.Sources
    val showDialogue = !researchMode || studioTab == KnowledgeStudioTab.Dialogue
    val showResults = !researchMode || studioTab == KnowledgeStudioTab.Results
    val minSources = task.minimumSources
    val maxSources = when (mode) {
        AiCenterMode.Recognition, AiCenterMode.Video -> 1
        AiCenterMode.Research -> AiResearchSourceLimit
        else -> AiCenterSourceLimit
    }

    fun perform(label: String, block: suspend () -> Unit) {
        if (busy) return
        action = label
        error = null
        status = null
        operation = scope.launch {
            try { block() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                error = if (failure is RecoveryAiServiceException || failure is IllegalArgumentException || failure is IllegalStateException)
                    failure.message?.take(260) ?: "Не удалось выполнить действие" else "Не удалось выполнить действие"
            } finally { operation = null }
        }
    }
    fun showResult(next: AiCenterResult, jobId: String? = null) {
        require(next.text.isNotBlank()) { "Результат пуст" }
        draft.result = next
        draft.answer = recoveryAiPrefix(next.text, AiCenterAnswerLimit)
        draft.savedId = null
        draft.savedAnswer = null
        draft.savedAiText = null
        draft.jobId = jobId
        workspace.rememberAnswer(answerKey, draft)
        editResult = false
        if (researchMode) studioTab = KnowledgeStudioTab.Results
    }
    val activeScan = remember(mode, photo, task) {
        photo?.takeIf { mode == AiCenterMode.Recognition && task == AiCenterTask.Text }?.let {
            it.entry.activeMediaOcr(it.asset)?.takeIf { scan -> scan.mediaOcrText().isNotBlank() }
        }
    }
    LaunchedEffect(answerKey, activeScan, busy, editedAnswer) {
        if (!busy && !editedAnswer && activeScan != null && photo != null &&
            draft.scanRevision != activeScan.ocrRevision() &&
            draft.result?.sources?.any { it.kind == AiCarouselSourceKind } != true) {
            val source = aiCenterSource(photo.entry, "Изображение", "", photo.asset)
            val restored = withContext(Dispatchers.Default) { activeScan.restoredRecognition(source) }
            if (draft.result?.text != restored.text) {
                // The stored job may contain uncorrected text or lack the structured fields displayed here.
                showResult(restored)
            }
            draft.scanRevision = activeScan.ocrRevision()
        }
    }
    LaunchedEffect(answerKey, storedVideo, busy) {
        if (mode == AiCenterMode.Video && !busy && draft.result == null && storedVideo != null) {
            val record = jobs.firstOrNull { it.result === storedVideo }
            showResult(storedVideo, record?.id)
        }
    }
    fun performAi(label: String, input: AiJobInput, onFinished: ((AiJobOutcome) -> Unit)? = null,
        block: suspend () -> AiJobOutcome) {
        perform(label) {
            val execution = store.aiJobs.start(input, block)
            activeAiJob = execution.id
            try {
                val output = execution.completion.await()
                if (onFinished == null) showResult(output.result, execution.id) else onFinished(output)
            } finally { activeAiJob = null }
        }
    }

    fun analyzeWholeVideo(input: AiJobInput, source: AiCenterSource, duration: Long, selectedLanguage: LocalSpeechLanguage) {
        perform("Анализируем видео") {
            val execution = store.aiJobs.startWithId(input) { id ->
                runWholeVideoJob(app, store, id, source, duration, selectedLanguage, videoLevel) { action = it }
            }
            activeAiJob = execution.id
            try {
                val output = execution.completion.await()
                workspace.videoScans.remove(videoEvidenceKey)
                speechOptions = false
                videoTab = "Главное"
                showResult(output.result, execution.id)
            } finally { activeAiJob = null }
        }
    }

    fun cancelAiOrOperation() {
        val id = activeAiJob
        if (id == null) operation?.cancel() else scope.launch { store.aiJobs.cancel(id) }
    }
    fun openRequest() {
        val sources = when (mode) {
            AiCenterMode.Recognition -> listOfNotNull(photo?.let { aiCenterSource(it.entry, "Изображение", "", it.asset) })
            AiCenterMode.Video -> if (only != null && transcript != null) listOf(
                aiCenterSource(only, "Транскрипция", formatCenterTranscript(transcript), video),
            ) else listOfNotNull(preparedVideo)
            AiCenterMode.Research, AiCenterMode.Editor, AiCenterMode.Assistant -> textSources
        }
        if (sources.size < minSources) return
        if (mode != AiCenterMode.Recognition && sources.any { it.excerpt.isBlank() }) {
            error = "Для выбранного материала нет текста. Выберите другой материал."
            return
        }
        if (oversizedResearchSelection) return
        if (!canSend) { onSettings(); return }
        val selectedPhoto = photo.takeIf { mode == AiCenterMode.Recognition }
        val instruction = if (task.acceptsParameter) parameter else ""
        try {
            val payload = if (selectedPhoto == null) aiCenterTextPayload(config, task, sources, instruction) else null
            val route = RecoveryAiSettings(app).prepareRoute(config, payload,
                imageContext = AiCenterVisionContext.takeIf { selectedPhoto != null &&
                    (config.provider == RecoveryAiProvider.OpenRouter || session.acrossConnectionsEnabled) },
                allowAcrossConnections = true)
            if (selectedPhoto != null && !route.primary.supportsAiCenterVision) {
                error = "Выберите модель, которая поддерживает изображения."
                return
            }
            request = CenterRequest(task, route, sources, instruction, selectedPhoto)
            error = null
        } catch (problem: RecoveryAiServiceException) {
            error = problem.message
        }
    }

    fun selectImportedImage(id: String) {
        importedImageIds = ArrayList((importedImageIds + id).takeLast(40))
        photoId = null
        selected = listOf(id)
        task = AiCenterTask.Text
        status = "Изображения сохранены в медиатеку"
    }

    val importImages = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val owned = filePickerOwner == store.projectId
        filePickerOwner = null
        if (owned && mode == AiCenterMode.Recognition && uris.isNotEmpty()) perform("Сохраняем изображения") {
            selectImportedImage(importAiImages(app, store, uris, camera = false))
        }
    }
    val camera = rememberLauncherForActivityResult(AiTakePicture()) { captured ->
        val file = pendingCamera?.let { aiCameraFile(app, it) }
        val owned = pendingCameraOwner == store.projectId
        pendingCamera = null
        pendingCameraOwner = null
        if (!captured || file == null || busy || !owned) file?.delete()
        else perform("Сохраняем снимок") {
            try { selectImportedImage(importAiImages(app, store, listOf(aiCameraUri(app, file)), camera = true)) }
            finally { file.delete() }
        }
    }
    fun openCamera() {
        var file: File? = null
        try {
            file = newAiCameraFile(app)
            pendingCamera = file.name
            pendingCameraOwner = store.projectId
            camera.launch(aiCameraUri(app, file))
        } catch (_: Exception) {
            file?.delete()
            pendingCamera = null
            pendingCameraOwner = null
            error = "Не удалось открыть приложение камеры"
        }
    }

    val importText = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) perform("Чтение файла") {
            val raw = withContext(Dispatchers.IO) {
                val input = requireNotNull(app.contentResolver.openInputStream(uri)) { "Не удалось открыть файл" }
                val output = ByteArrayOutputStream()
                input.use { copyBounded(it, output, 1_024_000) }
                Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(output.toByteArray())).toString()
            }
            workspace.transcriptEdits[transcriptKey] = withContext(Dispatchers.Default) { parseAiTranscript(raw) }
            addTranscript = true
        }
    }
    val exportFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { uri ->
        if (uri != null) perform("Экспорт Markdown") {
            val bytes = answer.toByteArray(Charsets.UTF_8)
            withContext(Dispatchers.IO) {
                requireNotNull(app.contentResolver.openOutputStream(uri)) { "Не удалось открыть файл назначения" }.use { it.write(bytes) }
            }
            status = "Документ сохранён"
        }
    }
    CenterPage(if (researchMode) "Knowledge Studio" else mode.title,
        Modifier.imePadding().testTag("ai-workspace-${mode.name}"), onBack, onSettings, onHistory = onHistory,
        scrollKey = studioTab.name.takeIf { researchMode },
        navigation = if (researchMode) {
            { KnowledgeStudioTabs(studioTab, enabled = !busy) { studioTab = it } }
        } else null) {
        if (showSources) OutlinedButton(onClick = { picking = true }, enabled = !busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("ai-center-select")) {
            Text(if (selection.isEmpty()) "Выбрать материалы" else "Выбрано материалов · ${selection.size}")
        }
        if (mode == AiCenterMode.Recognition) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    filePickerOwner = store.projectId
                    runCatching { importImages.launch(arrayOf("image/*")) }.onFailure {
                        filePickerOwner = null
                        error = "Не удалось открыть выбор файлов"
                    }
                }, enabled = !busy && !editedAnswer && pendingCamera == null && filePickerOwner == null,
                    modifier = Modifier.weight(1f).heightIn(min = HubDimensions.TouchTarget).testTag("ai-ocr-files")) {
                    Text("Файлы")
                }
                OutlinedButton(onClick = ::openCamera, enabled = !busy && !editedAnswer && pendingCamera == null && filePickerOwner == null,
                    modifier = Modifier.weight(1f).heightIn(min = HubDimensions.TouchTarget).testTag("ai-ocr-camera")) {
                    Text("Камера")
                }
            }
            Text("Новые изображения сохраняются в медиатеку", style = HubType.Metadata, color = HubPalette.Muted)
        }
        if (scopeName != null) Text(scopeName, color = HubPalette.Muted, style = HubType.Metadata)
        if (showSources && selection.isEmpty()) Text(
            if (available.isEmpty()) "В библиотеке пока нет подходящих материалов"
            else if (mode == AiCenterMode.Research) "Выберите материалы вручную или найдите источники по вопросу"
            else "Выберите материал из библиотеки",
            color = HubPalette.Muted, fontSize = 13.sp,
        )
        if (showSources && oversizedResearchSelection) Text(
            "Выбрано ${selection.size}. Задайте вопрос, чтобы подобрать до $AiResearchSourceLimit фрагментов по этим материалам.",
            style = HubType.Body, color = HubPalette.Muted)
        if (showSources && !researchSelection) {
            if (mode == AiCenterMode.Editor) textSources.take(maxSources).forEach { source ->
                Text(source.label, color = HubPalette.Ink, style = HubType.Body, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(source.kind, color = HubPalette.Muted, style = HubType.Metadata)
            } else selection.take(maxSources).forEach {
                Text(it.readerTitle, color = HubPalette.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis, style = HubType.Metadata)
            }
        }
        if (showSources && mode.tasks.size > 1) {
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                mode.tasks.forEach { option -> CompactChip(option.label, task == option) { if (!busy) task = option } }
            }
        }
        if (mode == AiCenterMode.Recognition && only != null) {
            if (photos.size > 1) CenterAttachmentChoice("Изображение", photos.map { it.asset },
                photo?.asset?.text("id"), !busy) { photoId = it }
            if (photo != null) LocalPicture(photo.file, "Выбранное изображение", Modifier.fillMaxWidth().height(158.dp),
                fit = true, target = 440)
            else Text("Сначала сохраните изображение в приложении", color = HubPalette.Muted)
            if (task == AiCenterTask.Text && carouselSlides.size > 1) OutlinedButton(
                enabled = !busy && !editedAnswer,
                onClick = {
                    val references = carouselSlides.map { aiCenterSource(only, AiCarouselSourceKind, "", it.asset).reference() }
                    performAi("Распознаём карусель", AiJobInput(task, AiJobKind.CarouselOcr, references, recoverLocally = true)) {
                        carouselProgress = CarouselOcrProgress(0, carouselSlides.size)
                        try {
                            runCarouselOcrJob(app, store, only, carouselSlides) { carouselProgress = it }
                        } finally { carouselProgress = null }
                    }
                }, modifier = Modifier.fillMaxWidth().heightIn(min = HubDimensions.TouchTarget).testTag("ai-carousel-ocr"),
            ) {
                val ready = carouselSlides.count { only.researchScanText(it.asset) != null }
                Text(when (ready) {
                    0 -> "Распознать изображения карусели · ${carouselSlides.size}"
                    carouselSlides.size -> "Собрать текст слайдов · $ready"
                    else -> "Продолжить распознавание · $ready из ${carouselSlides.size}"
                })
            }

        }
        if (mode == AiCenterMode.Video && only != null) {
            if (videos.size > 1) CenterAttachmentChoice("Видео", videos, video?.text("id"), !busy) {
                videoId = it
                addTranscript = false
                speechOptions = false
            }
            val duration = videoDuration
            val openMark = onOpenVideoMark?.takeIf { localVideo != null && video != null }
                ?.let { open -> { time: Long ->
                    if (duration == null || time in 0 until duration) open(only.id, checkNotNull(video).text("id"), time)
                } }
            Text(listOfNotNull(only.sourceLabel(), duration?.let(::playbackTime),
                if (localVideo != null) "Исходник на устройстве" else "Доступны сохранённые данные").joinToString(" · "),
                style = HubType.Metadata, color = HubPalette.Muted)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf("Главное", "Главы", "Текст", "Кадры").forEach { tab ->
                    CompactChip(tab, videoTab == tab) { videoTab = tab }
                }
            }
            when (videoTab) {
                "Главное" -> if (localVideo != null) {
                    val preview by produceState<android.graphics.Bitmap?>(null, localVideo) {
                        value = withContext(Dispatchers.IO) { videoThumbnail(localVideo, 480) }
                    }
                    preview?.let { frame ->
                        androidx.compose.foundation.Image(frame.asImageBitmap(), "Превью видео",
                            Modifier.fillMaxWidth().height(132.dp), contentScale = androidx.compose.ui.layout.ContentScale.Fit)
                    }
                }
                "Текст" -> {
                    val recognizedSpeech = parts.flatMap { it.transcript?.cues.orEmpty() }
                        .takeIf { it.isNotEmpty() }?.let { ParsedTranscript(TranscriptFormat.PLAIN, it) }
                    val textTranscript = transcript ?: recognizedSpeech ?: index?.fragments?.filterNot { it.frame }?.takeIf { it.isNotEmpty() }
                        ?.let { speech -> ParsedTranscript(TranscriptFormat.PLAIN, speech.map { TranscriptCue(it.time, null, it.text) }) }
                    if (textTranscript == null) Text("Транскрипции пока нет", style = HubType.Body)
                    else {
                        if (transcript == null) Text("Автоматическая расшифровка. Сверьте имена и команды со звуком.",
                            style = HubType.Metadata, color = HubPalette.Muted)
                        TextButton(enabled = !busy, onClick = {
                            if (transcriptEdit == null && transcriptDraft.isBlank()) workspace.transcriptEdits[transcriptKey] = textTranscript
                            addTranscript = true
                        }) { Text("Редактировать транскрипцию") }
                        AiVideoTranscriptSection(textTranscript, openMark)
                    }
                }
                "Главы" -> {
                    val chapters = transcript?.let(::transcriptVideoChapters)
                        ?: index?.fragments?.map { part ->
                            if (part.frame && part.time != null) VideoMoment(null, listOf(AiVideoChapter(part.time, part.text, true)))
                            else VideoMoment(TranscriptCue(part.time, null, part.text), emptyList())
                        }?.topicChapters()
                        ?: parts.flatMap(AiVideoEvidence::chapters)
                    if (chapters.isNotEmpty()) Text("Фрагменты для перехода по видео", style = HubType.Metadata, color = HubPalette.Muted)
                    if (chapters.isEmpty()) Text("Для глав нужна транскрипция с таймкодами или анализ кадров", style = HubType.Body)
                    else AiVideoChapterSection(chapters, openMark)
                }
                "Кадры" -> {
                    if (localVideo == null || duration == null) Text("Для кадров нужен сохранённый видеофайл с известной продолжительностью",
                        style = HubType.Metadata, color = HubPalette.Muted)
                    else OutlinedButton(enabled = !busy && !editedAnswer, onClick = {
                        val source = aiCenterSource(only, AiVideoEvidenceKind, "", checkNotNull(video))
                        val variant = JSONObject().put("framesOnly", true).put("duration", duration)
                            .put("window", analysisIndex).put("level", videoLevel.name).toString()
                        val input = AiJobInput(AiCenterTask.Video, AiJobKind.VideoLocal, listOf(source.reference()),
                            resumeData = variant, recoverLocally = true)
                        performAi("Распознаём текст выбранных кадров", input) {
                            val outcome = analyzeFrameWindow(app, store, source, duration, analysisIndex, videoLevel)
                            outcome.result.videoEvidence.single().frames?.let { workspace.videoScans[videoEvidenceKey] = it }
                            outcome
                        }
                    }, modifier = Modifier.fillMaxWidth().heightIn(min = HubDimensions.TouchTarget)) { Text("Проверить кадры выбранного участка") }
                    val cached = index?.fragments.orEmpty().filter { it.frame }
                    if (cached.isNotEmpty() && sampledFrames.isEmpty()) {
                        Text("Сохранённые надписи · выборочные кадры", style = HubType.Metadata, color = HubPalette.Muted)
                        cached.forEach { part ->
                            part.time?.let { AiVideoTimestamp(it, true, openMark) }
                            Text(part.text, style = HubType.Body)
                        }
                    }
                    if (sampledFrames.size > 1) {
                        var section by rememberSaveable(only.id, video?.text("id"), sampledFrames.size) { mutableIntStateOf(0) }
                        val active = section.coerceIn(sampledFrames.indices)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically) {
                            HubIcon("back", "Предыдущий участок", { section = active - 1 }, enabled = active > 0)
                            Text("Участок ${active + 1} из ${sampledFrames.size}", style = HubType.Metadata)
                            HubIcon("next", "Следующий участок", { section = active + 1 }, enabled = active < sampledFrames.lastIndex)
                        }
                        key(sampledFrames[active].startMs) { AiVideoFramesSection(sampledFrames[active], openMark) }
                    } else sampledFrames.firstOrNull()?.let { AiVideoFramesSection(it, openMark) }
                }
            }
            if (index?.truncated == true) Text("В локальном индексе сохранена часть фрагментов.", style = HubType.Metadata, color = HubPalette.Muted)
            if (videoTab == "Главное") {
                if (preparedVideo != null) Text("Сохранены фрагменты видеоанализа", style = HubType.Metadata, color = HubPalette.Muted)
                else if (transcript != null) Text("Транскрипция доступна", style = HubType.Metadata, color = HubPalette.Muted)
                else if (localVideo == null) Text("Можно добавить транскрипцию или субтитры", style = HubType.Metadata, color = HubPalette.Muted)
            }
            if (videoTab == "Текст" || localVideo == null && videoTab == "Главное") {
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (transcript == null && parts.none { it.transcript != null }) {
                        TextButton(enabled = !busy, onClick = { addTranscript = true }) { Text("Вставить текст") }
                    }
                    TextButton(enabled = !busy, onClick = { importText.launch(arrayOf("*/*")) }) { Text("Импортировать субтитры") }
                }
            }
            if (localVideo != null && initialAction != MaterialAiAction.Frames && videoTab in setOf("Главное", "Текст")) {
                if (videoTab == "Главное") Button(enabled = !busy && !editedAnswer && duration != null,
                    onClick = { combinedVideo = true; speechOptions = true },
                    modifier = Modifier.fillMaxWidth().heightIn(min = HubDimensions.TouchTarget).testTag("ai-video-combined")) {
                    Text("Анализировать видео")
                }
                if (audioTrack != MaterialAudio.Absent) {
                    OutlinedButton(enabled = !busy, onClick = { combinedVideo = false; speechOptions = true },
                        modifier = Modifier.fillMaxWidth()) { Text("Распознать речь на устройстве") }
                }
            }
            if (videoTab == "Главное" && transcript != null && preparedVideo == null && transcript.cues.any { it.startMs != null }) {
                OutlinedButton(enabled = !busy && !editedAnswer, onClick = {
                    val source = aiCenterSource(only, "Транскрипция", formatCenterTranscript(transcript), video)
                    showResult(AiCenterResult(task, localTranscriptOutline(transcript), listOf(source), "По таймкодам"))
                }, modifier = Modifier.fillMaxWidth()) { Text("Список таймкодов") }
            }
        }
        if (task.acceptsParameter && (showDialogue || researchMode && showSources)) {
            OutlinedTextField(parameter, {
                parameter = recoveryAiPrefix(it, 400)
                error = null
            }, Modifier.fillMaxWidth().testTag("ai-center-parameter"), enabled = !busy,
                label = { Text(when (task) {
                    AiCenterTask.Translation -> "Язык перевода"
                    AiCenterTask.Compare -> "Вопрос для сравнения"
                    AiCenterTask.ResearchAnswer -> "Вопрос по источникам"
                    else -> "Цель или задача"
                }) }, maxLines = 3)
        }
        if (researchMode && (showSources || showDialogue && (researchNeedsRefresh || selection.size < minSources))) {
            if (showSources) Text("Подходящих материалов · ${available.size}", style = HubType.Metadata, color = HubPalette.Muted)
            if (researchNeedsRefresh) Text("Вопрос изменился. Подберите источники для нового запроса.", style = HubType.Body)
            OutlinedButton(onClick = {
                val question = parameter
                val selectedSet = visibleSelection.mapTo(hashSetOf(), LibraryEntry::id)
                val allowed = available.asSequence().map(LibraryEntry::id)
                    .filter { selectedSet.isEmpty() || it in selectedSet }.toSet()
                performAi("Ищем источники на устройстве", AiJobInput(task, AiJobKind.Research, emptyList(), question,
                    materialIds = allowed.toList(), recoverLocally = true), onFinished = { output ->
                    val found = output.result.sources
                    workspace.researchSelections[task] = StudioSourceSelection(question.trim(), found)
                    if (found.size < minSources) {
                        error = if (found.isEmpty()) "Подходящих источников нет. Уточните вопрос или выберите материал вручную."
                            else "Для сравнения нужен ещё один источник."
                    }
                }) { runResearchJob(store, question, allowed, task) }
            }, enabled = !busy && !editedAnswer && available.size >= minSources && researchTerms(parameter).isNotEmpty(),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("ai-research-find")) {
                Text(if (researchNeedsRefresh) "Подобрать заново" else "Подобрать источники")
            }
            if (researchSources.isNotEmpty() && showSources) {
                Text("Выберите фрагменты для запроса. Поиск выполнен на устройстве.",
                    style = HubType.Metadata, color = HubPalette.Muted)
                researchSources.filter { it.id in byId }.forEach { source ->
                    AiResearchMaterialRow(byId[source.id], source, store, source.id !in excludedResearchIds, !busy) {
                        val nextExcluded = if (source.id in excludedResearchIds) excludedResearchIds - source.id
                            else excludedResearchIds + source.id
                        preparedResearch?.let { workspace.researchSelections[task] = it.copy(excludedIds = nextExcluded) }
                    }
                }
            }
        }
        val localOcr = mode == AiCenterMode.Recognition && task == AiCenterTask.Text
        val enabled = !oversizedResearchSelection && selection.size >= minSources && (mode != AiCenterMode.Video || transcript != null || preparedVideo != null)
            && (mode != AiCenterMode.Recognition || photo != null)
            && (task !in setOf(AiCenterTask.Translation, AiCenterTask.ResearchAnswer) || parameter.isNotBlank())
        if (localOcr) Button(onClick = {
            val target = photo ?: return@Button
            val source = aiCenterSource(target.entry, "Изображение", "", target.asset)
            if (savedPhotoOcr) perform("Открываем сохранённый текст") {
                val ocr = recognizeMaterialPhoto(store, source.id, source.attachmentId, source.sha256, useActiveRegion = true) {
                    error("Сохранённый текст больше недоступен. Выберите изображение заново.")
                }
                val output = photoOcrResult(task, source, ocr)
                if (draft.result?.text != output.text) showResult(output)
            } else performAi("Распознаём текст", AiJobInput(task, AiJobKind.PhotoOcr, listOf(source.reference()), recoverLocally = true)) {
                runPhotoOcrJob(app, store, task, source)
            }
        }, enabled = photo != null && !busy && !editedAnswer, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(if (savedPhotoOcr) "Открыть распознанный текст" else "Распознать на устройстве")
        }
        val routeBlocker = session.routeBlocker(mode == AiCenterMode.Recognition)
        val needsSetup = routeBlocker != null || !canSend
        if (researchMode && showSources) {
            Button(onClick = { studioTab = KnowledgeStudioTab.Dialogue },
                enabled = !busy && !oversizedResearchSelection && selection.size >= minSources,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("ai-studio-dialogue")) {
                Text("К диалогу")
            }
        }
        if (researchMode && showDialogue) {
            Text("Источников для запроса · ${selection.size}", style = HubType.Metadata, color = HubPalette.Muted)
            if (selection.size < minSources && !researchNeedsRefresh) {
                TextButton(enabled = !busy, onClick = { studioTab = KnowledgeStudioTab.Sources }) { Text("Выбрать материалы") }
            }
        }
        val showCloud = showDialogue && (mode != AiCenterMode.Video || videoTab == "Главное" && enabled)
        if (showCloud) Button(onClick = { if (needsSetup) onSettings() else openRequest() },
            enabled = (needsSetup || enabled && !editedAnswer) && !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("ai-center-run")) {
            Text(when {
                needsSetup -> "Настройки AI"
                localOcr -> "Распознать с моделью"
                mode == AiCenterMode.Video -> "Сделать конспект с моделью"
                else -> "Продолжить с моделью"
            })
        }
        if (showCloud && routeBlocker != null) Text(routeBlocker, color = HubPalette.Muted, fontSize = 13.sp)
        if (busy) {
            val progress = carouselProgress
            if (progress == null) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(action, color = HubPalette.Muted, fontSize = 13.sp)
            } else {
                LinearProgressIndicator(progress = { progress.inspected.toFloat() / progress.total }, modifier = Modifier.fillMaxWidth())
                Text("$action · ${progress.inspected} из ${progress.total}", color = HubPalette.Muted, fontSize = 13.sp)
            }
            if (action !in setOf("Сохранение заметки", "Экспорт Markdown")) TextButton(onClick = ::cancelAiOrOperation) { Text("Отменить") }
        }
        error?.let { Text(it, color = HubPalette.Danger) }
        status?.let { Text(it, color = HubPalette.Accent) }
        if (researchMode && showResults && result == null) {
            HubScreenState("document", "Для текущего вопроса ответа пока нет")
            TextButton(enabled = !busy, onClick = { studioTab = KnowledgeStudioTab.Dialogue }) { Text("К диалогу") }
        }
        if (showResults && (mode != AiCenterMode.Video || videoTab == "Главное"))
            result?.let { output ->
            HorizontalDivider(color = HubPalette.Border)
            if (researchMode && answerKey.parameter.isNotBlank()) {
                Text(answerKey.parameter, style = HubType.Section, modifier = Modifier.testTag("ai-result-question"))
            } else Text("Результат", style = HubType.Section)
            if (output.task == AiCenterTask.Video && output.sources.none { it.kind == AiVideoEvidenceKind } &&
                output.sources.isNotEmpty()) Text(
                if (output.sources.any(AiCenterSource::truncated)) "Источник · фрагмент транскрипции"
                else "Источник · доступная транскрипция", style = HubType.Metadata, color = HubPalette.Muted)
            if (!editResult) {
                AiResultView(output, answer, visibleEntries, onOpenSaved, onOpenCitation, onOpenPage, Modifier.testTag("ai-center-result"), onLink = { openAiResultLink(app, it) })
                val source = output.sources.firstOrNull { it.kind == AiVideoEvidenceKind }
                if (onOpenVideoMark != null && localVideo != null && source != null && source.videoMarks.isNotEmpty()) {
                    VideoReferenceMarks(source.videoMarks) { mark -> onOpenVideoMark(source.id, source.attachmentId, mark.timeMs) }
                }
            } else OutlinedTextField(answer, { draft.answer = recoveryAiPrefix(it, AiCenterAnswerLimit) },
                Modifier.fillMaxWidth().testTag("ai-center-result"), enabled = !busy, label = { Text("Текст результата") }, minLines = 5)
            if (editedAnswer) TextButton(onClick = { discardAnswer = true }, enabled = !busy) { Text("Сбросить правки результата") }
            if (editResult && output.task.usesResearchCitations) AiResultCitations(output, answer, visibleEntries, onOpenSaved, onOpenCitation, onOpenPage)
            else if (!output.task.usesResearchCitations) output.sources.forEachIndexed { index, source ->
                Text("[${index + 1}] ${source.label}", color = HubPalette.Muted, fontSize = 13.sp)
            }
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                HubIcon("edit", if (editResult) "Завершить редактирование" else "Редактировать результат",
                    { editResult = !editResult }, enabled = !busy)
                HubIcon("copy", "Копировать результат", { copyAiResult(app, answer) }, enabled = answer.isNotBlank() && !busy)
                HubIcon("share", "Поделиться результатом", { shareAiResult(app, answer) }, enabled = answer.isNotBlank() && !busy)
                TextButton(enabled = answer.isNotBlank() && !busy, onClick = { exportFile.launch("ai-result.md") }) { Text("Скачать Markdown") }
            }
            AiResultDetails(output.engine)
            Button(enabled = answer.isNotBlank() && output.sources.isNotEmpty() && !busy, onClick = {
                val saved = draft.savedId
                val latest = saved?.let { id -> store.entries.value.firstOrNull { it.id == id } }
                val unchanged = latest != null && !latest.hasReaderBodyOverride && latest.aiNoteText() == draft.savedAiText
                if (canUpdateNote && !unchanged) status = "Заметка изменилась. Можно сохранить отдельную копию."
                else if (unchanged && draft.savedAnswer == answer) onOpenSaved(checkNotNull(saved))
                else {
                    val text = answer
                    val jobId = draft.jobId
                    val originalText = recoveryAiPrefix(output.text, AiCenterAnswerLimit)
                    perform("Сохранение заметки") {
                        if (saved == null && text == originalText && journalJob != null && journalJob.result?.text == text) {
                            onOpenSaved(store.aiJobs.saveResultNote(journalJob.id))
                        } else {
                            val (savedId, savedAiText) = withContext(Dispatchers.IO) {
                                synchronized(store) {
                                    val id = store.saveAiCenterResult(output, text, saved.takeIf { unchanged },
                                        expectedAiText = draft.savedAiText)
                                    id to store.find(id)?.aiNoteText()
                                }
                            }
                            draft.savedId = savedId
                            draft.savedAiText = savedAiText
                            draft.savedAnswer = text
                            if (journalNote == null || journalNote.id == saved) jobId?.let { store.aiJobs.attachNote(it, savedId) }
                            status = if (saved != null && !unchanged || journalNote != null && journalNote.id != saved) {
                                "Сохранена отдельная заметка в теме AI"
                            } else "Заметка сохранена в теме AI"
                        }
                    }
                }
            }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(when {
                    draft.savedId == null && journalNote != null && editedAnswer -> "Сохранить отдельную заметку"
                    draft.savedId == null && journalNote != null -> "Открыть заметку"
                    draft.savedId == null -> "Сохранить заметку"
                    !canUpdateNote -> "Сохранить отдельную заметку"
                    draft.savedAnswer != answer -> "Сохранить изменения"
                    else -> "Открыть заметку"
                })
            }
        }
    }
    if (discardAnswer) AlertDialog(onDismissRequest = { discardAnswer = false }, title = { Text("Сбросить правки результата?") },
        text = { Text("Вернётся последний сохранённый текст или исходный ответ.") },
        confirmButton = { TextButton(onClick = {
            draft.answer = draft.savedAnswer ?: recoveryAiPrefix(draft.result?.text.orEmpty(), AiCenterAnswerLimit)
            discardAnswer = false
        }) { Text("Сбросить") } },
        dismissButton = { TextButton(onClick = { discardAnswer = false }) { Text("Отмена") } })
    if (picking) CenterSourcePicker(available, selected, if (researchMode) available.size else maxSources, { picking = false }) { next ->
        if (next == selected && (researchNeedsRefresh || researchSelection && selection.size < minSources)) {
            workspace.researchSelections.remove(task)
        }
        if (next != selected) {
            mode.tasks.forEach(workspace.researchSelections::remove)
            selected = next
            photoId = null
            videoId = null
            addTranscript = false
            speechOptions = false
        }
        picking = false
    }
    if (addTranscript && only != null) {
        RecoverySheet(onDismiss = { if (!busy) addTranscript = false }, busy = busy) {
            Column(Modifier.fillMaxWidth().imePadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                RecoverySheetHeader("Транскрипция", "Закрыть транскрипцию", { addTranscript = false }, busy)
                if (transcriptEdit != null) AiTranscriptEditor(transcriptEdit, !busy) { index, value ->
                    val cues = transcriptEdit.cues.toMutableList()
                    cues[index] = cues[index].copy(text = recoveryAiPrefix(value, 20_000), reviewWords = emptyList())
                    workspace.transcriptEdits[transcriptKey] = transcriptEdit.copy(cues = cues)
                } else OutlinedTextField(transcriptDraft, { value ->
                    if (value.isEmpty()) workspace.transcripts.remove(transcriptKey)
                    else workspace.transcripts[transcriptKey] = recoveryAiPrefix(value, 256_000)
                }, Modifier.fillMaxWidth(),
                    enabled = !busy, label = { Text("Текст, SRT или WebVTT") }, minLines = 5, maxLines = 10)
                error?.let { Text(it, color = HubPalette.Danger) }
                Button(enabled = (transcriptDraft.isNotBlank() || transcriptEdit?.cues?.any { it.text.isNotBlank() } == true) && !busy, onClick = {
                    val raw = transcriptDraft
                    perform("Сохранение транскрипции") {
                        withContext(Dispatchers.IO) {
                            val parsed = transcriptEdit?.let { it.copy(cues = it.cues.filter { cue -> cue.text.isNotBlank() }) }
                                ?: parseAiTranscript(raw)
                            check(store.saveVideoTranscript(only.id, video?.text("id"), video?.text("sha256"), parsed, only.url)) {
                                "Видео изменилось или стало недоступно"
                            }
                        }
                        addTranscript = false
                        workspace.transcripts.remove(transcriptKey)
                        workspace.transcriptEdits.remove(transcriptKey)
                        videoTab = "Текст"
                        status = "Транскрипция сохранена"
                    }
                }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Сохранить транскрипцию") }
                Spacer(Modifier.height(8.dp))
            }
        }
    }
    if (speechOptions && only != null && video != null && localVideo != null &&
        (combinedVideo || audioTrack != MaterialAudio.Absent)) {
        val language = speechLanguage
        val installed = localSpeechModelInstalled(app, language)
        val skipSpeech = combinedVideo && videoLevel == AiVideoLevel.Quick
        RecoverySheet(onDismiss = { if (!busy) speechOptions = false }, busy = busy) {
            Column(Modifier.fillMaxWidth().imePadding().navigationBarsPadding().padding(horizontal = 16.dp)) {
                RecoverySheetHeader(if (combinedVideo) "Видеоанализ" else "Распознавание речи",
                    "Закрыть распознавание", { speechOptions = false }, busy)
                Column(
                    Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(if (combinedVideo) "Видео обрабатывается на устройстве. Кадры проверяются выборочно."
                        else "Первые 3 минуты видео. Распознавание выполняется на устройстве.", color = HubPalette.Muted)
                    if (combinedVideo) {
                        @OptIn(ExperimentalLayoutApi::class)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AiVideoLevel.entries.forEach { level ->
                                FilterChip(selected = level == videoLevel, enabled = !busy,
                                    onClick = { videoLevel = level }, label = { Text(level.label) },
                                    modifier = Modifier.testTag("ai-video-level-${level.name}"))
                            }
                        }
                        Text(videoLevel.summary, style = HubType.Metadata, color = HubPalette.Muted)
                    }
                    if (combinedVideo && videoWindows > 1) {
                        val window = aiVideoWindow(checkNotNull(videoDuration), analysisIndex)
                        Text("Участок ${analysisIndex + 1} из $videoWindows · ${playbackTime(window.startMs)}–${playbackTime(window.endMs)}",
                            modifier = Modifier.testTag("ai-video-window"), color = HubPalette.Muted)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { windowIndex = analysisIndex - 1 },
                                enabled = !busy && analysisIndex > 0,
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Назад") }
                            OutlinedButton(onClick = { windowIndex = analysisIndex + 1 },
                                enabled = !busy && analysisIndex + 1 < videoWindows,
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Далее") }
                        }
                    }
                    if (combinedVideo && videoWindows in 2..AiWholeVideoWindowLimit && (skipSpeech || installed)) {
                        OutlinedButton(onClick = {
                            val duration = checkNotNull(videoDuration)
                            val source = aiCenterSource(only, AiVideoEvidenceKind, "", video)
                            val variant = JSONObject().put("language", language.name).put("level", videoLevel.name)
                                .put("window", 0).put("duration", duration).put("whole", true).toString()
                            val input = AiJobInput(task, AiJobKind.VideoLocal, listOf(source.reference()), resumeData = variant,
                                recoverLocally = true)
                            analyzeWholeVideo(input, source, duration, language)
                        }, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                            Text("Анализировать всё видео")
                        }
                    }
                    if (combinedVideo && videoWindows > AiWholeVideoWindowLimit) {
                        Text("Полный анализ доступен для видео до 60 минут. Для этого файла выберите участок.",
                            style = HubType.Metadata, color = HubPalette.Muted)
                    }
                    if (!skipSpeech) {
                        @OptIn(ExperimentalLayoutApi::class)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (option in LocalSpeechLanguage.entries) {
                                FilterChip(selected = option == language, enabled = !busy,
                                    onClick = { speechLanguage = option }, label = { Text(option.label) })
                            }
                        }
                        if (!installed) Text("Для первого запуска нужна модель языка · ${language.bytes / 1_000_000} МБ",
                            fontSize = 13.sp, color = HubPalette.Muted)
                    }
                    if (!combinedVideo) {
                        val automatic = speechAuto == language.name
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Switch(checked = automatic, enabled = !busy && (installed || automatic), onCheckedChange = { enable ->
                                speechAuto = language.name.takeIf { enable }
                                speechPrefs.edit().putString("instagram-speech-language", speechAuto).apply()
                            }, modifier = Modifier.testTag("auto-instagram-speech"))
                            Text(if (installed || automatic) "Автоматически уточнять темы Instagram"
                                else "Автоклассификация станет доступна после установки модели", fontSize = 13.sp)
                        }
                        if (installed || automatic) Text("При загрузке видео без темы анализируются первые 45 секунд. Аудио остаётся на устройстве. Текст этой проверки не сохраняется.",
                            fontSize = 13.sp, color = HubPalette.Muted)
                    }
                    error?.let { Text(it, color = HubPalette.Danger) }
                }
                if (busy) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(action, Modifier.weight(1f), color = HubPalette.Muted)
                        TextButton(onClick = ::cancelAiOrOperation) { Text("Отмена") }
                    }
                } else {
                    Button(modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), onClick = {
                        val stage = if (skipSpeech) "Распознаём кадры" else if (installed) "Распознаём речь" else "Загружаем модель речи"
                        val source = aiCenterSource(only, AiVideoEvidenceKind, "", video)
                        if (combinedVideo) {
                            val duration = videoDuration ?: return@Button
                            val variant = JSONObject().put("language", language.name).put("level", videoLevel.name)
                                .put("window", analysisIndex).put("duration", duration).toString()
                            val input = AiJobInput(task, AiJobKind.VideoLocal, listOf(source.reference()), resumeData = variant,
                                recoverLocally = installed || skipSpeech)
                            performAi(stage, input) {
                                val (entry, asset, file) = currentAiJobVideo(store, source)
                                val output = inspectLocalAiVideo(app, file, duration, language,
                                    windowIndex = analysisIndex, onStage = { action = it }, level = videoLevel) {
                                    if (!installed) {
                                        installLocalSpeechModel(app, language) { stage ->
                                            withContext(Dispatchers.Main) { action = stage.label }
                                        }
                                    }
                                }
                                output.frames?.let { workspace.videoScans[videoEvidenceKey] = it }
                                    ?: workspace.videoScans.remove(videoEvidenceKey)
                                speechOptions = false
                                videoTab = "Главное"
                                aiJobVideoOutcome(entry, asset, output)
                            }
                        } else {
                            perform(stage) {
                                val file = withContext(Dispatchers.IO) { store.usableVideoFile(video, verifySha256 = true) }
                                    ?: error("Файл видео недоступен или повреждён")
                                if (!installed) installLocalSpeechModel(app, language) { stage ->
                                    withContext(Dispatchers.Main) { action = stage.label }
                                }
                                action = "Распознаём речь"
                                val result = try { transcribeLocalVideo(app, file, language, splitForReview = true) }
                                catch (_: kotlinx.coroutines.TimeoutCancellationException) { error("Распознавание заняло слишком много времени") }
                                catch (_: LinkageError) { error("Распознавание речи недоступно на этом устройстве") }
                                workspace.transcriptEdits[transcriptKey] = result
                                speechOptions = false
                                addTranscript = true
                            }
                        }
                    }) { Text(if (skipSpeech || installed) "Распознать" else "Скачать модель и распознать") }
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }
    request?.let { pending ->
        var expanded by remember(pending) { mutableStateOf(setOf<Int>()) }
        AlertDialog(onDismissRequest = { request = null }, title = { Text("Отправить в ${pending.config.provider.label}?") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    AiModelRouteConsent(pending.route)
                    Text(if (pending.photo != null) "Отправится выбранное изображение и команда «${pending.task.label}»."
                        else if (pending.task == AiCenterTask.Video) "Отправится распознанный текст. Файл видео, аудио и изображения кадров не отправляются."
                        else "Отправятся названия и фрагменты текста, включая ссылки внутри них. История чата не прикладывается.")
                    if (pending.photo != null) {
                        LocalPicture(pending.photo.file, "Изображение для отправки", Modifier.fillMaxWidth().height(132.dp), fit = true)
                    } else {
                        Text("${pending.sources.sumOf { it.excerpt.length }} символов из материалов", color = HubPalette.Muted)
                        if (pending.parameter.isNotBlank()) Text("Дополнение · ${pending.parameter.trim()}")
                    }
                    pending.sources.forEachIndexed { index, source ->
                        Text(source.title, fontWeight = FontWeight.SemiBold)
                        if (source.excerptStart != null || pending.task == AiCenterTask.Video) {
                            Text("${source.kind} · ${source.excerpt.length} символов", color = HubPalette.Muted)
                        } else if (source.truncated) Text("Отрывок · первые ${source.excerpt.length} символов")
                        if (source.excerpt.length > 160) TextButton(onClick = {
                            expanded = if (index in expanded) expanded - index else expanded + index
                        }, modifier = Modifier.testTag("ai-confirm-source-$index")) {
                            Text(if (index in expanded) "Свернуть текст" else "Показать весь отправляемый текст")
                        }
                        if (source.excerpt.isNotBlank()) SelectionContainer {
                            Text(if (index in expanded || source.excerpt.length <= 160) source.excerpt
                                else recoveryAiPrefix(source.excerpt, 160) + "…", fontSize = 13.sp)
                        }
                    }
                    if (!pending.route.automatic) Text(pending.config.provider.tariffFor(pending.config.model), color = HubPalette.Muted)
                }
            },
            confirmButton = { TextButton(onClick = {
                request = null
                performAi("Ждём ответ модели", pending.jobInput()) {
                    executeCenterRequest(app.applicationContext, store, pending)
                }
            }, modifier = Modifier.testTag("ai-center-confirm")) { Text("Отправить") } },
            dismissButton = { TextButton(onClick = { request = null }) { Text("Отмена") } })
    }
}

private fun centerVideo(entry: LibraryEntry) = entry.content.firstOrNull { it.text("mimeType").startsWith("video/") }
private fun videoLink(entry: LibraryEntry) = youtubeVideoId(entry.url) != null ||
    instagramPostIdentity(entry.url)?.first in setOf("reel", "tv")

@Composable
private fun CenterAttachmentChoice(label: String, assets: List<JSONObject>, id: String?, enabled: Boolean, onSelect: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
            Text("$label · ${assets.indexOfFirst { it.text("id") == id } + 1} из ${assets.size}")
        }
        HubMenu(open, { open = false }) {
            assets.forEachIndexed { index, asset ->
                DropdownMenuItem(text = { Text("$label ${index + 1}") }, onClick = { onSelect(asset.text("id")); open = false })
            }
        }
    }
}

@Composable
internal fun CenterSourcePicker(
    entries: List<LibraryEntry>,
    selected: List<String>,
    limit: Int,
    onClose: () -> Unit,
    onConfirm: (List<String>) -> Unit,
) {
    var chosen by rememberSaveable { mutableStateOf(selected) }
    var query by rememberSaveable { mutableStateOf("") }
    val matches = remember(entries, query) {
        val search = query.trim()
        entries.filter { search.isEmpty() || it.readerTitle.contains(search, true) ||
            it.topic.contains(search, true) || it.sourceLabel().contains(search, true) }
    }
    PostActionSheet("Материалы для AI", onClose) {
        OutlinedTextField(query, { query = it.take(160) }, Modifier.fillMaxWidth(),
            label = { Text("Поиск по названию, теме или источнику") }, singleLine = true)
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 280.dp)) {
            items(matches, key = LibraryEntry::id) { entry ->
                CollectionCheck(entry.readerTitle, entry.id in chosen, entry.id in chosen || limit == 1 || chosen.size < limit) { checked ->
                    chosen = if (!checked) chosen - entry.id else if (limit == 1) listOf(entry.id) else chosen + entry.id
                }
            }
            if (matches.isEmpty()) item { Text("Подходящих материалов нет", Modifier.padding(8.dp), color = HubPalette.Muted) }
        }
        Button(onClick = { onConfirm(chosen) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Готово") }
    }
}
