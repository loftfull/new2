@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.inspira.app.recovery

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
        ai.execute(route, ::aiConnectionProbe)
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
internal fun RecoveryAiSettingsSheet(session: RecoveryAiChatSession, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val uri = LocalUriHandler.current
    val context = LocalContext.current
    val catalogCache = remember(context) { OpenRouterCatalogCache(context) }
    val catalogDate = remember { java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT) }
    var catalog by remember(catalogCache) { mutableStateOf<OpenRouterCatalog?>(null) }
    var automaticCatalog by remember(catalogCache) { mutableStateOf(catalogCache.automatic()) }
    var updatingSchedule by remember { mutableStateOf(false) }
    var catalogLoading by remember { mutableStateOf(false) }
    var catalogError by remember { mutableStateOf<String?>(null) }
    var catalogRevision by remember { mutableIntStateOf(0) }
    DisposableEffect(catalogCache) {
        val observer = catalogCache.observe { catalogRevision++ }
        onDispose { observer.close() }
    }
    LaunchedEffect(catalogCache, catalogRevision) {
        val (saved, automatic) = withContext(Dispatchers.IO) { catalogCache.read() to catalogCache.automatic() }
        if (saved != null && saved.updatedAt >= (catalog?.updatedAt ?: 0)) catalog = saved
        automaticCatalog = automatic
    }
    var selected by rememberSaveable { mutableStateOf(session.config.provider) }
    var autoText by rememberSaveable { mutableStateOf(session.automaticTextModel) }
    var model by rememberSaveable { mutableStateOf(session.config.model) }
    var endpoint by rememberSaveable { mutableStateOf(session.config.customUrl) }
    var key by remember { mutableStateOf("") }
    var removeKey by remember { mutableStateOf(false) }
    var choose by remember { mutableStateOf(false) }
    var chooseModel by remember { mutableStateOf(false) }
    var manualModel by rememberSaveable { mutableStateOf(false) }
    var browserFailure by remember { mutableStateOf<String?>(null) }
    fun openPage(address: String) {
        browserFailure = null
        runCatching { uri.openUri(address) }.onFailure { browserFailure = address }
    }
    var saving by remember { mutableStateOf(false) }
    val candidate = RecoveryAiConfig(selected, model.trim(), endpoint.trim())
    var failure by remember(candidate, removeKey, key.isNotEmpty()) { mutableStateOf<String?>(null) }
    val hasCredential = session.hasSavedCredential(candidate)
    val dirty = candidate != session.config || key.isNotEmpty() || removeKey ||
        (selected == RecoveryAiProvider.OpenRouter && autoText != session.automaticTextModel)
    val ready = candidate.error == null && (hasCredential || selected == RecoveryAiProvider.Custom)
    var probe by remember { mutableStateOf<RecoveryAiConfig?>(null) }
    var probeJob by remember { mutableStateOf<Job?>(null) }
    val checking = probeJob != null
    var verified by remember(candidate, dirty) { mutableStateOf(false) }
    val busy = saving || checking
    RecoverySheet(onDismiss = onClose, busy = busy, containerColor = catalogFrost) {
        Column(Modifier.fillMaxWidth().imePadding().padding(start = 16.dp, end = 16.dp, bottom = 14.dp)) {
            RecoverySheetHeader("Настройки AI", "Закрыть настройки AI", onClose, busy)
            Column(
                Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box {
                    Surface(onClick = { choose = true }, enabled = !busy, color = HubPalette.Soft,
                        shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(selected.label, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                            Glyph("down", HubPalette.Muted, 16.dp)
                        }
                    }
                    HubMenu(expanded = choose, onDismissRequest = { choose = false }) {
                        RecoveryAiProvider.entries.forEach { provider ->
                            DropdownMenuItem(text = { Text(provider.label) }, onClick = {
                                val saved = session.savedConfig(provider)
                                selected = provider
                                model = saved.model
                                endpoint = saved.customUrl
                                key = ""
                                removeKey = false
                                manualModel = false
                                browserFailure = null
                                failure = null
                                choose = false
                            })
                        }
                    }
                }
                val fieldShape = RoundedCornerShape(12.dp)
                val fieldColors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = HubPalette.Surface,
                    unfocusedContainerColor = HubPalette.Surface.copy(alpha = .7f),
                    unfocusedBorderColor = HubPalette.Border,
                    focusedBorderColor = HubPalette.Accent,
                )
                Text(selected.help, color = HubPalette.Muted, fontSize = 13.sp)
                if (selected.keyConsoleUrl.isNotEmpty()) {
                    OutlinedButton(onClick = { openPage(selected.keyConsoleUrl) }, enabled = !busy,
                        modifier = Modifier.fillMaxWidth().heightIn(min = HubDimensions.TouchTarget).testTag("ai-provider-console")) {
                        Glyph("link", HubPalette.Accent, 18.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("Открыть кабинет API")
                    }
                    Text("Создайте ключ в кабинете и вставьте его ниже.", style = HubType.Metadata, color = HubPalette.Muted)
                    if (selected == RecoveryAiProvider.GigaChat) TextButton(onClick = {
                        openPage("https://developers.sber.ru/docs/ru/gigachat/quickstart/ind-create-project")
                    }, enabled = !busy) { Text("Как создать проект GigaChat") }
                }
                browserFailure?.let { address ->
                    Text("Не удалось открыть страницу", style = HubType.Metadata, color = HubPalette.Danger)
                    TextButton(onClick = {
                        context.getSystemService(android.content.ClipboardManager::class.java)
                            ?.setPrimaryClip(android.content.ClipData.newPlainText("Адрес кабинета", address))
                        browserFailure = null
                    }) { Text("Скопировать адрес") }
                }
                if (selected == RecoveryAiProvider.Custom) {
                    OutlinedTextField(endpoint, {
                        endpoint = recoveryAiPrefix(it, 1500)
                        removeKey = false
                        key = ""
                    }, Modifier.fillMaxWidth(), enabled = !busy, shape = fieldShape, colors = fieldColors, label = { Text("HTTPS-адрес API") }, singleLine = true,
                        placeholder = { Text("https://api.example.com/v1/chat/completions") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                }
                val presets = if (selected == RecoveryAiProvider.OpenRouter) {
                    catalog?.modelIds ?: selected.modelPresets
                } else selected.modelPresets
                if (presets.isNotEmpty() && !manualModel) {
                    Box {
                        Surface(onClick = { chooseModel = true }, enabled = !busy, color = HubPalette.Surface,
                            shape = fieldShape, modifier = Modifier.fillMaxWidth().heightIn(min = HubDimensions.TouchTarget)
                                .testTag("ai-model-picker")) {
                            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("Модель", style = HubType.Metadata, color = HubPalette.Muted)
                                    Text(model, style = HubType.Body)
                                }
                                Glyph("down", HubPalette.Muted, 16.dp)
                            }
                        }
                        HubMenu(expanded = chooseModel, onDismissRequest = { chooseModel = false }) {
                            presets.forEach { option ->
                                val listing = catalog?.models?.firstOrNull { it.id == option }
                                DropdownMenuItem(text = {
                                    if (listing != null && listing.name != option) {
                                        Column {
                                            Text(listing.name)
                                            Text(option, style = HubType.Metadata, color = HubPalette.Muted)
                                            listing.contextLength?.let { size ->
                                                Text("Контекст · $size токенов", style = HubType.Metadata, color = HubPalette.Muted)
                                            }
                                        }
                                    } else Text(option)
                                }, onClick = {
                                    model = option
                                    chooseModel = false
                                })
                            }
                            DropdownMenuItem(text = { Text("Указать ID вручную") }, onClick = {
                                manualModel = true
                                chooseModel = false
                            })
                        }
                    }
                } else {
                    OutlinedTextField(model, { model = recoveryAiPrefix(it, 160) }, Modifier.fillMaxWidth().testTag("ai-model-id"),
                        enabled = !busy, shape = fieldShape, colors = fieldColors, label = { Text("Модель") }, singleLine = true)
                    if (presets.isNotEmpty()) TextButton(onClick = {
                        model = selected.model
                        manualModel = false
                    }, enabled = !busy) { Text("Вернуться к вариантам моделей") }
                }
                if (selected == RecoveryAiProvider.OpenRouter) {
                    HubSelectionRow("Автовыбор бесплатной модели для текста", autoText, { autoText = !autoText },
                        enabled = !busy, multiple = true)
                    if (autoText) Text("Чат и AI-центр подберут модель из свежего каталога. Ручная модель используется для проверки подключения.",
                        style = HubType.Metadata, color = HubPalette.Muted)
                    TextButton(onClick = {
                        catalogLoading = true
                        catalogError = null
                        scope.launch {
                            try {
                                catalog = catalogCache.refresh(force = true, fetch = session::refreshOpenRouterCatalog)
                            } catch (cancelled: CancellationException) { throw cancelled }
                            catch (_: Exception) { catalogError = "Не удалось обновить каталог моделей" }
                            finally { catalogLoading = false }
                        }
                    }, enabled = !busy && !catalogLoading, modifier = Modifier.heightIn(min = HubDimensions.TouchTarget)
                        .testTag("ai-model-refresh")) {
                        Text(if (catalogLoading) "Обновляем модели…" else "Обновить модели")
                    }
                    HubSelectionRow("Обновлять каталог раз в сутки", automaticCatalog, {
                        val enabled = !automaticCatalog
                        updatingSchedule = true
                        scope.launch {
                            try {
                                catalogCache.setAutomatic(enabled)
                                automaticCatalog = enabled
                                catalogError = null
                            } catch (cancelled: CancellationException) { throw cancelled }
                            catch (_: Exception) { catalogError = "Не удалось изменить расписание" }
                            finally { updatingSchedule = false }
                        }
                    }, enabled = !busy && !updatingSchedule, multiple = true)
                    if (automaticCatalog) Text("Обновление при доступной сети. Запрашивается только публичный список моделей.",
                        style = HubType.Metadata, color = HubPalette.Muted)
                    catalog?.let { saved ->
                        Text("Обновлено ${catalogDate.format(java.util.Date(saved.updatedAt))} · моделей ${saved.models.size}",
                            style = HubType.Metadata, color = HubPalette.Muted)
                        if (candidate == session.config && candidate.error == null && model !in saved.modelIds) {
                            Text("Сохранённая модель отсутствует в каталоге. Можно выбрать другую.",
                                style = HubType.Metadata, color = HubPalette.Muted)
                        }
                    }
                    catalogError?.let { Text(it, style = HubType.Metadata, color = HubPalette.Danger) }
                }
                if (selected.modelsUrl.isNotEmpty()) TextButton(onClick = { openPage(selected.modelsUrl) }, enabled = !busy) {
                    Text("Каталог моделей")
                }
                OutlinedTextField(key, {
                    key = recoveryAiPrefix(it, AiCredentialLimit)
                    removeKey = false
                    failure = null
                },
                    Modifier.fillMaxWidth().testTag("ai-provider-key"), enabled = !busy,
                    shape = fieldShape, colors = fieldColors,
                    label = { Text(when (selected) {
                        RecoveryAiProvider.GigaChat -> "Authorization Key"
                        RecoveryAiProvider.Custom -> "Ключ API, если его требует сервер"
                        else -> "Ключ API"
                    }) },
                    placeholder = { Text(if (hasCredential && !removeKey) "Ключ сохранён" else "Введите ключ") },
                    visualTransformation = PasswordVisualTransformation(), singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = {
                        val clip = context.getSystemService(android.content.ClipboardManager::class.java)?.primaryClip
                        val pasted = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()?.trim().orEmpty()
                        if (pasted.isBlank()) {
                            failure = "В буфере обмена нет текста"
                        } else {
                            key = recoveryAiPrefix(pasted, AiCredentialLimit)
                            removeKey = false
                            failure = null
                        }
                    }, enabled = !busy, modifier = Modifier.heightIn(min = HubDimensions.TouchTarget)) { Text("Вставить ключ") }
                    if (hasCredential && !removeKey) TextButton(onClick = {
                        key = ""
                        removeKey = true
                        failure = null
                    }, enabled = !busy, modifier = Modifier.heightIn(min = HubDimensions.TouchTarget)) { Text("Удалить ключ") }
                }
                if (removeKey) Text("Ключ будет удалён после сохранения.", color = HubPalette.Muted, fontSize = 13.sp)
                val invalid = failure ?: candidate.error ?: if (!validAiCredential(key.trim())) "В ключе есть недопустимые символы" else null
                invalid?.let { Text(it, color = HubPalette.Danger, fontSize = 13.sp) }
                if (!checking) {
                    OutlinedButton(onClick = { probe = candidate }, enabled = ready && !busy && !dirty,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Проверить подключение") }
                    if (dirty) Text("Для проверки сначала сохраните изменения.", color = HubPalette.Muted, fontSize = 13.sp)
                    if (verified) Text("Получен текстовый ответ модели", color = HubPalette.Accent, fontSize = 13.sp)
                }
            }
            if (checking) {
                OutlinedButton(onClick = { probeJob?.cancel() },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text("Остановить проверку")
                }
            } else {
                Button(onClick = {
                    saving = true
                    failure = null
                    scope.launch {
                        try {
                            session.save(candidate, key.trim(), removeKey, autoText.takeIf { selected == RecoveryAiProvider.OpenRouter })
                            key = ""
                            onClose()
                        }
                        catch (cancelled: CancellationException) { throw cancelled }
                        catch (_: Exception) { failure = "Не удалось сохранить ключ на устройстве. Повторите попытку." }
                        finally { saving = false }
                    }
                }, enabled = !busy && candidate.error == null && validAiCredential(key.trim()), modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(if (saving) "Сохраняем…" else "Сохранить")
                }
            }
        }
    }
    probe?.let { chosen ->
        val route = remember(chosen) { session.prepareConnectionProbe(chosen) }
        AlertDialog(onDismissRequest = { probe = null }, title = { Text("Проверить подключение?") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(chosen.model + " · " + chosen.endpoint?.host.orEmpty(), fontWeight = FontWeight.SemiBold)
                    Text("Отправится только тестовый вопрос «$AiProbeQuestion» без переписки и материалов.")
                    Text(if (route != null) "OpenRouter получит предел цены 0. Запрос может расходовать бесплатную квоту."
                        else "Тестовая отправка пока доступна только для OpenRouter с пределом цены 0.", color = HubPalette.Muted)
                }
            },
            confirmButton = { TextButton(onClick = {
                probe = null
                failure = null
                verified = false
                probeJob = scope.launch {
                    try {
                        session.testConnection(checkNotNull(route))
                        verified = true
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (problem: RecoveryAiServiceException) { failure = problem.message }
                    catch (_: Exception) { failure = "Не удалось проверить соединение. Проверьте настройки и сеть." }
                    finally { probeJob = null }
                }
            }, enabled = route != null) { Text("Проверить") } },
            dismissButton = { TextButton(onClick = { probe = null }) { Text("Отмена") } })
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
