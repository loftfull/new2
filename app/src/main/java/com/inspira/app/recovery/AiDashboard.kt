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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

internal data class DashboardTool(val label: String, val glyph: String, val tag: String, val open: () -> Unit)

@Composable
internal fun DashboardQuestion(session: RecoveryAiChatSession, onAttach: () -> Unit, onOpen: () -> Unit) {
    OutlinedTextField(
        session.draft, { input ->
            val bounded = recoveryAiPrefix(input.text, AiQuestionLimit)
            if (input.text == bounded) session.draft = input
            else session.draft = androidx.compose.ui.text.input.TextFieldValue(bounded, androidx.compose.ui.text.TextRange(bounded.length))
        },
        modifier = Modifier.fillMaxWidth().testTag("ai-center-question"),
        label = { Text("Вопрос к AI") }, maxLines = 3, enabled = session.pending == null,
        shape = RoundedCornerShape(HubDimensions.CardRadius),
        leadingIcon = {
            HubIcon("link", "Прикрепить материалы", onAttach, color = HubPalette.Accent,
                modifier = Modifier.testTag("ai-dashboard-attach"))
        },
        trailingIcon = {
            HubIcon(if (session.pending != null) "next" else "send-up",
                if (session.pending != null) "Открыть текущий запрос" else "Открыть диалог", onOpen,
                color = HubPalette.Accent, modifier = Modifier.testTag("ai-center-chat"))
        },
    )
}

@Composable
internal fun DashboardTools(tools: List<DashboardTool>) {
    val columns = if (LocalDensity.current.fontScale >= 1.5f) 2 else 3
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap)) {
        tools.chunked(columns).forEach { group ->
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap)) {
                group.forEach { tool ->
                    Surface(onClick = tool.open, color = HubPalette.Surface,
                        shape = RoundedCornerShape(HubDimensions.CardRadius),
                        modifier = Modifier.weight(1f).fillMaxHeight().heightIn(min = 70.dp).testTag(tool.tag)) {
                        Column(Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)) {
                            Glyph(tool.glyph, HubPalette.Accent, 22.dp)
                            Text(tool.label, style = HubType.Body, color = HubPalette.Ink, textAlign = TextAlign.Center)
                        }
                    }
                }
                repeat(columns - group.size) { Spacer(Modifier.weight(1f)) }
            }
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
    val matches by produceState<List<RelatedMaterial>?>(null, entries, source, aliases, hidden) {
        value = null
        if (source != null) value = withContext(Dispatchers.Default) { RelatedMaterials(entries, aliases, hidden).forEntry(source) }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = HubDimensions.PagePadding)) {
        HubPageHeader("Связи", back = onBack, backLabel = "К AI-центру")
        androidx.compose.foundation.lazy.LazyColumn(verticalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap)) {
            item {
                if (entries.isEmpty()) Text("В этом контексте нет материалов", style = HubType.Body, color = HubPalette.Muted)
                else PostAction("document", source?.readerTitle ?: "Выбрать материал") { selecting = true }
            }
            if (source != null && matches?.isEmpty() == true) item {
                Text("Связанных материалов по темам и тегам нет", color = HubPalette.Muted, style = HubType.Body)
            }
            if (entries.isNotEmpty()) item { PostAction("star", "План действий по материалам", onPlan) }
            matches.orEmpty().forEach { match ->
                item(match.entry.id) {
                    val explanation = match.commonTag?.let { "Общий тег · $it" } ?: "Общая тема · ${match.entry.topic}"
                    PostAction("link", "${match.entry.readerTitle}\n$explanation") { onOpen(match.entry.id) }
                }
            }
        }
    }
    if (selecting) CenterSourcePicker(entries, listOfNotNull(sourceId), 1, { selecting = false }) { selected ->
        sourceId = selected.singleOrNull()
        selecting = false
    }
}
