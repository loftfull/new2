@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.inspira.app.recovery

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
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
    val workspaceDrafts = AiWorkspaceDrafts()
    var config by mutableStateOf(settings.config())
        private set
    var hasCredential by mutableStateOf(settings.hasCredential(config))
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

    fun savedConfig(provider: RecoveryAiProvider) = settings.config(provider)
    fun hasSavedCredential(config: RecoveryAiConfig) = settings.hasCredential(config)

    fun reloadSettings() {
        val saved = settings.config()
        val revision = settings.connectionRevision()
        if (saved != config || revision != connectionRevision) {
            active?.cancel()
            turns = emptyList()
            stopped = false
            error = null
        }
        config = saved
        connectionRevision = revision
        hasCredential = settings.hasCredential(saved)
    }

    suspend fun save(newConfig: RecoveryAiConfig, replacement: String, erase: Boolean) {
        val storedCredential = withContext(Dispatchers.IO) {
            settings.save(newConfig, replacement, erase)
            settings.hasCredential(newConfig)
        }
        // Settings can also open outside the chat while a response is in flight.
        if (newConfig != config || erase || replacement.isNotEmpty()) {
            active?.cancel()
            turns = emptyList()
            stopped = false
        }
        config = newConfig
        connectionRevision = settings.connectionRevision()
        hasCredential = storedCredential
        error = null
    }

    fun clear() {
        if (pending != null) return
        turns = emptyList()
        error = null
        stopped = false
    }

    private suspend fun credential(chosen: RecoveryAiConfig): String {
        val key = try { withContext(Dispatchers.IO) { settings.credential(chosen) } }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { throw RecoveryAiServiceException("Ключ на устройстве недоступен. Сохраните его заново.") }
        if (key.isBlank() && chosen.provider != RecoveryAiProvider.Custom) {
            throw RecoveryAiServiceException("Добавьте ключ в настройках провайдера.")
        }
        return key
    }

    suspend fun testConnection(chosen: RecoveryAiConfig) {
        check(config == chosen)
        client.send(chosen, credential(chosen), aiConnectionProbe(chosen))
    }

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
                val key = credential(chosen)
                val payload = withContext(Dispatchers.Default) { aiChatPayload(chosen, question, request.history, source, photo?.jpeg) }
                val answer = client.send(chosen, key, payload)
                turns = (turns + RecoveryAiTurn(question, answer, source?.copy(text = ""), photo?.title)).takeLast(50)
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
    val config: RecoveryAiConfig, val question: String, val attachment: RecoveryChatAttachment?,
    val history: List<RecoveryAiTurn>,
)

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
    var selected by remember { mutableStateOf(session.config.provider) }
    var model by remember { mutableStateOf(session.config.model) }
    var endpoint by remember { mutableStateOf(session.config.customUrl) }
    var key by remember { mutableStateOf("") }
    var removeKey by remember { mutableStateOf(false) }
    var choose by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val candidate = RecoveryAiConfig(selected, model.trim(), endpoint.trim())
    var failure by remember(candidate, removeKey, key.isNotEmpty()) { mutableStateOf<String?>(null) }
    val hasCredential = session.hasSavedCredential(candidate)
    val dirty = candidate != session.config || key.isNotEmpty() || removeKey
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
                    DropdownMenu(expanded = choose, onDismissRequest = { choose = false }) {
                        RecoveryAiProvider.entries.forEach { provider ->
                            DropdownMenuItem(text = { Text(provider.label) }, onClick = {
                                val saved = session.savedConfig(provider)
                                selected = provider
                                model = saved.model
                                endpoint = saved.customUrl
                                key = ""
                                removeKey = false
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
                if (selected == RecoveryAiProvider.Custom) {
                    OutlinedTextField(endpoint, {
                        endpoint = recoveryAiPrefix(it, 1500)
                        removeKey = false
                        key = ""
                    }, Modifier.fillMaxWidth(), enabled = !busy, shape = fieldShape, colors = fieldColors, label = { Text("HTTPS-адрес API") }, singleLine = true,
                        placeholder = { Text("https://api.example.com/v1/chat/completions") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                }
                OutlinedTextField(model, { model = recoveryAiPrefix(it, 160) }, Modifier.fillMaxWidth(), enabled = !busy,
                    shape = fieldShape, colors = fieldColors,
                    label = { Text("Модель") }, singleLine = true)
                OutlinedTextField(key, { key = recoveryAiPrefix(it, AiCredentialLimit); removeKey = false },
                    Modifier.fillMaxWidth().testTag("ai-provider-key"), enabled = !busy,
                    shape = fieldShape, colors = fieldColors,
                    label = { Text(if (selected == RecoveryAiProvider.GigaChat) "Authorization Key" else "Ключ API") },
                    placeholder = { Text(if (hasCredential && !removeKey) "Ключ сохранён" else "Введите ключ") },
                    visualTransformation = PasswordVisualTransformation(), singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                if (hasCredential && !removeKey) TextButton(onClick = { key = ""; removeKey = true }, enabled = !busy) { Text("Удалить ключ") }
                if (removeKey) Text("Ключ будет удалён после сохранения.", color = HubPalette.Muted, fontSize = 13.sp)
                if (selected.infoUrl.isNotEmpty()) TextButton(onClick = { runCatching { uri.openUri(selected.infoUrl) } }, enabled = !busy) {
                    Text("Получить ключ у провайдера")
                }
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
                        try { session.save(candidate, key.trim(), removeKey); key = ""; onClose() }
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
        AlertDialog(onDismissRequest = { probe = null }, title = { Text("Проверить подключение?") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(chosen.model + " · " + chosen.endpoint?.host.orEmpty(), fontWeight = FontWeight.SemiBold)
                    Text("Отправится только тестовый вопрос «$AiProbeQuestion» без переписки и материалов.")
                    Text("Запрос может расходовать лимит или средства по тарифу сервиса.", color = HubPalette.Muted)
                }
            },
            confirmButton = { TextButton(onClick = {
                probe = null
                failure = null
                verified = false
                probeJob = scope.launch {
                    try {
                        session.testConnection(chosen)
                        verified = true
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (problem: RecoveryAiServiceException) { failure = problem.message }
                    catch (_: Exception) { failure = "Не удалось проверить соединение. Проверьте настройки и сеть." }
                    finally { probeJob = null }
                }
            }) { Text("Проверить") } },
            dismissButton = { TextButton(onClick = { probe = null }) { Text("Отмена") } })
    }
}
