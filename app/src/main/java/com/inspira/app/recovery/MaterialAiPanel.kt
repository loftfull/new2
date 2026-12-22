package com.inspira.app.recovery

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Surface
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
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
    onSavedScan: (String) -> Unit,
    onPdfPage: ((String, Int) -> Unit)? = null,
    onCollection: () -> Unit = {},
    onRelated: (() -> Unit)? = null,
    onWorkspace: ((String?) -> Unit)? = null,
    sourceAlreadyOffered: Boolean = false,
) {
    val jobs by store.aiJobs.records.collectAsState()
    val latestVideoJob = jobs.firstOrNull { it.input.kind == AiJobKind.VideoLocal && entry.id in it.input.materialIds && !it.state.active }?.updatedAt
    val context by produceState<MaterialAiContext?>(null, entry, store, attachmentId, latestVideoJob) {
        value = null
        value = withContext(Dispatchers.IO) { resolveMaterialAiContext(entry, store, attachmentId) }
    }
    val current = context ?: return
    if (!current.canAsk && current.options.isEmpty()) return
    var more by rememberSaveable(entry.id, attachmentId) { mutableStateOf(false) }
    fun runAction(action: MaterialAiAction) {
        when (action) {
            MaterialAiAction.Original -> onOriginal()
            MaterialAiAction.PhotoText -> current.attachmentId?.let(onScan)
            MaterialAiAction.SavedPhotoText -> current.attachmentId?.let(onSavedScan)
            MaterialAiAction.SavedPdfText -> current.attachmentId?.let { id ->
                current.savedPdfPage?.let { page -> onPdfPage?.invoke(id, page) }
            }
            MaterialAiAction.Collection -> onCollection()
            MaterialAiAction.Related -> onRelated?.invoke()
            else -> onAsk(action, current.attachmentId)
        }
    }
    fun actionLabel(option: MaterialAiOption): String =
        if (option.action == MaterialAiAction.Slides && current.slideCoverage?.let { it.first == it.second } == true)
            "Собрать текст слайдов" else option.action.label
    val actions = current.options.filter { option ->
        option.action !in setOf(MaterialAiAction.Attach, MaterialAiAction.Retry) &&
            (option.action != MaterialAiAction.SavedPdfText || onPdfPage != null) &&
            (option.action != MaterialAiAction.Related || onRelated != null) &&
            (option.action != MaterialAiAction.Original || !sourceAlreadyOffered)
    }
    val primary = actions.filter { it.unavailable == null }.take(2)
    val extras = actions - primary.toSet()
    val featured = primary.firstOrNull()?.takeIf {
        it.action in setOf(MaterialAiAction.SavedPhotoText, MaterialAiAction.SavedPdfText, MaterialAiAction.AnalyzeVideo)
    }
    if (!current.canAsk && primary.isEmpty() && extras.isEmpty()) return
    Surface(Modifier.fillMaxWidth().testTag("material-ai-panel"), shape = RoundedCornerShape(HubDimensions.CardRadius), color = HubPalette.Surface) {
        Column(Modifier.captureHeightMotion().padding(horizontal = 10.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AiToolMark("star", size = 32.dp)
                Column(Modifier.weight(1f)) {
                    Text("Knowledge AI", style = HubType.CardTitle, color = HubPalette.Ink)
                    val status = current.slideCoverage?.let { (ready, total) -> "Распознано $ready из $total" } ?: current.localStatus
                    val detail = listOfNotNull(current.subject?.label ?: entry.format, status).joinToString(" · ")
                    if (detail.isNotBlank()) Text(detail, style = HubType.Metadata, color = HubPalette.Muted)
                }
                if (extras.isNotEmpty()) Row(
                    Modifier.heightIn(min = HubDimensions.TouchTarget).toggleable(more, role = Role.Button) { more = it }
                        .testTag("material-ai-all-tools").padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(if (more) "Свернуть" else "Все инструменты", color = HubPalette.Accent, style = HubType.Navigation,
                        modifier = Modifier.widthIn(max = 108.dp))
                    Glyph(if (more) "up" else "down", HubPalette.Accent, 16.dp)
                }
            }
            val askLabel = if (current.subject == MaterialAiSubject.Document) "Спросить об этом документе" else "Спросить об этом материале"
            if (featured != null) AiActionTile(featured.action.label, featured.action.icon, { runAction(featured.action) },
                Modifier.fillMaxWidth().testTag("material-ai-${featured.action.name}"), selected = true)
            else if (current.canAsk) AiActionTile(askLabel, "text", { onAsk(null, current.attachmentId) },
                Modifier.fillMaxWidth().testTag("material-ai-ask"), selected = true)
            if (primary.isNotEmpty()) {
                val wideText = LocalDensity.current.fontScale >= 1.4f
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
                    maxItemsInEachRow = if (wideText) 1 else 2) {
                    if (featured != null && current.canAsk) AiActionTile(
                        if (featured.action == MaterialAiAction.AnalyzeVideo) "Спросить по описанию" else "Спросить AI",
                        "text", { onAsk(null, current.attachmentId) },
                        Modifier.weight(1f).testTag("material-ai-ask"))
                    primary.filterNot { it == featured }.forEach { option ->
                        AiActionTile(actionLabel(option), option.action.icon, { runAction(option.action) },
                            Modifier.weight(1f).testTag("material-ai-${option.action.name}"))
                    }
                }
            }
            if (more && extras.isNotEmpty()) {
                extras.forEach { option ->
                    AiActionTile(actionLabel(option), option.action.icon, { runAction(option.action) },
                        Modifier.fillMaxWidth().testTag("material-ai-${option.action.name}"),
                        detail = option.unavailable, enabled = option.unavailable == null)
                }
            }
            if (onWorkspace != null && (more || extras.isEmpty())) TextButton(
                onClick = { onWorkspace(current.attachmentId) }, modifier = Modifier.heightIn(min = HubDimensions.TouchTarget),
            ) { Text("Рабочие инструменты AI", style = HubType.Navigation) }
        }
    }
}
