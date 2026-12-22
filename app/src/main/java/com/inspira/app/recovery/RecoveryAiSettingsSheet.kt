@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.inspira.app.recovery

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.clickable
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
internal fun RecoveryAiSettingsSheet(session: RecoveryAiChatSession, openRules: Boolean = false, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val uri = LocalUriHandler.current
    val context = LocalContext.current
    val catalogCache = remember(context) { OpenRouterCatalogCache(context) }
    val accountCatalog = remember(context) { ProviderModelCatalog(context) }
    val catalogDate = remember { java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT) }
    var catalog by remember(catalogCache) { mutableStateOf<OpenRouterCatalog?>(null) }
    var automaticCatalog by remember(catalogCache) { mutableStateOf(catalogCache.automatic()) }
    var automaticAccountCatalog by remember(accountCatalog) { mutableStateOf(accountCatalog.automatic()) }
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
    var executionMode by rememberSaveable { mutableStateOf(session.executionRules.mode) }
    var cloudAllowed by rememberSaveable { mutableStateOf(session.executionRules.cloudAllowed) }
    var zeroCost by rememberSaveable { mutableStateOf(session.executionRules.zeroCost) }
    var reserveAllowed by rememberSaveable { mutableStateOf(session.executionRules.reserveAllowed) }
    var acrossConnections by rememberSaveable { mutableStateOf(session.executionRules.chooseAcrossConnections) }
    var daily by rememberSaveable { mutableStateOf(session.executionRules.paidDaily.toString()) }
    var monthly by rememberSaveable { mutableStateOf(session.executionRules.paidMonthly.toString()) }
    var pinned by rememberSaveable { mutableStateOf(session.modelPinned(selected)) }
    var makeActive by rememberSaveable { mutableStateOf(selected == session.config.provider) }
    val executionRules = AiExecutionRules(executionMode, cloudAllowed, zeroCost, reserveAllowed, acrossConnections,
        daily.toIntOrNull() ?: 0, monthly.toIntOrNull() ?: 0)
    var model by rememberSaveable { mutableStateOf(session.config.model) }
    var endpoint by rememberSaveable { mutableStateOf(session.config.customUrl) }
    var key by remember { mutableStateOf("") }
    var removeKey by remember { mutableStateOf(false) }
    var tab by rememberSaveable { mutableStateOf(if (openRules) AiSettingsTab.Rules else AiSettingsTab.Connections) }
    var details by rememberSaveable { mutableStateOf<RecoveryAiProvider?>(null) }
    var pendingProvider by remember { mutableStateOf<RecoveryAiProvider?>(null) }
    var checkRevision by remember { mutableIntStateOf(0) }
    var catalogQuery by rememberSaveable { mutableStateOf("") }
    var selectedModels by remember { mutableStateOf<Map<RecoveryAiProvider, ProviderModelSnapshot>>(emptyMap()) }
    var requireKnownPrice by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(accountCatalog) {
        selectedModels = withContext(Dispatchers.IO) {
            RecoveryAiProvider.entries.mapNotNull { provider ->
                accountCatalog.read(provider)?.let { provider to it }
            }.toMap()
        }
    }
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
        pinned != session.modelPinned(selected) || (selected == RecoveryAiProvider.OpenRouter && autoText != session.automaticTextModel)
    val dirty = draftChanged || makeActive && selected != session.config.provider || executionRules != session.executionRules
    val ready = candidate.error == null && (hasCredential || selected == RecoveryAiProvider.Custom)
    var probe by remember { mutableStateOf<RecoveryAiConfig?>(null) }
    var probeJob by remember { mutableStateOf<Job?>(null) }
    val checking = probeJob != null
    val busy = saving || checking || catalogLoading
    val selectedCheck = remember(selected, session.config, checkRevision) { session.lastConnectionCheck(selected) }
    fun chooseProvider(provider: RecoveryAiProvider) {
        val saved = session.savedConfig(provider)
        selected = provider
        model = saved.model
        endpoint = saved.customUrl
        autoText = session.automaticTextModel
        pinned = session.modelPinned(provider)
        makeActive = provider == session.config.provider
        key = ""
        removeKey = false
        catalogQuery = ""
        catalogError = null
        requireKnownPrice = false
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
                            else -> "Не проверено"
                        }
                        val modelCount = if (provider == RecoveryAiProvider.OpenRouter) catalog?.models?.size
                            else selectedModels[provider]?.models?.size
                        val supporting = listOfNotNull(state, modelCount?.takeIf { configured }?.let { "Моделей: $it" }).joinToString(" · ")
                        val active = session.config.provider == provider
                        Surface(shape = RoundedCornerShape(HubDimensions.FieldRadius),
                            color = if (active) HubPalette.Selected else HubPalette.Surface,
                            modifier = Modifier.fillMaxWidth().testTag("ai-connection-${provider.name}")) {
                            Row(Modifier.fillMaxWidth().heightIn(min = HubDimensions.TouchTarget)
                                .clickable(enabled = !busy, role = Role.Button) {
                            if (selected == provider) details = provider
                            else if (draftChanged) pendingProvider = provider
                            else chooseProvider(provider)
                                }.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap)) {
                                Column(Modifier.weight(1f)) {
                                    Text(provider.label, style = HubType.CardTitle, color = HubPalette.Ink)
                                    Text(if (active) "Основное · $supporting" else supporting, style = HubType.Metadata, color = HubPalette.Muted)
                                }
                                Glyph("next", HubPalette.Muted, 16.dp)
                            }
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
                when (tab) {
                    AiSettingsTab.Connections -> if (details == selected) {
                        TextButton(onClick = { details = null }, enabled = !busy,
                            modifier = Modifier.heightIn(min = HubDimensions.TouchTarget).testTag("ai-connections-list")) {
                            Text("Все подключения")
                        }
                        Text(selected.label, style = HubType.Section)
                        if (selected != session.config.provider) {
                            HubSelectionRow("Использовать для задач AI", makeActive, { makeActive = !makeActive },
                                enabled = !busy, multiple = true)
                        }
                        selectedCheck?.let { check ->
                            Text("${check.status.label} · ${catalogDate.format(java.util.Date(check.checkedAt))}",
                                style = HubType.Metadata, color = HubPalette.Muted,
                                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                        }
                        val listed = catalog?.takeIf { selected == RecoveryAiProvider.OpenRouter && it.isFresh(System.currentTimeMillis()) }
                            ?.models?.find { it.id == candidate.model }
                        Text(when {
                            listed?.supportsImages == true -> "По каталогу · текст и изображения"
                            listed != null -> "По каталогу · текст"
                            candidate.supportsChatVision -> "Поддержка изображений у модели не подтверждена"
                            else -> "Текст"
                        }, color = HubPalette.Muted, style = HubType.Metadata)
                        if (selected.keyConsoleUrl.isNotEmpty()) {
                            OutlinedButton(onClick = { openPage(selected.keyConsoleUrl) }, enabled = !busy,
                                modifier = Modifier.fillMaxWidth().heightIn(min = HubDimensions.TouchTarget).testTag("ai-provider-console")) {
                                Glyph("link", HubPalette.Accent, 18.dp)
                                Spacer(Modifier.width(8.dp))
                                Text("Открыть кабинет API")
                            }
                            Text(selected.help, color = HubPalette.Muted, style = HubType.Metadata)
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
                        if (removeKey) Text("Ключ будет удалён после сохранения.", color = HubPalette.Muted, style = HubType.Metadata)
                        if (!checking && selected == RecoveryAiProvider.OpenRouter) {
                            OutlinedButton(onClick = { probe = candidate }, enabled = selected == session.config.provider && ready && !busy && !dirty,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Проверить подключение") }
                            if (dirty) Text("Для проверки сначала сохраните изменения.", color = HubPalette.Muted, style = HubType.Metadata)
                        } else if (selected != RecoveryAiProvider.OpenRouter) {
                            Text("Тест API доступен только для OpenRouter с нулевой ценой.",
                                color = HubPalette.Muted, style = HubType.Metadata)
                        }
                    }
                    AiSettingsTab.Models -> {
                        NeuralSearchSettings()
                        Text(selected.label, style = HubType.Section)
                        val public = selected == RecoveryAiProvider.OpenRouter
                        val snapshot = selectedModels[selected]
                        val fetchedAt = if (public) catalog?.updatedAt else snapshot?.updatedAt
                        val fresh = if (public) catalog?.isFresh(System.currentTimeMillis()) else snapshot?.isFresh(System.currentTimeMillis())
                        val options = if (public) catalog?.models.orEmpty().map {
                            val inputs = if (it.supportsImages) setOf("text", "image") else setOf("text")
                            ProviderModel(it.id, it.name, it.contextLength, inputs, setOf("text"), zeroPrice = fresh == true)
                        } else snapshot?.models.orEmpty()
                        OutlinedTextField(model, { model = recoveryAiPrefix(it, 160) },
                            Modifier.fillMaxWidth().testTag("ai-model-id"), enabled = !busy, label = { Text("ID модели") },
                            singleLine = true, shape = fieldShape, colors = fieldColors)
                        HubSelectionRow("Закрепить модель", pinned && candidate.canPinModel, { pinned = !pinned },
                            enabled = !busy && candidate.canPinModel, multiple = true)
                        TextButton(onClick = {
                            catalogLoading = true
                            catalogError = null
                            val provider = selected
                            scope.launch {
                                try {
                                    if (provider == RecoveryAiProvider.OpenRouter) {
                                        catalog = catalogCache.refresh(force = true, fetch = session::refreshOpenRouterCatalog)
                                    } else {
                                        selectedModels = selectedModels + (provider to accountCatalog.refresh(provider, force = true))
                                    }
                                } catch (cancelled: CancellationException) { throw cancelled }
                                catch (problem: RecoveryAiServiceException) { catalogError = problem.message }
                                catch (_: Exception) { catalogError = "Не удалось обновить каталог моделей" }
                                finally { catalogLoading = false }
                            }
                        }, enabled = !busy && !catalogLoading && (public || ready && !draftChanged),
                            modifier = Modifier.heightIn(min = HubDimensions.TouchTarget).testTag("ai-model-refresh")) {
                            Text(if (catalogLoading) "Обновляем модели…" else "Обновить модели")
                        }
                        if (!public && (!ready || draftChanged)) {
                            Text("Для получения каталога сначала сохраните подключение.", style = HubType.Metadata, color = HubPalette.Muted)
                        }
                        if (fetchedAt != null) {
                            val updated = catalogDate.format(java.util.Date(fetchedAt))
                            Text("Обновлено $updated · моделей ${options.size}", style = HubType.Metadata, color = HubPalette.Muted)
                            Text(if (public) "Публичный каталог. Доступ аккаунта зависит от провайдера."
                                else "Каталог подключения. Доступ к генерации и тариф проверяются отдельно.",
                                style = HubType.Metadata, color = HubPalette.Muted)
                            if (fresh == false) Text("Каталог устарел", style = HubType.Metadata, color = HubPalette.Danger)
                            if (options.none { it.id == model } && !(public && model == RecoveryAiProvider.OpenRouter.model)) {
                                Text("Указанного ID нет в полученном каталоге.", style = HubType.Metadata, color = HubPalette.Muted)
                            }
                            OutlinedTextField(catalogQuery, { catalogQuery = it.take(120) }, Modifier.fillMaxWidth(),
                                label = { Text("Поиск моделей") }, singleLine = true, shape = fieldShape, colors = fieldColors)
                            HubSelectionRow("С подтверждённой нулевой ценой", requireKnownPrice,
                                { requireKnownPrice = !requireKnownPrice }, enabled = !busy, multiple = true)
                            val matches = options.filter {
                                (!requireKnownPrice || it.zeroPrice) &&
                                    (it.name.contains(catalogQuery.trim(), true) || it.id.contains(catalogQuery.trim(), true))
                            }
                            if (matches.isEmpty()) Text("Подходящих моделей нет", style = HubType.Metadata, color = HubPalette.Muted)
                            var limit by remember(catalogQuery, selected, requireKnownPrice) { mutableIntStateOf(24) }
                            matches.take(limit).forEach { option ->
                                val supporting = buildList {
                                    if (option.name != option.id) add(option.id)
                                    if (fresh == true && option.input.isNotEmpty() && option.output.isNotEmpty()) {
                                        add(if ("image" in option.input) "Текст и изображения" else "Текст")
                                    }
                                    option.contextWindow?.let { add("$it токенов") }
                                    add(if (option.zeroPrice) "Нулевая цена" else "Тариф и возможности не указаны")
                                }.joinToString(" · ")
                                HubSelectionRow(option.name, model == option.id, { model = option.id; pinned = true },
                                    enabled = !busy, supporting = supporting)
                            }
                            if (matches.size > limit) TextButton(onClick = { limit += 24 }, enabled = !busy) {
                                Text("Показать ещё")
                            }
                        }
                        catalogError?.let { Text(it, style = HubType.Metadata, color = HubPalette.Danger) }
                        if (selected.modelsUrl.isNotEmpty()) TextButton(onClick = { openPage(selected.modelsUrl) }, enabled = !busy) {
                            Text("Каталог провайдера")
                        }
                    }
                    AiSettingsTab.Rules -> {
                        Text("Режим выполнения", style = HubType.Section)
                        AiExecutionMode.entries.forEach { mode ->
                            HubSelectionRow(mode.label, executionMode == mode, { executionMode = mode },
                                enabled = !busy, modifier = Modifier.testTag("ai-execution-${mode.name}"))
                        }
                        HubSelectionRow("Разрешить облачную обработку", cloudAllowed, { cloudAllowed = !cloudAllowed },
                            enabled = !busy, multiple = true)
                        HubSelectionRow("Только запросы с пределом цены 0", zeroCost, { zeroCost = !zeroCost },
                            enabled = !busy, multiple = true)
                        Text("Платные запросы", style = HubType.CardTitle)
                        Text("OpenAI и DeepSeek вместе. Ноль в любом поле отключает отправку. Учитываются попытки, включая ошибки. Периоды по UTC. Стоимость зависит от тарифа, сумма не ограничена.",
                            color = HubPalette.Muted, style = HubType.Metadata)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("В сутки" to daily, "В месяц" to monthly).forEachIndexed { index, (label, value) ->
                                OutlinedTextField(value, { input ->
                                    if (input.length <= 5 && input.all { it in '0'..'9' }) {
                                        if (index == 0) daily = input else monthly = input
                                    }
                                }, Modifier.weight(1f), enabled = !busy && executionRules.allowsCloud && !executionRules.requiresFree,
                                    singleLine = true, label = { Text(label) }, shape = fieldShape, colors = fieldColors,
                                    keyboardOptions = KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number))
                            }
                        }
                        HubSelectionRow("Разрешить согласованную резервную модель", reserveAllowed, { reserveAllowed = !reserveAllowed },
                            enabled = !busy, multiple = true)
                        HubSelectionRow("Автовыбор между подключениями", acrossConnections, { acrossConnections = !acrossConnections },
                            supporting = "Подбирает бесплатную модель через подключённый OpenRouter. Получатель виден до отправки.",
                            enabled = !busy, multiple = true)
                        HubSelectionRow("Обновлять каталоги подключений раз в сутки", automaticAccountCatalog, {
                            updatingSchedule = true
                            scope.launch {
                                try {
                                    val enabled = !automaticAccountCatalog
                                    accountCatalog.setAutomatic(enabled)
                                    automaticAccountCatalog = enabled
                                    catalogError = null
                                } catch (cancelled: CancellationException) { throw cancelled }
                                catch (_: Exception) { catalogError = "Не удалось изменить расписание" }
                                finally { updatingSchedule = false }
                            }
                        }, enabled = !busy && !updatingSchedule, multiple = true)
                        if (selected == RecoveryAiProvider.OpenRouter) {
                            HubSelectionRow("Автовыбор бесплатной модели для текста", autoText, { autoText = !autoText },
                                enabled = !busy, multiple = true)
                            HubSelectionRow("Обновлять публичный каталог раз в сутки", automaticCatalog, {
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
                        }
                        Text(when (executionMode) {
                            AiExecutionMode.Private -> "Облачные запросы выключены. Локальные инструменты остаются доступны."
                            AiExecutionMode.Free -> "Выполнение разрешено через OpenRouter с пределом цены 0."
                            AiExecutionMode.Quality -> "В чате учитываются ваши оценки похожих ответов за 30 дней. Для ранжирования нужны три оценки на модель. Без оценок учитывается достаточный контекст."
                            AiExecutionMode.Fast -> "При автовыборе учитывается измеренное время успешных запросов. Без измерений используется достаточный контекст."
                            AiExecutionMode.Automatic -> "Для каждого запроса показываются модель, подключение и данные перед отправкой."
                        }, style = HubType.Metadata, color = HubPalette.Muted)
                        catalogError?.let { Text(it, style = HubType.Metadata, color = HubPalette.Danger) }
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
                            session.save(candidate, key.trim(), removeKey, autoText.takeIf { selected == RecoveryAiProvider.OpenRouter },
                                executionRules, pinned, makeActive)
                            key = ""
                            onClose()
                        }
                        catch (cancelled: CancellationException) { throw cancelled }
                        catch (_: Exception) { failure = "Не удалось сохранить ключ на устройстве. Повторите попытку." }
                        finally { saving = false }
                    }
                }, enabled = dirty && !busy && candidate.error == null && validAiCredential(key.trim()), modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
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

@Composable
private fun NeuralSearchSettings() {
    val context = LocalContext.current
    val root = remember(context) { semanticFolder(context) }
    var installed by remember(root) { mutableStateOf(false) }
    var checking by remember(root) { mutableStateOf(true) }
    var damaged by remember(root) { mutableStateOf(false) }
    LaunchedEffect(root) {
        installed = withContext(Dispatchers.IO) { runCatching { LocalSemanticSearch.verifiedFiles(root) }.getOrDefault(false) }
        damaged = root.exists() && (!installed || LocalSemanticSearch.unavailable())
        checking = false
    }
    var operation by remember { mutableStateOf<Job?>(null) }
    var failure by remember { mutableStateOf(false) }
    var received by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    Text("Нейропоиск · RuBERT", style = HubType.Section)
    if (checking) {
        Text("Проверка модели…", style = HubType.Metadata)
        return
    }
    Text(if (damaged) "Не удалось использовать модель. Работает текстовый поиск."
        else if (installed) "Модель установлена. При исследовании сравнивается до 48 фрагментов на устройстве."
        else "Дополняет текстовый поиск по смыслу в исследовании. Модель загружается с Hugging Face. Материалы остаются на устройстве при поиске.",
        style = HubType.Metadata, color = HubPalette.Muted)
    if (failure) Text("Проверьте подключение и свободное место. Текстовый поиск доступен.", color = HubPalette.Danger)
    if (operation != null) TextButton(onClick = { operation?.cancel() }) { Text("Отменить · $received МБ") }
    else TextButton(onClick = {
        received = 0
        failure = false
        operation = scope.launch {
            try {
                if (installed || damaged) withContext(Dispatchers.IO) { LocalSemanticSearch.remove(root) }
                else LocalSemanticSearch.install(root) { received = it }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { failure = true }
            finally {
                installed = semanticInstalled(root)
                damaged = root.exists() && (!installed || LocalSemanticSearch.unavailable())
                operation = null
            }
        }
    }) { Text(if (installed || damaged) "Удалить модель" else "Скачать · 118 МБ") }
}
