package com.inspira.app.recovery

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun PhotoVersionSheet(versions: PhotoVersions, store: LibraryStore, busy: Boolean, onClose: () -> Unit,
    onActivate: (String) -> Unit) {
    val rootId = versions.original.text("id")
    var selectedId by rememberSaveable(rootId) { mutableStateOf(versions.activeId) }
    var comparing by rememberSaveable(rootId) { mutableStateOf(false) }
    val selected = versions.versions.firstOrNull { it.text("id") == selectedId } ?: versions.original
    val file = store.localFile(selected)
    val originalFile = store.localFile(versions.original)
    val parent = versions.versions.firstOrNull { it.text("id") == selected.text("sourceAttachmentId") &&
        it.text("sha256") == selected.text("sourceSha256") } ?: versions.original
    val parentFile = store.localFile(parent)
    val compareSource = parentFile ?: originalFile
    if (comparing && file != null && compareSource != null) {
        PhotoResultPreview(compareSource, file, selected, if (parentFile != null) parent else versions.original) {
            comparing = false
        }
        return
    }
    PostActionSheet("Версии фото", onClose, busy) {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 350.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            itemsIndexed(versions.versions, key = { _, asset -> asset.text("id") }) { index, asset ->
                val id = asset.text("id")
                val local = remember(asset, store) { store.localFile(asset) }
                val label = when {
                    id == rootId -> "Исходное фото"
                    asset.text("imageEditModel").isNotBlank() -> "Правка ИИ ${versions.versions.size - index}"
                    asset.optJSONObject("imageEdit")?.has("documentFrame") == true -> "Документ ${versions.versions.size - index}"
                    else -> "Правка ${versions.versions.size - index}"
                }
                Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).semantics { this.selected = id == selectedId }
                    .clickable(enabled = !busy, role = Role.RadioButton) { selectedId = id },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    LocalPicture(local, "", Modifier.size(52.dp).clip(RoundedCornerShape(8.dp)), fit = true)
                    Column(Modifier.weight(1f)) {
                        Text(label, color = HubPalette.Ink, fontWeight = if (id == selectedId) FontWeight.SemiBold else FontWeight.Normal)
                        if (local == null) Text("Файл недоступен", fontSize = 12.sp, color = HubPalette.Muted)
                        else if (id == versions.activeId) Text("Показывается сейчас", fontSize = 12.sp, color = HubPalette.Muted)
                    }
                    if (id == selectedId) Glyph("check", HubPalette.Accent)
                }
            }
        }
        if (file != null && compareSource != null && selected.text("id") != rootId) {
            TextButton(onClick = { comparing = true }, enabled = !busy) {
                Text(if (parentFile != null && parent.text("id") != rootId) "Сравнить с предыдущей версией" else "Сравнить с исходником")
            }
        }
        Button(onClick = { onActivate(selected.text("id")) }, enabled = !busy && file != null && selected.text("id") != versions.activeId,
            modifier = Modifier.fillMaxWidth()) { Text("Показывать эту версию") }
    }
}
