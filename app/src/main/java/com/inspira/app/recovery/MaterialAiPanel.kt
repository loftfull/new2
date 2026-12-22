package com.inspira.app.recovery

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MaterialAiPanel(
    entry: LibraryEntry,
    store: LibraryStore,
    attachmentId: String?,
    onAsk: (MaterialAiAction?, String?) -> Unit,
    onOriginal: () -> Unit,
    onScan: (String) -> Unit,
) {
    val context by produceState<MaterialAiContext?>(null, entry, store, attachmentId) {
        value = null
        value = withContext(Dispatchers.IO) { resolveMaterialAiContext(entry, store, attachmentId) }
    }
    val current = context ?: return
    if (!current.canAsk && current.options.isEmpty()) return
    var more by remember(entry.id, attachmentId) { mutableStateOf(false) }
    fun runAction(action: MaterialAiAction) {
        when (action) {
            MaterialAiAction.Original -> onOriginal()
            MaterialAiAction.PhotoText -> current.attachmentId?.let(onScan)
            else -> onAsk(action, current.attachmentId)
        }
    }
    val actions = current.options.filter { it.action !in setOf(MaterialAiAction.Attach, MaterialAiAction.Retry) }
    val primary = actions.filter { it.unavailable == null }.take(3)
    val extras = actions - primary.toSet()
    if (!current.canAsk && primary.isEmpty() && extras.isEmpty()) return
    Column(Modifier.fillMaxWidth().testTag("material-ai-panel")) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (current.canAsk) TextButton(
                onClick = { onAsk(null, current.attachmentId) },
                modifier = Modifier.heightIn(min = HubDimensions.TouchTarget).testTag("material-ai-ask"),
            ) {
                Glyph("star", HubPalette.Accent, 18.dp)
                Spacer(Modifier.width(6.dp))
                Text("Спросить AI", style = HubType.CardTitle)
            }
            primary.forEach { option ->
                TextButton(onClick = { runAction(option.action) }, modifier = Modifier
                    .heightIn(min = HubDimensions.TouchTarget).testTag("material-ai-${option.action.name}")) {
                    Text(option.action.label, style = HubType.Metadata)
                }
            }
            if (extras.isNotEmpty()) TextButton(onClick = { more = true }, modifier = Modifier.heightIn(min = HubDimensions.TouchTarget)) {
                Text("Ещё", style = HubType.Metadata)
            }
        }
        if (more) RecoverySheet(onDismiss = { more = false }) {
            Column(Modifier.fillMaxWidth().padding(horizontal = HubDimensions.PagePadding)) {
                RecoverySheetHeader("Действия с AI", "Закрыть действия", { more = false }, false)
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    extras.forEach { option ->
                        val unavailable = option.unavailable
                        if (unavailable == null) PostAction(option.action.icon, option.action.label) {
                            more = false
                            runAction(option.action)
                        }
                        else Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                            Text(option.action.label, style = HubType.CardTitle)
                            Text(unavailable, style = HubType.Metadata, color = HubPalette.Muted)
                        }
                    }
                }
            }
        }
    }
}
