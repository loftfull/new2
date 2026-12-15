package com.inspira.app.recovery

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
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
    val hasRemoteAccess = config.error == null &&
        (config.provider == RecoveryAiProvider.Custom || settings.hasCredential(config))
    val source = remember(entry) { postProofreadSource(entry) }
    val canRunRemotely = hasRemoteAccess && remember(source) { source.canUseRemoteProofreading() }
    var grammar by rememberSaveable(entry.id) { mutableStateOf(true) }
    var punctuation by rememberSaveable(entry.id) { mutableStateOf(true) }
    var spacing by rememberSaveable(entry.id) { mutableStateOf(true) }
    var remote by rememberSaveable(entry.id) { mutableStateOf(canRunRemotely) }
    var error by remember { mutableStateOf<String?>(null) }
    var active by remember { mutableStateOf<Job?>(null) }
    val useRemote = remote && canRunRemotely
    val options = ProofreadingOptions(grammar, punctuation, spacing)
    val busy = active != null
    RecoverySheet(onDismiss = onDismiss, busy = busy) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            RecoverySheetHeader("AI редактор", "Закрыть AI редактор", onDismiss, busy)
            CollectionCheck("Орфография и грамматика", grammar, !busy) { grammar = it }
            CollectionCheck("Знаки препинания", punctuation, !busy) { punctuation = it }
            CollectionCheck("Лишние пробелы и отступы", spacing, !busy) { spacing = it }

            if (canRunRemotely) {
                CollectionCheck("Использовать ${config.provider.label}", remote, !busy) { remote = it }
            }
            val explanation = when {
                useRemote -> "По кнопке ниже текст будет отправлен в ${config.provider.label}. ${config.provider.tariffFor(config.model)}."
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
                    error = null
                    active = scope.launch {
                        try {
                            val changes = if (useRemote) {
                                val key = withContext(Dispatchers.IO) {
                                    runCatching { settings.credential(config) }.getOrElse {
                                        throw RecoveryAiServiceException("Ключ на устройстве недоступен. Сохраните его заново.")
                                    }
                                }
                                if (key.isBlank() && config.provider != RecoveryAiProvider.Custom) {
                                    throw RecoveryAiServiceException("Добавьте ключ в настройках AI.")
                                }
                                proofreadPostRemotely(source, RecoveryAiClient(context), config, key, options)
                            } else withContext(Dispatchers.Default) {
                                proofreadPostLocally(source, OcrProofreader.load(context), options)
                            }
                            if (changes.length() == 0) {
                                error = "По выбранным параметрам исправлений нет."
                            } else {
                                withContext(Dispatchers.IO) {
                                    store.savePostProofreading(entry.id, source, changes,
                                        if (useRemote) config.provider.label else "Локальная правка")
                                }
                                onSaved("Версия редактора сохранена")
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            error = failure.message ?: "Не удалось обработать текст."
                        } finally {
                            active = null
                        }
                    }
                },
            ) { Text(if (useRemote) "Отправить текст и исправить" else "Исправить текст") }
        }
    }
}
