@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.inspira.app.recovery

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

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

@Composable internal fun PostAction(icon: String, label: String, onClick: () -> Unit) =
    PostAction(icon, label, destructive = false, onClick = onClick)

@Composable internal fun PostAction(icon: String, label: String, destructive: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    val iconTint = if (destructive) HubPalette.Danger else HubPalette.Accent
    val iconSurface = if (destructive) HubPalette.Danger.copy(alpha = .08f) else HubPalette.Soft
    Row(Modifier.fillMaxWidth().heightIn(min = HubDimensions.TouchTarget).clip(shape)
        .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(34.dp).background(iconSurface, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
            Glyph(icon, iconTint, 18.dp)
        }
        Text(label, style = HubType.Body, color = if (destructive) HubPalette.Danger else HubPalette.Ink)
    }
}

@Composable internal fun PartCollectionSheet(
    label: String,
    collections: List<LibraryCollection>,
    busy: Boolean,
    onDismiss: () -> Unit,
    onNotes: (() -> Unit)? = null,
    onSelect: (String?, String?) -> Unit,
) {
    var creating by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    val byId = remember(collections) { collections.associateBy(LibraryCollection::id) }
    val destinations = collections.filter { it.settings.rule == null }
    val matching = destinations.filter { collectionPath(it, byId).contains(query.trim(), true) }
    PostActionSheet("$label в коллекцию", onDismiss, busy = busy) {
        if (creating) {
            OutlinedTextField(name, { name = it.take(120) }, Modifier.fillMaxWidth(),
                singleLine = true, label = { Text("Название коллекции") }, enabled = !busy)
            HubPrimaryButton("Создать и сохранить", { onSelect(null, name.trim()) },
                Modifier.fillMaxWidth().padding(top = 8.dp), enabled = name.isNotBlank() && !busy)
        } else {
            if (onNotes != null) PostAction("edit", "В заметки") { if (!busy) onNotes() }
            HubSearchField(query, { query = it.take(100) }, "Поиск коллекции", enabled = !busy)
            if (matching.isEmpty()) Text(if (query.isBlank()) "У вас пока нет коллекций" else "Коллекции не найдены",
                Modifier.padding(vertical = HubDimensions.ItemGap), style = HubType.Body)
            LazyColumn(Modifier.weight(1f, fill = false)) {
                items(matching, key = { it.id }) { collection ->
                    PostAction("folder", collectionPath(collection, byId)) { if (!busy) onSelect(collection.id, null) }
                }
            }
            PostAction("add", "Новая коллекция") { if (!busy) creating = true }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}
