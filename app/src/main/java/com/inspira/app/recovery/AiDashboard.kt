package com.inspira.app.recovery

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

internal data class DashboardTool(val label: String, val glyph: String, val tag: String, val detail: String, val open: () -> Unit)

@Composable
internal fun DashboardQuestion(question: androidx.compose.ui.text.input.TextFieldValue,
    onQuestion: (androidx.compose.ui.text.input.TextFieldValue) -> Unit, busy: Boolean, onAttach: () -> Unit, onOpen: () -> Unit,
) {
    OutlinedTextField(
        question, { input ->
            val bounded = recoveryAiPrefix(input.text, AiQuestionLimit)
            onQuestion(if (input.text == bounded) input
                else androidx.compose.ui.text.input.TextFieldValue(bounded, androidx.compose.ui.text.TextRange(bounded.length)))
        },
        modifier = Modifier.fillMaxWidth().testTag("ai-center-question"),
        label = { Text("Вопрос к AI") }, maxLines = 3, enabled = !busy,
        shape = RoundedCornerShape(HubDimensions.CardRadius),
        leadingIcon = {
            HubIcon("link", "Прикрепить материалы", onAttach, color = HubPalette.Accent,
                modifier = Modifier.testTag("ai-dashboard-attach"))
        },
        trailingIcon = {
            HubIcon(if (busy) "next" else "send-up", "Открыть диалог", onOpen,
                color = HubPalette.Accent, modifier = Modifier.testTag("ai-center-chat"))
        },
    )
}

@Composable
internal fun DashboardTools(tools: List<DashboardTool>) {
    val columns = if (LocalDensity.current.fontScale >= 1.5f) 1 else 2
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap)) {
        tools.chunked(columns).forEach { group ->
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap)) {
                group.forEach { tool ->
                    AiActionTile(tool.label, tool.glyph, tool.open,
                        Modifier.weight(1f).fillMaxHeight().heightIn(min = 72.dp).testTag(tool.tag), detail = tool.detail)
                }
                repeat(columns - group.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
internal fun DashboardPrimaryTools(tools: List<DashboardTool>) {
    if (tools.isEmpty()) return
    val primary = tools.first()
    val secondary = tools.drop(1)
    if (LocalDensity.current.fontScale >= 1.4f || secondary.isEmpty()) DashboardTools(tools)
    else Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AiActionTile(primary.label, primary.glyph, primary.open,
            Modifier.weight(1f).fillMaxHeight().testTag(primary.tag), detail = primary.detail, selected = true)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            secondary.forEach { tool ->
                AiActionTile(tool.label, tool.glyph, tool.open, Modifier.fillMaxWidth().testTag(tool.tag), detail = tool.detail)
            }
        }
    }
}

internal fun dashboardFocus(entries: List<LibraryEntry>): LibraryEntry? = entries.asSequence()
    .filter { it.hasResearchEvidence() && it.json.text("recoveryAiTask").isBlank() }
    .maxWithOrNull(compareBy<LibraryEntry> { it.savedAt }.thenBy { it.id })

@Composable
internal fun DashboardResult(label: String, supporting: String, entry: LibraryEntry?, store: LibraryStore,
    icon: String, onClick: () -> Unit,
) {
    val cover = entry?.localCover(store)?.takeIf { it.text("mimeType").startsWith("image/") }?.let(store::localFile)
    Surface(onClick = onClick, shape = RoundedCornerShape(HubDimensions.CardRadius), color = HubPalette.Surface,
        modifier = Modifier.fillMaxWidth().heightIn(min = HubDimensions.TouchTarget)) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AiMediaThumb(cover, icon)
            Column(Modifier.weight(1f)) {
                Text(label, style = HubType.CardTitle, color = HubPalette.Ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(supporting, style = HubType.Metadata, color = HubPalette.Muted)
            }
            Glyph("next", HubPalette.Muted, 16.dp)
        }
    }
}

@Composable
internal fun DashboardConnections(entries: List<LibraryEntry>, store: LibraryStore, onBack: () -> Unit,
    onOpen: (String) -> Unit, onPlan: () -> Unit,
) {
    var sourceId by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf<String?>(null) }
    var selecting by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val source = entries.find { it.id == sourceId }
    val aliases by store.tagAliases.collectAsState()
    val hidden by store.hiddenLegacyTagKeys.collectAsState()
    val graph by produceState<AiConnectionGraph?>(null, entries, aliases, hidden) {
        value = withContext(Dispatchers.Default) { AiConnectionGraph(entries, aliases, hidden) }
    }
    val matches by produceState<List<AiGraphEdge>?>(null, source, graph) {
        value = null
        if (source != null) value = withContext(Dispatchers.Default) { graph?.neighbors(source) }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = HubDimensions.PagePadding)) {
        HubPageHeader("Связи", back = onBack, backLabel = "К AI-центру")
        androidx.compose.foundation.lazy.LazyColumn(verticalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap)) {
            item {
                if (entries.isEmpty()) Text("В этом контексте нет материалов", style = HubType.Body, color = HubPalette.Muted)
                else PostAction("document", source?.readerTitle ?: "Выбрать материал") { selecting = true }
            }
            if (source != null && matches?.isEmpty() == true) item {
                Text("В выбранной области связи не найдены", color = HubPalette.Muted, style = HubType.Body)
            }
            if (source != null && matches.orEmpty().isNotEmpty()) item {
                AiGraphOverview(source, matches.orEmpty()) { sourceId = it }
            }
            if (entries.isNotEmpty()) item { PostAction("star", "План действий по материалам", onPlan) }
            matches.orEmpty().forEach { match ->
                item(match.entry.id) {
                    DashboardResult(match.entry.readerTitle, match.reasons.joinToString("\n"), match.entry, store, "link") { onOpen(match.entry.id) }
                }
            }
        }
    }
    if (selecting) CenterSourcePicker(entries, listOfNotNull(sourceId), 1, { selecting = false }) { selected ->
        sourceId = selected.singleOrNull()
        selecting = false
    }
}
