@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.inspira.app.recovery

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class RecoveryAiChatSession(
    private val settings: RecoveryAiSettings,
    private val client: RecoveryAiClient,
    private val scope: CoroutineScope,
    private val chatHistory: RecoveryAiChatHistory,
) {
    var config by mutableStateOf(settings.config())
        private set
    var hasCredential by mutableStateOf(settings.hasCredential(config))
        private set
    var draft by mutableStateOf("")
    var turns by mutableStateOf(emptyList<RecoveryAiTurn>())
        private set
    var pending by mutableStateOf<String?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    private var active: Job? = null
    private var restored = false

    fun savedConfig(provider: RecoveryAiProvider) = settings.config(provider)
    fun hasSavedCredential(config: RecoveryAiConfig) = settings.hasCredential(config)

    /**
     * Brings back the transcript of the previous run.
     *
     * The dialog used to disappear with the process, so a rotation or a
     * low-memory kill cost the user the whole conversation. The transcript is
     * restored once per session and only when the user did not start a new
     * dialog in the meantime.
     */
    suspend fun restore() {
        if (restored) return
        restored = true
        val saved = withContext(Dispatchers.IO) { chatHistory.load() }
        if (turns.isEmpty()) turns = saved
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
            withContext(Dispatchers.IO) { chatHistory.clear() }
        }
        config = newConfig
        hasCredential = storedCredential
        error = null
    }

    fun clear() {
        if (pending != null) return
        turns = emptyList()
        error = null
        scope.launch { withContext(Dispatchers.IO) { chatHistory.clear() } }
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

    fun send(question: String, source: RecoveryAiContext?) {
        if (pending != null || question.isBlank() || config.error != null) return
        val chosen = config
        val history = turns
        pending = question
        error = null
        active = scope.launch {
            try {
                val key = credential(chosen)
                val answer = client.send(chosen, key, aiChatPayload(chosen, question, history, source))
                turns = (turns + RecoveryAiTurn(question, answer, source)).takeLast(AiHistoryTurnLimit)
                val transcript = turns
                scope.launch { withContext(Dispatchers.IO) { chatHistory.save(transcript) } }
                if (draft.trim() == question) draft = ""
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

    fun cancel() { active?.cancel() }
}

@Composable
internal fun rememberRecoveryAiChatSession(projectId: String = ""): RecoveryAiChatSession {
    val appContext = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    // The transcript belongs to the project, so the session is rebuilt when the
    // user switches to another one.
    val session = remember(appContext, scope, projectId) {
        RecoveryAiChatSession(RecoveryAiSettings(appContext), RecoveryAiClient(appContext), scope,
            RecoveryAiChatHistory(appContext, projectId))
    }
    LaunchedEffect(session) { session.restore() }
    return session
}

@Composable
internal fun RecoveryAiChat(
    context: RecoveryAiContext? = null,
    session: RecoveryAiChatSession = rememberRecoveryAiChatSession(),
) {
    val app = LocalContext.current
    val focus = LocalFocusManager.current
    val chatScroll = rememberLazyListState()
    var settings by remember { mutableStateOf(false) }
    var clear by remember { mutableStateOf(false) }
    var includeSource by remember(context) { mutableStateOf(false) }
    var consent by remember { mutableStateOf<AiConsent?>(null) }
    val config = session.config
    val needsCredential = config.provider != RecoveryAiProvider.Custom && !session.hasCredential
    val busy = session.pending != null
    val turns = session.turns
    val lastAnswer = turns.lastOrNull()?.answer
    LaunchedEffect(turns.size, lastAnswer, busy) {
        val last = turns.size + if (busy) 1 else 0
        if (last > 0) chatScroll.animateScrollToItem(last - 1)
    }
    Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 16.dp).testTag("ai-chat")) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("AI", Modifier.weight(1f), fontSize = 24.sp, fontWeight = FontWeight.Bold)
            if (turns.isNotEmpty()) HubIcon("add", "Новый диалог", { clear = true }, enabled = !busy)
            HubIcon("tune", "Настройки AI", { settings = true }, enabled = !busy)
        }
        Surface(
            onClick = { settings = true },
            enabled = !busy,
            shape = RoundedCornerShape(12.dp), color = HubPalette.Soft,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("ai-provider-settings"),
        ) {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(config.provider.label + config.model.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty(),
                        fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(config.provider.tariffFor(config.model), color = HubPalette.Muted, fontSize = 12.sp)
                }
                Glyph("down", HubPalette.Muted, 16.dp)
            }
        }
        if (turns.isEmpty() && !busy) {
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Чем помочь с материалами?", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                if (needsCredential) {
                    Text("Добавьте свой ключ API, чтобы начать диалог.", color = HubPalette.Muted, fontSize = 14.sp)
                    TextButton(onClick = { settings = true }) { Text("Настроить провайдера") }
                } else {
                    Text("Задайте вопрос, попросите краткий пересказ или сравните идеи.", color = HubPalette.Muted, fontSize = 14.sp)
                }
            }
        } else {
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = chatScroll,
                contentPadding = PaddingValues(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(turns) { turn ->
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Surface(color = HubPalette.Soft, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth(.94f).align(Alignment.End)) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                SelectionContainer { Text(turn.question, lineHeight = 21.sp) }
                                turn.source?.let { Text("Материал · ${it.displayTitle}", color = HubPalette.Muted, fontSize = 12.sp) }
                            }
                        }
                        Surface(color = HubPalette.Surface, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth(.96f)) {
                            Column(Modifier.padding(start = 12.dp, top = 9.dp, end = 12.dp, bottom = 5.dp)) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text("Ответ AI", Modifier.weight(1f), color = HubPalette.Accent, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                    HubIcon("clipboard", "Копировать ответ", {
                                        app.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Ответ AI", turn.answer))
                                    })
                                }
                                SelectionContainer { Text(turn.answer, lineHeight = 22.sp) }
                            }
                        }
                    }
                }
                session.pending?.let { question ->
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(question, fontWeight = FontWeight.SemiBold)
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                Text("Ждём ответ…", color = HubPalette.Muted, modifier = Modifier.weight(1f))
                                TextButton(onClick = session::cancel) { Text("Остановить") }
                            }
                        }
                    }
                }
            }
        }
        session.error?.let { failure ->
            Text(failure, modifier = Modifier.padding(vertical = 5.dp).semantics { liveRegion = LiveRegionMode.Polite },
                color = HubPalette.Danger, fontSize = 13.sp)
        }
        if (context?.available == true) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .toggleable(value = includeSource, enabled = !busy, role = Role.Checkbox) { includeSource = it }, verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = includeSource, onCheckedChange = null, enabled = !busy, modifier = Modifier.padding(horizontal = 10.dp))
                Text("Приложить текст · ${context.displayTitle}", color = HubPalette.Ink, fontSize = 13.sp,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        Row(Modifier.fillMaxWidth().padding(bottom = 9.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(value = session.draft, onValueChange = { session.draft = recoveryAiPrefix(it, AiQuestionLimit) },
                modifier = Modifier.weight(1f).testTag("ai-chat-input"), shape = RoundedCornerShape(14.dp),
                enabled = !busy, placeholder = { Text("Ваш вопрос") }, maxLines = 4)
            Button(onClick = {
                focus.clearFocus()
                if (needsCredential || config.error != null) settings = true
                else consent = AiConsent(session.draft.trim(), context.takeIf { includeSource && it?.available == true })
            }, enabled = !busy && session.draft.isNotBlank(), modifier = Modifier.heightIn(min = 48.dp).testTag("ai-chat-send")) {
                Text("Отправить")
            }
        }
    }
    if (settings) RecoveryAiSettingsSheet(session) { settings = false }
    if (clear) AlertDialog(onDismissRequest = { clear = false }, title = { Text("Начать новый диалог?") },
        text = { Text("Текущая переписка будет очищена.") }, confirmButton = {
            TextButton(onClick = { session.clear(); includeSource = false; clear = false }) { Text("Начать") }
        }, dismissButton = { TextButton(onClick = { clear = false }) { Text("Отмена") } })
    consent?.let { send ->
        AlertDialog(onDismissRequest = { consent = null }, title = { Text("Отправить запрос в ${config.provider.label}?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    config.endpoint?.let { Text(it.host, fontWeight = FontWeight.SemiBold) }
                    Text(if (turns.isEmpty()) "Отправится ваш вопрос." else "Отправятся ваш вопрос и часть переписки в этом диалоге.")
                    send.source?.let {
                        val quantity = if (it.text.trim().length > AiSourceLimit) "Первые $AiSourceLimit символов" else "Сохранённый текст"
                        val fields = if (it.safeUrl != null) ", название и ссылка." else " и название."
                        Text("${it.displayTitle}\n$quantity$fields")
                    }
                    Text(config.provider.tariffFor(config.model), color = HubPalette.Muted)
                }
            }, confirmButton = { TextButton(onClick = {
                consent = null
                includeSource = false
                session.send(send.question, send.source)
            }, modifier = Modifier.testTag("ai-chat-send-confirm")) { Text("Отправить") } },
            dismissButton = { TextButton(onClick = { consent = null }) { Text("Отмена") } })
    }
}

private data class AiConsent(val question: String, val source: RecoveryAiContext?)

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
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            RecoverySheetHeader("Настройки AI", "Закрыть настройки AI", onClose, busy)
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
            if (checking) {
                TextButton(onClick = { probeJob?.cancel() }) { Text("Остановить проверку") }
            } else {
                OutlinedButton(onClick = { probe = candidate }, enabled = ready && !busy && !dirty,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Проверить подключение") }
                if (dirty) Text("Для проверки сначала сохраните изменения.", color = HubPalette.Muted, fontSize = 13.sp)
                if (verified) Text("Получен текстовый ответ модели", color = HubPalette.Accent, fontSize = 13.sp)
            }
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
