package com.inspira.app.recovery

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
internal fun NoteAiEditSheet(
    action: NoteAiAction,
    target: NoteEditTarget,
    store: LibraryStore,
    noteId: String?,
    onClose: () -> Unit,
    onResult: (AnnotatedString) -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val settings = remember(context) { RecoveryAiSettings(context) }
    val config = remember(settings) { settings.config() }
    val scope = rememberCoroutineScope()
    var parameter by remember { mutableStateOf("") }
    var route by remember { mutableStateOf<AiModelRoute?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    val configured = config.error == null &&
        (config.provider == RecoveryAiProvider.Custom || settings.hasCredential(config) ||
            settings.rules().chooseAcrossConnections && !settings.modelPinned(config.provider))
    val validText = target.original.text.isNotBlank() && target.original.length <= NoteAiInputLimit
    val busy = job != null
    RecoverySheet(onDismiss = onClose, busy = busy) {
        Column(Modifier.fillMaxWidth().imePadding().padding(horizontal = HubDimensions.PagePadding)) {
            RecoverySheetHeader(action.label, "Закрыть AI-редактирование", onClose, busy)
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(if (target.selected) "Выделенный фрагмент" else "Текст заметки", style = HubType.CardTitle)
                if (validText) Text(target.original, style = HubType.Body)
                else Text("Выделите непустой фрагмент до $NoteAiInputLimit символов.", style = HubType.Body)
                action.parameterLabel?.let { label ->
                    OutlinedTextField(parameter, { parameter = recoveryAiPrefix(it, 400) },
                        Modifier.fillMaxWidth().testTag("note-ai-parameter"), enabled = !busy, label = { Text(label) })
                }
                Text("${config.provider.label} · ${config.model}", style = HubType.Metadata, color = HubPalette.Muted)
                if (!configured) Text("Подключите модель в настройках AI.", style = HubType.Metadata)
                error?.let { Text(it, color = HubPalette.Danger, style = HubType.Metadata) }
            }
            if (busy) TextButton(onClick = { job?.cancel() }, modifier = Modifier.heightIn(min = HubDimensions.TouchTarget)) {
                Text("Остановить")
            }
            else HubPrimaryButton("Проверить отправку", onClick = {
                error = null
                try { route = settings.prepareRoute(config, noteAiEditPayload(config, action, target, parameter.trim()), allowAcrossConnections = true) }
                catch (failure: Exception) { error = failure.message ?: "Не удалось подготовить запрос" }
            }, modifier = Modifier.padding(vertical = 8.dp),
                enabled = configured && validText && (action.parameterLabel == null || parameter.isNotBlank()))
        }
    }
    route?.let { approved ->
        val instruction = parameter.trim()
        AlertDialog(
            onDismissRequest = { route = null },
            title = { Text("Отправить текст в ${approved.primary.provider.label}?") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AiModelRouteConsent(approved)
                    if (!approved.automatic) Text(approved.primary.provider.tariffFor(approved.primary.model), style = HubType.Metadata)
                    action.parameterLabel?.let { Text("$it · $instruction", style = HubType.CardTitle) }
                    Text(target.original, style = HubType.Body)
                }
            },
            confirmButton = { TextButton(onClick = {
                route = null
                job = scope.launch {
                    try {
                        var replacement: AnnotatedString? = null
                        store.aiJobs.execute(AiJobInput(AiCenterTask.Text, AiJobKind.NoteEdit, emptyList(),
                            destination = approved.primary.provider.label, materialIds = listOfNotNull(noteId))) {
                            val (edited, executionInfo) = reviseNoteWithAi(settings, RecoveryAiClient(context), approved, action, target, instruction)
                            replacement = edited
                            AiJobOutcome(AiCenterResult(AiCenterTask.Text, "", emptyList(), ""), executionInfo = executionInfo)
                        }
                        onResult(checkNotNull(replacement))
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (failure: Exception) { error = failure.message ?: "Не удалось обработать текст" }
                    finally { job = null }
                }
            }) { Text("Отправить") } },
            dismissButton = { TextButton(onClick = { route = null }) { Text("Отмена") } },
        )
    }
}
