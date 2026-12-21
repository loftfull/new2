package com.inspira.app.recovery

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun NoteRevisionReview(
    target: NoteEditTarget, replacement: AnnotatedString, remote: Boolean, onClose: () -> Unit,
    onApply: (List<NoteRevisionChange>) -> Unit,
) {
    val changes by produceState<List<NoteRevisionChange>?>(null, target, replacement) {
        value = withContext(Dispatchers.Default) { noteRevisionChanges(target.original, replacement) }
    }
    var excluded by rememberSaveable(target, replacement) { mutableStateOf(emptyList<Int>()) }
    val proposals = changes
    val selected = proposals?.indices?.count { it !in excluded } ?: 0
    KnowledgeBottomSheet(onDismiss = onClose, busy = false, page = "note-proofreading") {
        RecoverySheetHeader("Предлагаемые правки", "Закрыть правки", onClose)
        when {
            proposals == null -> CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally).padding(16.dp))
            proposals.isEmpty() -> Text("Правки не найдены", Modifier.padding(vertical = 12.dp), style = HubType.Body)
            else -> {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Выбрано $selected из ${proposals.size}", Modifier.weight(1f),
                        style = HubType.Metadata, color = HubPalette.Muted)
                    if (proposals.size > 1) TextButton(
                        onClick = { excluded = if (selected == proposals.size) proposals.indices.toList() else emptyList() },
                        modifier = Modifier.heightIn(min = HubDimensions.TouchTarget),
                    ) { Text(if (selected == proposals.size) "Снять выбор" else "Выбрать все") }
                }
                LazyColumn(Modifier.weight(1f, fill = false), contentPadding = PaddingValues(bottom = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    itemsIndexed(proposals, key = { index, _ -> index }) { index, change ->
                        val checked = index !in excluded
                        Row(Modifier.fillMaxWidth().heightIn(min = HubDimensions.TouchTarget)
                            .background(HubPalette.Soft, RoundedCornerShape(HubDimensions.FieldRadius))
                            .toggleable(checked, role = Role.Checkbox, onValueChange = {
                                excluded = if (it) excluded - index else excluded + index
                            }).testTag("note-review-change-$index").padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked, onCheckedChange = null, modifier = Modifier.padding(end = 8.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("До", style = HubType.Metadata, color = HubPalette.Muted)
                                NoteRevisionFragment(change.before, "Вставка")
                                Text(if (remote) "Предложение модели" else "После правки",
                                    style = HubType.Metadata, color = HubPalette.Muted)
                                NoteRevisionFragment(change.after, "Удаление")
                            }
                        }
                    }
                }
                HubPrimaryButton("Применить правки", {
                    onApply(proposals.filterIndexed { index, _ -> index !in excluded })
                }, Modifier.padding(vertical = 8.dp), enabled = selected > 0)
            }
        }
    }
}

@Composable
private fun NoteRevisionFragment(fragment: AnnotatedString, absent: String) {
    when {
        fragment.isEmpty() -> Text(absent, style = HubType.Body, color = HubPalette.Accent)
        fragment.isBlank() -> Text(fragment.text.replace(" ", "·").replace("\t", "⇥").replace("\n", "↵\n"),
            style = HubType.Body, color = HubPalette.Ink)
        else -> Text(fragment, style = HubType.Body, color = HubPalette.Ink)
    }
}
