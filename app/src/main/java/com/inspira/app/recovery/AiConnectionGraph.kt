package com.inspira.app.recovery

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

internal data class AiGraphEdge(val entry: LibraryEntry, val reasons: List<String>)

internal class AiConnectionGraph(entries: List<LibraryEntry>, aliases: TagAliases, hidden: Set<String>) {
    private val byId = entries.associateBy(LibraryEntry::id)
    private val related = RelatedMaterials(entries, aliases, hidden)
    private val targets = entries.associate { entry -> entry.id to buildMap<String, MutableSet<String>> {
        entry.noteMaterialIds.forEach { getOrPut(it, ::linkedSetOf).add("Ссылка из заметки") }
        entry.aiCenterReferences().forEach { reference ->
            val id = reference.text("materialId")
            val target = byId[id]
            if (target != null && resolveAiCenterReferenceTarget(reference, listOf(target))?.materialId == id) {
                getOrPut(id, ::linkedSetOf).add("Исходник результата AI")
            }
        }
    } }
    private val incoming = targets.flatMap { (source, links) -> links.keys.map { it to source } }
        .groupBy(Pair<String, String>::first, Pair<String, String>::second)

    fun neighbors(source: LibraryEntry): List<AiGraphEdge> {
        val reasons = linkedMapOf<String, MutableSet<String>>()
        fun add(id: String, reason: String) {
            if (id != source.id && id in byId) reasons.getOrPut(id, ::linkedSetOf).add(reason)
        }
        targets[source.id].orEmpty().forEach { (id, links) -> links.forEach { add(id, it) } }
        incoming[source.id].orEmpty().forEach { id -> targets[id]?.get(source.id).orEmpty().forEach { add(id, it) } }
        related.forEntry(source).forEach { match ->
            match.commonTag?.let { add(match.entry.id, "Общий тег · $it") }
            if (source.topic == match.entry.topic && source.topic != "Без темы") add(match.entry.id, "Общая тема · ${source.topic}")
        }
        return reasons.entries.take(12).map { (id, reason) -> AiGraphEdge(byId.getValue(id), reason.toList()) }
    }
}

@Composable
internal fun AiGraphOverview(source: LibraryEntry, edges: List<AiGraphEdge>, onRecenter: (String) -> Unit) {
    if (edges.isEmpty() || LocalDensity.current.fontScale >= 1.5f) return
    val nodes = edges.take(4)
    Box(Modifier.fillMaxWidth().testTag("ai-connection-graph")) {
        Canvas(Modifier.matchParentSize()) {
            val mid = size.width / 2
            val line = 2.dp.toPx()
            drawLine(HubPalette.Border, Offset(mid, 36.dp.toPx()), Offset(mid, size.height - 22.dp.toPx()), line)
            nodes.chunked(2).forEachIndexed { index, row ->
                val y = if (index == 0) 52.dp.toPx() else size.height - 27.dp.toPx()
                drawLine(HubPalette.Border, Offset(size.width / 4, y), Offset(if (row.size == 1) mid else 3 * size.width / 4, y), line)
            }
        }
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(13.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Text(recoveryAiPrefix(source.readerTitle, 80), style = HubType.CardTitle, maxLines = 1, modifier = Modifier.padding(8.dp))
            nodes.chunked(2).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { edge ->
                        AiActionTile(recoveryAiPrefix(edge.entry.readerTitle, 60), "link", { onRecenter(edge.entry.id) },
                            Modifier.weight(1f).testTag("ai-graph-node-${edge.entry.id}"))
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}
