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
) {
    private val ai = RecoveryAiOrchestrator(settings, client)
    val workspaceDrafts = AiWorkspaceDrafts()
    var config by mutableStateOf(settings.config())
        private set
    var hasCredential by mutableStateOf(settings.hasCredential(config))
        private set
    var automaticTextModel by mutableStateOf(settings.autoOpenRouter())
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

    private data class ScopeConversation(val turns: List<RecoveryAiTurn>, val attachment: RecoveryChatAttachment?)
    private val scopedConversations = linkedMapOf<String, ScopeConversation>()
    private var conversationScope = "library"

    fun selectConversationScope(next: String) {
        if (next == conversationScope || pending != null) return
        scopedConversations[conversationScope] = ScopeConversation(turns, attachment)
        conversationScope = next
        val restored = scopedConversations.remove(next)
        if (scopedConversations.size > 12) scopedConversations.remove(scopedConversations.keys.first())
        turns = restored?.turns.orEmpty()
        attachment = restored?.attachment
        error = null
        stopped = false
    }

    fun savedConfig(provider: RecoveryAiProvider) = settings.config(provider)
    fun hasSavedCredential(config: RecoveryAiConfig) = settings.hasCredential(config)
    fun lastConnectionCheck(provider: RecoveryAiProvider) = settings.lastCheck(provider)

    fun prepareRequest(chosen: RecoveryAiConfig, question: String, attached: RecoveryChatAttachment?): RecoveryChatRequest {
        val history = aiChatHistory(turns)
        val text = if (attached is RecoveryChatAttachment.Photo) null else {
            aiChatPayload(chosen, question, history, (attached as? RecoveryChatAttachment.Source)?.context)
        }
        return RecoveryChatRequest(settings.prepareRoute(chosen, text), question, attached, history)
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
    }

    suspend fun save(newConfig: RecoveryAiConfig, replacement: String, erase: Boolean, autoText: Boolean? = null) {
        val storedCredential = withContext(Dispatchers.IO) {
            settings.save(newConfig, replacement, erase, autoText)
            settings.hasCredential(newConfig)
        }
        // Settings can also open outside the chat while a response is in flight.
        if (newConfig != config || settings.connectionRevision() != connectionRevision) {
            active?.cancel()
            turns = emptyList()
            scopedConversations.clear()
            stopped = false
        }
        config = newConfig
        connectionRevision = settings.connectionRevision()
        hasCredential = storedCredential
        automaticTextModel = settings.autoOpenRouter()
        error = null
    }

    fun clear() {
        if (pending != null) return
        turns = emptyList()
        error = null
        stopped = false
    }

    fun prepareConnectionProbe(chosen: RecoveryAiConfig): AiModelRoute? {
        if (config != chosen || chosen.provider != RecoveryAiProvider.OpenRouter) return null
        return AiModelRoute(chosen, settings.connectionRevision(), frozenText = aiConnectionProbe(chosen).apply {
            put("provider", org.json.JSONObject().put("allow_fallbacks", false).put("require_parameters", true)
                .put("max_price", org.json.JSONObject().put("prompt", 0).put("completion", 0).put("request", 0)))
        }.toString())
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

    fun send(request: RecoveryChatRequest) {
        if (pending != null || request.config != config || config.error != null) return
        val chosen = request.config
        val question = request.question
        val attached = request.attachment
        val source = (attached as? RecoveryChatAttachment.Source)?.context
        val photo = attached as? RecoveryChatAttachment.Photo
        if (photo != null && !chosen.supportsAiCenterVision) return
        pending = request
        error = null
        stopped = false
        active = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                val answer = withContext(Dispatchers.Default) {
                    ai.execute(request.route, { target -> aiChatPayload(target, question, request.history, source, photo?.jpeg) })
                }
                turns = (turns + RecoveryAiTurn(question, answer.text, source?.copy(text = ""), photo?.title,
                    answer.requestedModel.takeIf { request.route.automatic })).takeLast(50)
                draft = TextFieldValue()
                attachment = null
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

internal data class RecoveryChatRequest(
    val route: AiModelRoute, val question: String, val attachment: RecoveryChatAttachment?,
    val history: List<RecoveryAiTurn>,
) {
    val config: RecoveryAiConfig get() = route.base
}

@Composable
internal fun rememberRecoveryAiChatSession(projectId: String = ""): RecoveryAiChatSession {
    val appContext = LocalContext.current.applicationContext
    val owner = LocalView.current.findViewTreeViewModelStoreOwner()
    val scope = rememberCoroutineScope()
    val session = remember(appContext, owner, projectId, scope) {
        if (owner == null) RecoveryAiChatSession(RecoveryAiSettings(appContext), RecoveryAiClient(appContext), scope)
        else ViewModelProvider(owner)[RecoveryChatSessions::class.java].get(appContext, projectId)
    }
    LaunchedEffect(session) { session.reloadSettings() }
    return session
}

internal class RecoveryChatSessions : ViewModel() {
    private val byProject = mutableMapOf<String, RecoveryAiChatSession>()

    fun get(context: android.content.Context, projectId: String): RecoveryAiChatSession =
        byProject.getOrPut(projectId) {
            RecoveryAiChatSession(RecoveryAiSettings(context), RecoveryAiClient(context), viewModelScope)
        }
}

@Composable
internal fun AiModelRouteConsent(route: AiModelRoute) {
    Text(listOfNotNull(route.primary.model, route.primary.endpoint?.host).joinToString(" · "), style = HubType.CardTitle)
    if (!route.automatic) return
    route.reserve?.let { reserve ->
        Text("При недоступности модели или временном лимите тот же запрос может один раз получить ${reserve.model}.",
            style = HubType.Body)
    }
    Text("OpenRouter может передать данные поставщику выбранной модели. Для этой отправки задана нулевая цена ввода, вывода и обращения. Действуют лимиты сервиса.",
        style = HubType.Metadata, color = HubPalette.Muted)
}
