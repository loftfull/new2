@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.inspira.app.recovery

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable internal fun MaterialTagSheet(entry: LibraryEntry, saving: Boolean, onDismiss: () -> Unit, onSave: (List<String>) -> Unit) {
    var tags by rememberSaveable(entry.id) { mutableStateOf(ArrayList(alphabeticalTags(entry.tags))) }
    var input by rememberSaveable(entry.id) { mutableStateOf("") }
    var editIndex by rememberSaveable(entry.id) { mutableIntStateOf(-1) }
    val submitted = input.split(',').let(::cleanTags)
    fun applyInput(): ArrayList<String> = ArrayList(alphabeticalTags(tags.toMutableList().apply {
        if (submitted.isNotEmpty()) {
            if (editIndex in indices) removeAt(editIndex)
            addAll(if (editIndex in 0..size) editIndex else size, submitted)
        }
    }))
    RecoverySheet(onDismiss = onDismiss, busy = saving) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 16.dp)) {
            RecoverySheetHeader("Теги материала", "Закрыть теги", onDismiss, saving)
            OutlinedTextField(input, { input = it.take(400) }, Modifier.fillMaxWidth(), singleLine = true,
                enabled = !saving, label = { Text(if (editIndex == -1) "Новый тег" else "Изменить тег") },
                trailingIcon = {
                    IconButton(enabled = !saving && submitted.isNotEmpty(), onClick = {
                        tags = applyInput()
                        input = ""
                        editIndex = -1
                    }, modifier = Modifier.semantics {
                        contentDescription = if (editIndex == -1) "Добавить тег" else "Применить имя тега"
                    }) { Glyph(if (editIndex == -1) "add" else "check", HubPalette.Accent) }
                })
            LazyColumn(Modifier.weight(1f, fill = false), contentPadding = PaddingValues(vertical = 4.dp)) {
                items(tags.size, key = { tags[it] }) { index ->
                    val tag = tags[index]
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(tag, Modifier.weight(1f), color = HubPalette.Ink)
                        HubIcon("edit", "Изменить тег $tag", { if (!saving) { input = tag; editIndex = index } })
                        HubIcon("close", "Удалить тег $tag", {
                            if (!saving) {
                                tags = ArrayList(tags).apply { removeAt(index) }
                                if (index == editIndex) { editIndex = -1; input = "" }
                                else if (index < editIndex) editIndex--
                            }
                        })
                    }
                    HorizontalDivider(color = HubPalette.Border)
                }
            }
            Button(onClick = { onSave(applyInput()) }, enabled = !saving && (input.isBlank() || submitted.isNotEmpty()),
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Text("Сохранить теги")
            }
        }
    }
}
