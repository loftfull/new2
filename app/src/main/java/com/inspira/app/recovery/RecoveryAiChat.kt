package com.inspira.app.recovery

import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.findViewTreeViewModelStoreOwner
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class RecoveryAiChatSession(
    private val settings: RecoveryAiSettings,
    private val client: RecoveryAiClient,
    private val scope: CoroutineScope,
    private val historyStore: AiChatHistoryStore? = null,
    private val jobs: AiJobStore? = null,
) {
    private val ai = RecoveryAiOrchestrator(settings, client)
    val workspaceDrafts = AiWorkspaceDrafts()
    var config by mutableStateOf(settings.config())
        private set
    var hasCredential by mutableStateOf(settings.hasCredential(config))
        private set
    var automaticTextModel by mutableStateOf(settings.autoOpenRouter())
        private set
    var executionRules by mutableStateOf(settings.rules())
        private set
    var draft by mutableStateOf(TextFieldValue())
    var attachment by mutableStateOf<RecoveryChatAttachment?>(null)
    var turns by mutableStateOf(emptyList<RecoveryAiTurn>())
        private set
    var pending by mutableStateOf<RecoveryChatRequest?>(null)
        private set
    var stopped by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    private var active: Job? = null
    private var connectionRevision = settings.connectionRevision()

    private data class ScopeConversation(
        val turns: List<RecoveryAiTurn>,
        val attachment: RecoveryChatAttachment?,
        val draft: TextFieldValue,
    )
    private val scopedConversations = linkedMapOf<String, ScopeConversation>()
    private var conversationScope = "library"
    // A result from a previous process or a different conversation must never fill this draft.
    var voiceDraftOwner by mutableStateOf(java.util.UUID.randomUUID().toString())
        private set
    var historyRecommendationsEnabled by mutableStateOf(historyStore?.recommendationsEnabled ?: true)
        private set
    var dismissedRecommendations by mutableStateOf(historyStore?.dismissedRecommendations.orEmpty())
        private set

    fun dismissRecommendation(id: String) {
        dismissedRecommendations = (dismissedRecommendations - id + id).toList().takeLast(100).toSet()
        historyStore?.dismissedRecommendations = dismissedRecommendations
    }

    var history by mutableStateOf(emptyList<AiChatHistoryEntry>())
        private set
    var historyError by mutableStateOf(false)
        private set
    private var historyReady = historyStore == null
    private var historyWrite: Job? = null

    init {
        if (historyStore != null) scope.launch {
            val stored = withContext(Dispatchers.IO) { historyStore.read() }
            history = (history + stored).distinctBy(AiChatHistoryEntry::scope).take(12)
            historyReady = true
            if (turns.isEmpty() && pending == null) turns = history.firstOrNull { it.scope == conversationScope }?.turns.orEmpty()
            if (turns.isNotEmpty()) recordConversation(history.firstOrNull { it.scope == conversationScope }?.title)
        }
    }

    fun recordConversation(title: String? = null) {
        val entries = history.filterNot { it.scope == conversationScope }
        val label = title?.trim()?.takeIf(String::isNotBlank) ?: turns.firstOrNull()?.question ?: "Диалог"
        history = if (turns.isEmpty()) entries else (listOf(AiChatHistoryEntry(conversationScope,
            recoveryAiPrefix(label, 160), turns.takeLast(20))) + entries).take(12)
        if (historyReady && historyStore != null) {
            val snapshot = history
            val previous = historyWrite
            historyWrite = scope.launch {
                previous?.join()
                withContext(Dispatchers.IO) {
                    runCatching { historyStore.write(snapshot) }.isSuccess
                }.also { written -> historyError = !written }
            }
        }
    }

    fun rateTurn(id: String, helpful: Boolean?) {
        if (turns.none { it.id == id && it.provider == RecoveryAiProvider.OpenRouter && it.requestedModel != null }) return
        turns = turns.map { if (it.id == id) it.copy(helpful = helpful) else it }
        recordConversation(history.firstOrNull { it.scope == conversationScope }?.title)
    }

    fun isConversationScope(scope: String): Boolean = conversationScope == scope

    fun toggleHistoryRecommendations() {
        historyRecommendationsEnabled = !historyRecommendationsEnabled
        historyStore?.recommendationsEnabled = historyRecommendationsEnabled
    }

    fun selectConversationScope(next: String, carryDraft: Boolean = true) {
        if (next == conversationScope || pending != null) return
        scopedConversations[conversationScope] = ScopeConversation(turns, attachment, draft)
        conversationScope = next
        voiceDraftOwner = java.util.UUID.randomUUID().toString()
        val restored = scopedConversations.remove(next)
        if (scopedConversations.size > 12) scopedConversations.remove(scopedConversations.keys.first())
        turns = restored?.turns ?: history.firstOrNull { it.scope == next }?.turns.orEmpty()
        attachment = restored?.attachment
        draft = restored?.draft ?: if (carryDraft) draft else TextFieldValue()
        error = null
        stopped = false
    }

    fun savedConfig(provider: RecoveryAiProvider) = settings.config(provider)
    fun hasSavedCredential(config: RecoveryAiConfig) = settings.hasCredential(config)
    fun lastConnectionCheck(provider: RecoveryAiProvider) = settings.lastCheck(provider)
    fun modelPinned(provider: RecoveryAiProvider) = settings.modelPinned(provider)
    val acrossConnectionsEnabled: Boolean
        get() = executionRules.chooseAcrossConnections && executionRules.allowsCloud && !settings.modelPinned(config.provider)

    fun routeBlocker(image: Boolean, requireZeroPrice: Boolean = false): String? =
        settings.routeBlocker(config, image, allowAcrossConnections = true, requireZeroPrice = requireZeroPrice)

    fun prepareRequest(chosen: RecoveryAiConfig, question: String, attached: RecoveryChatAttachment?,
        retainAttachment: Boolean = false, references: List<AiCenterSource> = emptyList(), indexedSources: Boolean = false,
        action: MaterialAiAction? = null, includeHistory: Boolean = true, requireZeroPrice: Boolean = false): RecoveryChatRequest {
        val history = if (includeHistory) aiChatHistory(turns) else emptyList()
        val text = if (attached is RecoveryChatAttachment.Photo) null else {
            aiChatPayload(chosen, question, history, (attached as? RecoveryChatAttachment.Source)?.context,
                action = action, indexedSources = indexedSources)
        }
        val imageContext = if (attached is RecoveryChatAttachment.Photo && (chosen.provider == RecoveryAiProvider.OpenRouter || acrossConnectionsEnabled)) {
            val conversationBytes = history.sumOf {
                it.question.toByteArray(Charsets.UTF_8).size.toLong() + it.answer.toByteArray(Charsets.UTF_8).size
            } + question.toByteArray(Charsets.UTF_8).size
            conversationBytes + (attached.evidence?.excerpt()?.toByteArray()?.size ?: 0) + AiReplyTokenLimit + 8_192
        } else null
        val ratings = aiChatQualityScores(this.history, attached is RecoveryChatAttachment.Photo, action)
        return RecoveryChatRequest(settings.prepareRoute(chosen, text, imageContext, allowAcrossConnections = true,
            qualityScores = ratings, requireZeroPrice = requireZeroPrice),
            question, attached, history, retainAttachment, references, indexedSources, action, includeHistory)
    }

    fun reloadSettings() {
        val saved = settings.config()
        val revision = settings.connectionRevision()
        if (saved != config || revision != connectionRevision) {
            active?.cancel()
            turns = emptyList()
            scopedConversations.clear()
            stopped = false
            error = null
        }
        config = saved
        connectionRevision = revision
        hasCredential = settings.hasCredential(saved)
        automaticTextModel = settings.autoOpenRouter()
        executionRules = settings.rules()
    }

    suspend fun save(
        newConfig: RecoveryAiConfig, replacement: String, erase: Boolean, autoText: Boolean? = null,
        rules: AiExecutionRules? = null, pinned: Boolean? = null, makeActive: Boolean = true,
    ) {
        withContext(Dispatchers.IO) {
            settings.save(newConfig, replacement, erase, autoText, rules, pinned, makeActive)
        }
        reloadSettings()
        error = null
    }

    fun clear() {
        if (pending != null) return
        turns = emptyList()
        error = null
        stopped = false
    }

    fun startNewConversation() {
        if (pending != null) return
        voiceDraftOwner = java.util.UUID.randomUUID().toString()
        val current = history.firstOrNull { it.scope == conversationScope }
        if (current != null) history = history.map { entry ->
            if (entry.scope == conversationScope) entry.copy(scope = "archive:${java.util.UUID.randomUUID()}") else entry
        }
        clear()
        draft = TextFieldValue()
        recordConversation()
    }

    fun prepareConnectionProbe(chosen: RecoveryAiConfig): AiModelRoute? {
        if (config != chosen || chosen.provider != RecoveryAiProvider.OpenRouter || !executionRules.allowsCloud) return null
        return AiModelRoute(chosen, settings.connectionRevision(), frozenText = aiConnectionProbe(chosen).toString(),
            enforceZeroPrice = true)
    }

    suspend fun testConnection(route: AiModelRoute) {
        try {
            ai.execute(route, ::aiConnectionProbe)
        } catch (problem: RecoveryAiServiceException) {
            withContext(Dispatchers.IO) {
                settings.recordCheck(route, AiConnectionCheckStatus.forFailure(problem.status))
            }
            throw problem
        }
        withContext(Dispatchers.IO) { settings.recordCheck(route, AiConnectionCheckStatus.Verified) }
    }

    suspend fun refreshOpenRouterCatalog(): OpenRouterCatalog = client.openRouterFreeCatalog()

    fun send(request: RecoveryChatRequest, verifySource: () -> Unit = {}) {
        if (pending != null || request.config != config || config.error != null) return
        val chosen = request.route.primary
        val question = request.question
        val attached = request.attachment
        val source = (attached as? RecoveryChatAttachment.Source)?.context ?: (attached as? RecoveryChatAttachment.Photo)?.evidence
        val photo = attached as? RecoveryChatAttachment.Photo
        if (photo != null && (!chosen.supportsChatVision || chosen.provider == RecoveryAiProvider.OpenRouter && !request.route.requiresImage)) return
        pending = request
        error = null
        stopped = false
        active = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                // Ordinary dialogue remains private in its own history. The queue records status and provenance, with no prompt or reply.
                var answer: AiRoutedAnswer? = null
                val work: suspend () -> AiJobOutcome = {
                    val response = withContext(Dispatchers.Default) {
                        ai.execute(request.route, { target -> aiChatPayload(target, question, request.history, source, photo?.jpeg, request.action, request.indexedSources) },
                            verifyOwner = verifySource)
                    }
                    answer = response
                    AiJobOutcome(AiCenterResult(AiCenterTask.ResearchAnswer, "", emptyList(), ""),
                        executionInfo = request.route.jobExecutionInfo(response))
                }
                val input = AiJobInput(AiCenterTask.ResearchAnswer, AiJobKind.Chat, request.references.map(AiCenterSource::reference),
                    destination = chosen.provider.label)
                if (jobs == null) work() else jobs.execute(input, work)
                val response = checkNotNull(answer)
                val verified = if (request.indexedSources) auditResearchClaims(response.text, request.references).markdown else response.text
                turns = (turns + RecoveryAiTurn(question, verified, source?.copy(text = ""), photo?.title,
                    response.requestedModel, request.references.map { it.copy(excerpt = "") }, request.indexedSources,
                    action = request.action, provider = chosen.provider)).takeLast(50)
                recordConversation(request.attachment?.title)
                draft = TextFieldValue()
                if (!request.retainAttachment) attachment = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: RecoveryAiServiceException) {
                error = failure.message
            } catch (_: Exception) {
                error = "Не удалось отправить запрос. Проверьте настройки и сеть."
            } finally {
                pending = null
            }
        }
    }

    fun cancel() {
        if (pending == null) return
        stopped = true
        active?.cancel()
    }
}

internal val RecoveryAiConfig.supportsChatVision: Boolean
    get() = supportsAiCenterVision || error == null && provider == RecoveryAiProvider.OpenRouter

internal data class RecoveryChatRequest(
    val route: AiModelRoute, val question: String, val attachment: RecoveryChatAttachment?,
    val history: List<RecoveryAiTurn>, val retainAttachment: Boolean = false,
    val references: List<AiCenterSource> = emptyList(),
    val indexedSources: Boolean = false,
    val action: MaterialAiAction? = null,
    val includesHistory: Boolean = true,
) {
    val config: RecoveryAiConfig get() = route.base
}

@Composable
internal fun rememberRecoveryAiChatSession(projectId: String = ""): RecoveryAiChatSession {
    val appContext = LocalContext.current.applicationContext
    val owner = LocalView.current.findViewTreeViewModelStoreOwner()
    val scope = rememberCoroutineScope()
    val session = remember(appContext, owner, projectId, scope) {
        if (owner == null) RecoveryAiChatSession(RecoveryAiSettings(appContext), RecoveryAiClient(appContext), scope,
            jobs = LibraryStore.get(appContext, projectId).aiJobs)
        else ViewModelProvider(owner)[RecoveryChatSessions::class.java].get(appContext, projectId)
    }
    LaunchedEffect(session) { session.reloadSettings() }
    return session
}

internal class RecoveryChatSessions : ViewModel() {
    private val byProject = mutableMapOf<String, RecoveryAiChatSession>()

    fun get(context: android.content.Context, projectId: String): RecoveryAiChatSession =
        byProject.getOrPut(projectId) {
            RecoveryAiChatSession(RecoveryAiSettings(context), RecoveryAiClient(context), viewModelScope,
                AiChatHistoryStore(context, projectId), LibraryStore.get(context, projectId).aiJobs)
        }
}

@Composable
internal fun AiModelRouteConsent(route: AiModelRoute) {
    Text(listOfNotNull(route.primary.model, route.primary.endpoint?.host).joinToString(" · "), style = HubType.CardTitle)
    if (route.selectedConnection != null) Text("Автовыбор · ${route.primary.provider.label}", style = HubType.Metadata)
    route.reserve?.let { reserve ->
        Text("При недоступности модели или временном лимите тот же запрос может один раз получить ${reserve.model}.",
            style = HubType.Body)
    }
    Text(if (route.primary.provider == RecoveryAiProvider.OpenRouter)
        "OpenRouter может передать данные поставщику модели. Предел цены ввода, вывода и обращения равен нулю."
    else "Стоимость зависит от тарифа и доступности модели в вашем аккаунте.",
        style = HubType.Metadata, color = HubPalette.Muted)
}
