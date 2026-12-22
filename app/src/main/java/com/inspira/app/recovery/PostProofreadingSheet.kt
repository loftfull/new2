package com.inspira.app.recovery

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.text.selection.SelectionContainer
import org.json.JSONObject
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun PostProofreadingSheet(
    entry: LibraryEntry,
    store: LibraryStore,
    onDismiss: () -> Unit,
    onSaved: (String) -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val settings = remember(context) { RecoveryAiSettings(context) }
    val config = remember(settings) { settings.config() }
    val connectionRevision = remember(settings, config) { settings.connectionRevision() }
    val hasRemoteAccess = config.error == null &&
        (config.provider == RecoveryAiProvider.Custom || settings.hasCredential(config))
    val source = remember(entry) { postProofreadSource(entry) }
    val canRunRemotely = hasRemoteAccess && remember(source) { source.canUseRemoteProofreading() }
    var grammar by rememberSaveable(entry.id) { mutableStateOf(true) }
    var punctuation by rememberSaveable(entry.id) { mutableStateOf(true) }
    var spacing by rememberSaveable(entry.id) { mutableStateOf(true) }
    var remote by rememberSaveable(entry.id) { mutableStateOf(false) }
    var proposed by remember { mutableStateOf<JSONObject?>(null) }
    var proposalRoute by remember { mutableStateOf<AiModelRoute?>(null) }
    var accepted by remember { mutableStateOf(setOf<String>()) }
    var error by remember { mutableStateOf<String?>(null) }
    var active by remember { mutableStateOf<Job?>(null) }
    var awaitingConsent by remember(source, config, connectionRevision) { mutableStateOf(false) }
    val useRemote = remote && canRunRemotely
    val options = ProofreadingOptions(grammar, punctuation, spacing)
    val busy = active != null
    fun start(route: AiModelRoute?) {
        error = null
        active = scope.launch {
            try {
                val edited = if (route != null) {
                    proofreadPostRemotely(source, RecoveryAiOrchestrator(settings, RecoveryAiClient(context)), route, options)
                } else withContext(Dispatchers.Default) {
                    proofreadPostLocally(source, OcrProofreader.load(context), options)
                }
                if (edited.length() == 0) {
                    error = "По выбранным параметрам исправлений нет."
                } else {
                    proposalRoute = route
                    accepted = edited.keys().asSequence().toSet()
                    proposed = edited
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failure.message ?: "Не удалось обработать текст."
            } finally {
                active = null
            }
        }
    }
    RecoverySheet(onDismiss = onDismiss, busy = busy) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            RecoverySheetHeader("Корректура текста", "Закрыть корректуру", onDismiss, busy)
            Text(if (entry.hasReaderBodyOverride) "Объект · Текст материала с правками" else "Объект · Текст публикации",
                style = HubType.Metadata, color = HubPalette.Muted)
            val changes = proposed
            if (changes != null) {
                Text("Сравнение правок", style = HubType.Section)
                for (part in source.runs.filter { changes.has(it.id) }) {
                    HorizontalDivider(color = HubPalette.Border)
                    CollectionCheck("Принять фрагмент", part.id in accepted, !busy) { include ->
                        accepted = if (include) accepted + part.id else accepted - part.id
                    }
                    SelectionContainer {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("До", style = HubType.Metadata, color = HubPalette.Muted)
                            Text(part.text, style = HubType.Body)
                            Text("После", style = HubType.Metadata, color = HubPalette.Muted)
                            Text(changes.getString(part.id), style = HubType.Body)
                        }
                    }
                }
                TextButton(onClick = { proposed = null; proposalRoute = null }, enabled = !busy) { Text("К параметрам") }
                Button(onClick = {
                    error = null
                    val selected = JSONObject().apply { accepted.forEach { id -> put(id, changes.getString(id)) } }
                    val route = proposalRoute
                    active = scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                route?.let(settings::verifyRoute)
                                store.savePostProofreading(entry.id, source, selected, route?.base?.provider?.label ?: "Локальная правка")
                            }
                            onSaved("Версия редактора сохранена")
                        } catch (cancelled: CancellationException) { throw cancelled }
                        catch (failure: Exception) { error = failure.message ?: "Не удалось сохранить правки" }
                        finally { active = null }
                    }
                }, enabled = !busy && accepted.isNotEmpty(), modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .testTag("post-proofread-accept")) { Text("Сохранить выбранные правки") }
                error?.let { Text(it, color = HubPalette.Danger, style = HubType.Metadata) }
                return@Column
            }
            if (source.runs.isNotEmpty()) {
                SelectionContainer {
                    Text(recoveryAiPrefix(source.runs.joinToString("\n") { it.text }, 400), style = HubType.Body)
                }
            }
            CollectionCheck("Орфография и грамматика", grammar, !busy) { grammar = it }
            CollectionCheck("Знаки препинания", punctuation, !busy) { punctuation = it }
            CollectionCheck("Лишние пробелы и отступы", spacing, !busy) { spacing = it }

            if (canRunRemotely) {
                CollectionCheck("Использовать ${config.provider.label}", remote, !busy) { remote = it }
            }
            val explanation = when {
                useRemote -> "Будет отправлено запросов: ${source.remoteBatches().size}. ${config.provider.label} · ${config.model}. ${config.provider.tariffFor(config.model)}."
                hasRemoteAccess && !canRunRemotely -> "Этот текст будет обработан на устройстве. Для модели он слишком длинный."
                else -> "Локальные исправления по правилам и словарям. Модель можно подключить в настройках AI."
            }
            Text(explanation, fontSize = 13.sp, color = HubPalette.Muted)
            if (busy) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                TextButton(onClick = { active?.cancel() }) { Text("Отменить обработку") }
            }
            error?.let {
                Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = HubPalette.Danger)
            }
            Button(
                enabled = !busy && options.any && source.runs.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("post-proofread-run"),
                onClick = {
                    if (!useRemote) start(null) else {
                        error = settings.routeBlocker(config, image = false, allowAcrossConnections = false)
                        awaitingConsent = error == null
                    }
                },
            ) { Text(if (useRemote) "Проверить отправляемый текст" else "Показать правки") }
        }
    }
    if (awaitingConsent && canRunRemotely) AlertDialog(
        onDismissRequest = { awaitingConsent = false },
        title = { Text("Отправить текст на корректуру?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${config.provider.label} · ${config.model} · ${config.endpoint?.host.orEmpty()}", style = HubType.CardTitle)
                Text("Запросов: ${source.remoteBatches().size}. ${config.provider.tariffFor(config.model)}.", style = HubType.Metadata)
                Text("Будут отправлены все перечисленные фрагменты.", style = HubType.Metadata)
                SelectionContainer { Text(source.runs.joinToString("\n\n") { it.text }, style = HubType.Body) }
            }
        },
        confirmButton = { TextButton(onClick = {
            awaitingConsent = false
            start(AiModelRoute(config, connectionRevision))
        }) { Text("Отправить") } },
        dismissButton = { TextButton(onClick = { awaitingConsent = false }) { Text("Отмена") } },
    )
}
