@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.inspira.app.recovery

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable internal fun PostActionSheet(
    title: String,
    onDismiss: () -> Unit,
    busy: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    RecoverySheet(onDismiss = onDismiss, busy = busy) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 16.dp)) {
            RecoverySheetHeader(title, "Закрыть окно «$title»", onDismiss, busy)
            content()
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable internal fun PostAction(icon: String, label: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClick)
        .padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Glyph(icon, HubPalette.Accent)
        Text(label, fontSize = 15.sp, color = HubPalette.Ink)
    }
}

@Composable internal fun PartCollectionSheet(
    label: String,
    collections: List<LibraryCollection>,
    busy: Boolean,
    onDismiss: () -> Unit,
    onSelect: (String?, String?) -> Unit,
) {
    var creating by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    PostActionSheet("$label в коллекцию", onDismiss, busy = busy) {
        if (creating) {
            OutlinedTextField(name, { name = it.take(120) }, Modifier.fillMaxWidth(),
                singleLine = true, label = { Text("Название коллекции") }, enabled = !busy)
            Button(onClick = { onSelect(null, name.trim()) }, enabled = name.isNotBlank() && !busy,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) { Text("Создать и сохранить") }
        } else {
            LazyColumn(Modifier.heightIn(max = 288.dp)) {
                val byId = collections.associateBy(LibraryCollection::id)
                items(collections.filter { it.settings.rule == null }, key = { it.id }) { collection ->
                    PostAction("folder", collectionPath(collection, byId)) { if (!busy) onSelect(collection.id, null) }
                }
            }
            PostAction("add", "Новая коллекция") { if (!busy) creating = true }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}
