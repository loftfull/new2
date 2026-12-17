package com.inspira.app.recovery

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MaterialNoteActions(note: String, onPaste: (String) -> Unit, enabled: Boolean = true) {
    val context = LocalContext.current
    val clipboard = remember(context) { context.getSystemService(ClipboardManager::class.java) }
    var status by remember { mutableStateOf<String?>(null) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (note.isBlank()) {
            TextButton(enabled = enabled, onClick = {
                val text = runCatching {
                    clipboard?.primaryClip?.getItemAt(0)?.text?.toString()?.takeIf(String::isNotBlank)
                }.getOrNull()
                status = if (text == null) "В буфере обмена нет текста" else null
                if (text != null) onPaste(text)
            }) {
                Glyph("clipboard", HubPalette.Accent, 18.dp)
                Spacer(Modifier.width(6.dp))
                Text("Вставить")
            }
        } else {
            TextButton(enabled = enabled && clipboard != null, onClick = {
                clipboard?.setPrimaryClip(ClipData.newPlainText("Заметка", note))
                status = "Заметка скопирована"
            }) {
                Glyph("copy", HubPalette.Accent, 18.dp)
                Spacer(Modifier.width(6.dp))
                Text("Копировать")
            }
            TextButton(enabled = enabled, onClick = {
                status = null
                runCatching {
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, note)
                    context.startActivity(Intent.createChooser(send, "Поделиться заметкой"))
                }.onFailure { status = "Не удалось открыть меню «Поделиться»" }
            }) {
                Glyph("share", HubPalette.Accent, 18.dp)
                Spacer(Modifier.width(6.dp))
                Text("Поделиться")
            }
        }
    }
    status?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = HubType.Metadata) }
}

@Composable
internal fun MaterialNoteSheet(entry: LibraryEntry, saving: Boolean, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var note by rememberSaveable(entry.id) { mutableStateOf(entry.note) }
    RecoverySheet(onDismiss = onDismiss, busy = saving) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 16.dp)) {
            RecoverySheetHeader("Заметка", "Закрыть заметку", onDismiss, saving)
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth().testTag("material-note"),
                    enabled = !saving, label = { Text("Моя заметка") }, minLines = 3, maxLines = 7)
                MaterialNoteActions(note, { note = it }, enabled = !saving)
            }
            Button(enabled = !saving, onClick = { onSave(note) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 6.dp)) {
                Text("Сохранить")
            }
        }
    }
}

@Composable
internal fun MaterialTagSheet(
    entry: LibraryEntry, saving: Boolean, onDismiss: () -> Unit,
    suggestions: List<String> = emptyList(), aliases: TagAliases = TagAliases(),
    onSave: (List<String>) -> Unit,
) {
    var tags by rememberSaveable(entry.id) { mutableStateOf(cleanTags(entry.tags)) }
    var input by rememberSaveable(entry.id) { mutableStateOf("") }
    var editing by rememberSaveable(entry.id) { mutableStateOf<String?>(null) }
    RecoverySheet(onDismiss = onDismiss, busy = saving) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 16.dp)) {
            RecoverySheetHeader("Теги материала", "Закрыть теги", onDismiss, saving)
            TagPicker(tags, { tags = it }, input, { input = it.take(400) }, suggestions, aliases, !saving,
                modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                editing = editing, onEdit = { editing = it })
            Button(onClick = {
                onSave(alphabeticalTags(applyTagInput(tags, input, editing, suggestions, aliases)))
            }, enabled = !saving && (input == editing || tagInputCanSave(input)),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 6.dp)) {
                Text("Сохранить теги")
            }
        }
    }
}
