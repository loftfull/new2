package com.inspira.app.recovery

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Surface
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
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
    onCollection: () -> Unit = {},
    onRelated: (() -> Unit)? = null,
    onWorkspace: (() -> Unit)? = null,
    sourceAlreadyOffered: Boolean = false,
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
            MaterialAiAction.Collection -> onCollection()
            MaterialAiAction.Related -> onRelated?.invoke()
            else -> onAsk(action, current.attachmentId)
        }
    }
    val actions = current.options.filter { option ->
        option.action !in setOf(MaterialAiAction.Attach, MaterialAiAction.Retry) &&
            (option.action != MaterialAiAction.Related || onRelated != null) &&
            (option.action != MaterialAiAction.Original || !sourceAlreadyOffered)
    }
    val primary = actions.filter { it.unavailable == null }.take(2)
    val extras = actions - primary.toSet()
    if (!current.canAsk && primary.isEmpty() && extras.isEmpty()) return
    Surface(Modifier.fillMaxWidth().testTag("material-ai-panel"), shape = RoundedCornerShape(HubDimensions.CardRadius), color = HubPalette.Surface) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AiToolMark("star")
                Column(Modifier.weight(1f)) {
                    Text("Действия с AI", style = HubType.CardTitle, color = HubPalette.Ink)
                    val detail = listOfNotNull(current.subject?.label, current.localStatus).joinToString(" · ")
                    if (detail.isNotBlank()) Text(detail, style = HubType.Metadata, color = HubPalette.Muted)
                }
            }
            if (current.canAsk) AiActionTile(if (current.subject == MaterialAiSubject.Document) "Спросить об этом документе" else "Спросить об этом материале", "text", { onAsk(null, current.attachmentId) },
                Modifier.fillMaxWidth().testTag("material-ai-ask"), selected = true)
            if (primary.isNotEmpty()) {
                val wideText = LocalDensity.current.fontScale >= 1.4f
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
                    maxItemsInEachRow = if (wideText) 1 else 2) {
                    primary.forEach { option ->
                        AiActionTile(option.action.label, option.action.icon, { runAction(option.action) },
                            Modifier.weight(1f).testTag("material-ai-${option.action.name}"))
                    }
                    if (!wideText && primary.size == 1) Spacer(Modifier.weight(1f))
                }
            }
            if (extras.isNotEmpty() || onWorkspace != null) TextButton(onClick = {
                if (extras.isEmpty()) onWorkspace?.invoke() else more = true
            },
                modifier = Modifier.heightIn(min = HubDimensions.TouchTarget)) {
                Text("Все инструменты", style = HubType.Navigation)
            }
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
                    if (onWorkspace != null) PostAction("tune", "Рабочие инструменты AI") { more = false; onWorkspace() }
                }
            }
        }
}
