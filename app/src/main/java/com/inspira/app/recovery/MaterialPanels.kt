package com.inspira.app.recovery

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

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
