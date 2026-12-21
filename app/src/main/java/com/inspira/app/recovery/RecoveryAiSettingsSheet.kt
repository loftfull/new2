@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.inspira.app.recovery

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class AiSettingsTab(val title: String) {
    Connections("Подключения"), Models("Модели"), Rules("Правила"),
}

@Composable
private fun AiSettingsTabs(selected: AiSettingsTab, enabled: Boolean, onSelect: (AiSettingsTab) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().selectableGroup()) {
        val tabWidth = maxOf(maxWidth / AiSettingsTab.entries.size, 96.dp * androidx.compose.ui.platform.LocalDensity.current.fontScale)
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            AiSettingsTab.entries.forEach { tab ->
                val active = tab == selected
                val focus = remember { BringIntoViewRequester() }
                LaunchedEffect(active) { if (active) focus.bringIntoView() }
                Surface(shape = RoundedCornerShape(HubDimensions.FieldRadius),
                    color = if (active) HubPalette.Selected else HubPalette.Surface,
                    modifier = Modifier.width(tabWidth).heightIn(min = HubDimensions.TouchTarget)
                        .bringIntoViewRequester(focus)
                        .selectable(active, enabled = enabled, role = Role.Tab) { onSelect(tab) }
                        .testTag("ai-settings-${tab.name}")) {
                    Box(Modifier.padding(6.dp), contentAlignment = Alignment.Center) {
                        Text(tab.title, style = HubType.Metadata, color = if (active) HubPalette.Accent else HubPalette.Ink)
                    }
                }
            }
        }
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
    var tab by rememberSaveable { mutableStateOf(AiSettingsTab.Connections) }
    var details by rememberSaveable { mutableStateOf<RecoveryAiProvider?>(null) }
    var pendingProvider by remember { mutableStateOf<RecoveryAiProvider?>(null) }
    var checkRevision by remember { mutableIntStateOf(0) }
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
    val draftChanged = candidate != session.savedConfig(selected) || key.isNotEmpty() || removeKey ||
        (selected == RecoveryAiProvider.OpenRouter && autoText != session.automaticTextModel)
    val dirty = candidate != session.config || draftChanged
    val ready = candidate.error == null && (hasCredential || selected == RecoveryAiProvider.Custom)
    var probe by remember { mutableStateOf<RecoveryAiConfig?>(null) }
    var probeJob by remember { mutableStateOf<Job?>(null) }
    val checking = probeJob != null
    val busy = saving || checking
    val selectedCheck = remember(selected, session.config, checkRevision) { session.lastConnectionCheck(selected) }
    fun chooseProvider(provider: RecoveryAiProvider) {
        val saved = session.savedConfig(provider)
        selected = provider
        model = saved.model
        endpoint = saved.customUrl
        autoText = session.automaticTextModel
        key = ""
        removeKey = false
        manualModel = false
        browserFailure = null
        failure = null
        details = provider
    }
    RecoverySheet(onDismiss = onClose, busy = busy, containerColor = catalogFrost) {
        Column(Modifier.fillMaxWidth().imePadding().padding(start = 16.dp, end = 16.dp, bottom = 14.dp)) {
            RecoverySheetHeader("Настройки AI", "Закрыть настройки AI", onClose, busy)
            AiSettingsTabs(tab, !busy) { tab = it }
            val contentScroll = androidx.compose.runtime.key(tab) { rememberScrollState() }
            Column(
                Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(contentScroll).padding(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (tab == AiSettingsTab.Connections && details == null) {
                    RecoveryAiProvider.entries.forEach { provider ->
                        val saved = session.savedConfig(provider)
                        val configured = saved.error == null &&
                            (session.hasSavedCredential(saved) || provider == RecoveryAiProvider.Custom)
                        val check = remember(provider, session.config, checkRevision) { session.lastConnectionCheck(provider) }
                        val state = when {
                            !configured -> "Не настроено"
                            check != null -> check.status.label
                            provider != RecoveryAiProvider.OpenRouter -> "Тест API недоступен"
                            else -> "Не проверено"
                        }
                        val count = if (provider == RecoveryAiProvider.OpenRouter && catalog != null) {
                            "Моделей в каталоге: ${catalog?.models?.size}"
                        } else "Каталог API не подтверждён"
                        val whenChecked = check?.let { catalogDate.format(java.util.Date(it.checkedAt)) }
                        val capabilities = if (saved.supportsAiCenterVision) "Адаптер: текст и фото" else "Адаптер: текст"
                        val supporting = listOfNotNull(state, whenChecked, count, capabilities).joinToString(" · ")
                        HubSelectionRow(provider.label, session.config.provider == provider, onClick = {
                            if (selected == provider) details = provider
                            else if (draftChanged) pendingProvider = provider
                            else chooseProvider(provider)
                        }, modifier = Modifier.testTag("ai-connection-${provider.name}"), supporting = supporting, enabled = !busy)
                    }
                }
                val fieldShape = RoundedCornerShape(12.dp)
                val fieldColors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = HubPalette.Surface,
                    unfocusedContainerColor = HubPalette.Surface.copy(alpha = .7f),
                    unfocusedBorderColor = HubPalette.Border,
                    focusedBorderColor = HubPalette.Accent,
                )
                when (tab) {
                    AiSettingsTab.Connections -> if (details == selected) {
                        TextButton(onClick = { details = null }, enabled = !busy,
                            modifier = Modifier.heightIn(min = HubDimensions.TouchTarget).testTag("ai-connections-list")) {
                            Text("Все подключения")
                        }
                        Text(selected.label, style = HubType.Section)
                        selectedCheck?.let { check ->
                            Text("${check.status.label} · ${catalogDate.format(java.util.Date(check.checkedAt))}",
                                style = HubType.Metadata, color = HubPalette.Muted,
                                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                        }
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
                        if (selected == RecoveryAiProvider.Custom) {
                            OutlinedTextField(endpoint, {
                                endpoint = recoveryAiPrefix(it, 1500)
                                removeKey = false
                                key = ""
                            }, Modifier.fillMaxWidth(), enabled = !busy, shape = fieldShape, colors = fieldColors, label = { Text("HTTPS-адрес API") }, singleLine = true,
                                placeholder = { Text("https://api.example.com/v1/chat/completions") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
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
                        if (!checking && selected == RecoveryAiProvider.OpenRouter) {
                            OutlinedButton(onClick = { probe = candidate }, enabled = ready && !busy && !dirty,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Проверить подключение") }
                            if (dirty) Text("Для проверки сначала сохраните изменения.", color = HubPalette.Muted, fontSize = 13.sp)
                        } else if (selected != RecoveryAiProvider.OpenRouter) {
                            Text("Тест API доступен только для OpenRouter с нулевой ценой.",
                                color = HubPalette.Muted, style = HubType.Metadata)
                        }
                    }
                    AiSettingsTab.Models -> {
                        Text(selected.label, style = HubType.Section)
                        if (selected != session.config.provider) Text("Подключение ещё не выбрано для выполнения задач",
                            style = HubType.Metadata, color = HubPalette.Muted)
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
                            catalog?.let { saved ->
                                Text("Обновлено ${catalogDate.format(java.util.Date(saved.updatedAt))} · моделей ${saved.models.size}",
                                    style = HubType.Metadata, color = HubPalette.Muted)
                                if (!saved.isFresh(System.currentTimeMillis())) Text("Каталог устарел. Обновите список для автовыбора.",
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
                    }
                    AiSettingsTab.Rules -> {
                        if (selected == RecoveryAiProvider.OpenRouter) {
                            HubSelectionRow("Автовыбор бесплатной модели для текста", autoText, { autoText = !autoText },
                                enabled = !busy, multiple = true)
                            if (autoText) Text("Чат и AI-центр подберут модель из свежего каталога. Ручная модель используется для проверки подключения.",
                                style = HubType.Metadata, color = HubPalette.Muted)
                            Text("Нулевая цена запроса ограничена при автовыборе и тесте подключения.",
                                style = HubType.Metadata, color = HubPalette.Muted)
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
                            Text("Расписание сохраняется сразу. Обновление запрашивает публичный список при доступной сети.",
                                style = HubType.Metadata, color = HubPalette.Muted)
                            catalogError?.let { Text(it, style = HubType.Metadata, color = HubPalette.Danger) }
                        } else {
                            Text("Закреплённая модель", style = HubType.Section)
                            Text("Для ${selected.label} используется модель из вкладки «Модели».",
                                style = HubType.Body, color = HubPalette.Muted)
                        }
                    }
                }
                browserFailure?.let { address ->
                    Text("Не удалось открыть страницу", style = HubType.Metadata, color = HubPalette.Danger)
                    TextButton(onClick = {
                        context.getSystemService(android.content.ClipboardManager::class.java)
                            ?.setPrimaryClip(android.content.ClipData.newPlainText("Адрес страницы", address))
                        browserFailure = null
                    }) { Text("Скопировать адрес") }
                }
                val invalid = failure ?: if (!validAiCredential(key.trim())) "В ключе есть недопустимые символы"
                    else candidate.error.takeIf { details == selected || tab == AiSettingsTab.Models }
                invalid?.let { Text(it, color = HubPalette.Danger, style = HubType.Metadata) }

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
    pendingProvider?.let { provider ->
        AlertDialog(
            onDismissRequest = { pendingProvider = null },
            title = { Text("Сменить подключение?") },
            text = { Text("Изменения для ${selected.label} ещё не сохранены.") },
            confirmButton = { TextButton(onClick = {
                pendingProvider = null
                chooseProvider(provider)
            }) { Text("Сменить") } },
            dismissButton = { TextButton(onClick = { pendingProvider = null }) { Text("Отмена") } },
        )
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
                probeJob = scope.launch {
                    try {
                        session.testConnection(checkNotNull(route))
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (problem: RecoveryAiServiceException) { failure = problem.message }
                    catch (_: Exception) { failure = "Не удалось проверить соединение. Проверьте настройки и сеть." }
                    finally { checkRevision++; probeJob = null }
                }
            }, enabled = route != null) { Text("Проверить") } },
            dismissButton = { TextButton(onClick = { probe = null }) { Text("Отмена") } })
    }
}
