package com.inspira.app.recovery

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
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
    onQuestion: (androidx.compose.ui.text.input.TextFieldValue) -> Unit, busy: Boolean, onOpen: () -> Unit,
) {
    OutlinedTextField(
        question, { input ->
            val bounded = recoveryAiPrefix(input.text, AiQuestionLimit)
            onQuestion(if (input.text == bounded) input
                else androidx.compose.ui.text.input.TextFieldValue(bounded, androidx.compose.ui.text.TextRange(bounded.length)))
        },
        modifier = Modifier.fillMaxWidth().testTag("ai-center-question"),
        label = { Text("Вопрос к AI") }, maxLines = 3, enabled = !busy,
        shape = RoundedCornerShape(HubDimensions.FieldRadius),
        trailingIcon = {
            HubIcon(if (busy) "next" else "send-up", "Открыть диалог", onOpen,
                color = HubPalette.Accent, modifier = Modifier.testTag("ai-center-chat"))
        },
    )
}

@Composable
internal fun DashboardScope(label: String, mode: String, onContext: (() -> Unit)?, onRules: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stacked = maxWidth < 300.dp || LocalDensity.current.fontScale >= 1.4f
        val context: @Composable (Modifier) -> Unit = { modifier ->
            if (onContext == null) {
                Text(label, modifier.padding(vertical = HubDimensions.ItemGap), style = HubType.Body, color = HubPalette.Ink)
            } else {
                OutlinedButton(onContext, modifier.heightIn(min = HubDimensions.TouchTarget).testTag("ai-dashboard-context"),
                    shape = RoundedCornerShape(HubDimensions.FieldRadius), contentPadding = PaddingValues(horizontal = 10.dp)) {
                    Text(label, Modifier.weight(1f), style = HubType.Body, color = HubPalette.Ink,
                        maxLines = if (stacked) 3 else 2, overflow = TextOverflow.Ellipsis)
                    Glyph("down", HubPalette.Muted, 16.dp)
                }
            }
        }
        val rules: @Composable (Modifier) -> Unit = { modifier ->
            TextButton(onRules, modifier.heightIn(min = HubDimensions.TouchTarget).testTag("ai-dashboard-execution-mode"),
                contentPadding = PaddingValues(horizontal = HubDimensions.ItemGap)) {
                Glyph("tune", HubPalette.Accent, 16.dp)
                Spacer(Modifier.width(6.dp))
                Text(mode, style = HubType.Body, color = HubPalette.Accent)
            }
        }
        if (stacked) Column { context(Modifier.fillMaxWidth()); rules(Modifier) }
        else Row(horizontalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap),
            verticalAlignment = Alignment.CenterVertically) { context(Modifier.weight(1f)); rules(Modifier) }
    }
}

@Composable
internal fun DashboardTools(tools: List<DashboardTool>) = BoxWithConstraints(Modifier.fillMaxWidth()) {
    val columns = when {
        LocalDensity.current.fontScale >= 1.4f -> 1
        maxWidth < 310.dp -> 2
        else -> 3
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap)) {
        tools.chunked(columns).forEach { group ->
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap)) {
                group.forEach { tool ->
                    if (columns == 1) {
                        AiActionTile(tool.label, tool.glyph, tool.open,
                            Modifier.weight(1f).fillMaxHeight().testTag(tool.tag), detail = tool.detail)
                    } else {
                        Surface(onClick = tool.open, modifier = Modifier.weight(1f).fillMaxHeight()
                            .heightIn(min = 70.dp).testTag(tool.tag), shape = RoundedCornerShape(HubDimensions.CardRadius),
                            color = HubPalette.Surface) {
                            Column(Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)) {
                                AiToolMark(tool.glyph, size = 30.dp)
                                Text(tool.label, style = HubType.Navigation, color = HubPalette.Ink,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                            }
                        }
                    }
                }
                repeat(columns - group.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

internal fun dashboardFocus(entries: List<LibraryEntry>): LibraryEntry? = entries.asSequence()
    .filter { it.hasResearchEvidence() && it.json.text("recoveryAiTask").isBlank() }
    .maxWithOrNull(compareBy<LibraryEntry> { it.savedAt }.thenBy { it.id })

@Composable
internal fun DashboardResult(label: String, supporting: String?, entry: LibraryEntry?, store: LibraryStore,
    icon: String, modifier: Modifier = Modifier, onClick: () -> Unit,
) {
    val cover = entry?.localCover(store)?.takeIf { it.text("mimeType").startsWith("image/") }?.let(store::localFile)
    Surface(onClick = onClick, shape = RoundedCornerShape(HubDimensions.CardRadius), color = HubPalette.Surface,
        modifier = modifier.fillMaxWidth().heightIn(min = HubDimensions.TouchTarget)) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AiMediaThumb(cover, icon)
            Column(Modifier.weight(1f)) {
                Text(label, style = HubType.CardTitle, color = HubPalette.Ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (!supporting.isNullOrBlank()) Text(supporting, style = HubType.Metadata, color = HubPalette.Muted)
            }
            Glyph("next", HubPalette.Muted, 16.dp)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DashboardConnections(entries: List<LibraryEntry>, store: LibraryStore, onBack: () -> Unit,
    onOpen: (String) -> Unit, onPlan: (List<String>) -> Unit,
) {
    var sourceId by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf<String?>(null) }
    var selecting by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var filter by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(AiGraphFilter.All) }
    var choosingPath by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var destinationId by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf<String?>(null) }
    val source = entries.find { it.id == sourceId }
    val aliases by store.tagAliases.collectAsState()
    val hidden by store.hiddenLegacyTagKeys.collectAsState()
    val graph by produceState<AiConnectionGraph?>(null, entries, aliases, hidden) {
        value = null
        value = withContext(Dispatchers.Default) { AiConnectionGraph(entries, aliases, hidden) }
    }
    val matches by produceState<List<AiGraphEdge>?>(null, source, graph, filter) {
        value = null
        val current = graph
        if (source != null && current != null) value = withContext(Dispatchers.Default) {
            val base = current.neighbors(source, filter)
            if (filter == AiGraphFilter.Semantic)
                current.withNeuralNeighbors(source, base, store.neuralDirectory) { coroutineContext.ensureActive() }
            else base
        }
    }
    val path by produceState<List<LibraryEntry>?>(null, source, graph, destinationId) {
        value = null
        val target = destinationId
        if (source != null && target != null) value = withContext(Dispatchers.Default) { graph?.referencePath(source.id, target) }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = HubDimensions.PagePadding)) {
        HubPageHeader("Связи", back = onBack, backLabel = "К AI-центру") {
            if (source != null) HubIcon("search", "Выбрать другой материал", { selecting = true })
        }
        androidx.compose.foundation.lazy.LazyColumn(verticalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap),
            contentPadding = PaddingValues(bottom = HubDimensions.PagePadding)) {
            item {
                if (entries.isEmpty()) HubScreenState("link", "В этой области нет материалов")
                else if (source == null) HubPrimaryButton("Выбрать материал", { selecting = true }, glyph = "link")
                else DashboardResult(source.readerTitle, "В центре графа", source, store, "document") { onOpen(source.id) }
            }
            if (source != null) item {
                FlowRow(Modifier.fillMaxWidth(), maxItemsInEachRow = if (LocalDensity.current.fontScale >= 1.6f) 1 else 2,
                    horizontalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    AiGraphFilter.entries.forEach { option ->
                        val active = filter == option
                        Surface(onClick = { filter = option }, shape = RoundedCornerShape(HubDimensions.FieldRadius),
                            color = if (active) HubPalette.Accent else HubPalette.Surface,
                            modifier = Modifier.weight(1f).fillMaxRowHeight().heightIn(min = HubDimensions.TouchTarget)) {
                            Box(Modifier.padding(6.dp), contentAlignment = Alignment.Center) {
                                Text(option.label, style = HubType.Navigation,
                                    color = if (active) androidx.compose.ui.graphics.Color.White else HubPalette.Ink)
                            }
                        }
                    }
                }
            }
            if (source != null && matches == null) item { Text("Ищем связи…", style = HubType.Body) }
            if (source != null && matches?.isEmpty() == true) item {
                HubScreenState("link", "Связей в этой области пока нет")
            }
            if (source != null && matches.orEmpty().isNotEmpty()) item {
                AiGraphOverview(matches.orEmpty(), store, onOpen) { destinationId = null; sourceId = it }
            }
            if (source?.hasResearchEvidence() == true && matches.orEmpty().any { it.entry.hasResearchEvidence() }) item {
                PostAction("star", "План по связанным материалам") {
                    onPlan(listOf(source.id) + matches.orEmpty().asSequence().map(AiGraphEdge::entry)
                        .filter(LibraryEntry::hasResearchEvidence).map(LibraryEntry::id).toList())
                }
            }
            if (source != null && entries.size > 1) item { PostAction("search", "Найти путь по ссылкам") { choosingPath = true } }
            path?.let { chain ->
                if (chain.isEmpty()) item { Text("Путь по сохранённым ссылкам не найден", style = HubType.Body) }
                else chain.forEachIndexed { index, entry ->
                    item("path-$index") { DashboardResult(entry.readerTitle, "Шаг ${index + 1} из ${chain.size}", entry, store, "link") { onOpen(entry.id) } }
                }
            }
        }
    }
    if (selecting) CenterSourcePicker(entries, listOfNotNull(sourceId), 1, { selecting = false }) { selected ->
        destinationId = null
        sourceId = selected.singleOrNull()
        selecting = false
    }
    if (choosingPath) CenterSourcePicker(entries.filterNot { it.id == sourceId }, listOfNotNull(destinationId), 1,
        { choosingPath = false }) { selected -> destinationId = selected.singleOrNull(); choosingPath = false }
}
