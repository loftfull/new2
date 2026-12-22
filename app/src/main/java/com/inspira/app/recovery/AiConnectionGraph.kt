package com.inspira.app.recovery

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

internal enum class AiGraphFilter(val label: String) { All("Все связи"), References("Исходники"), Catalog("Темы и теги") }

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

    fun neighbors(source: LibraryEntry, filter: AiGraphFilter = AiGraphFilter.All): List<AiGraphEdge> {
        val reasons = linkedMapOf<String, MutableSet<String>>()
        fun add(id: String, reason: String) {
            if (id != source.id && id in byId) reasons.getOrPut(id, ::linkedSetOf).add(reason)
        }
        if (filter != AiGraphFilter.Catalog) {
            targets[source.id].orEmpty().forEach { (id, links) -> links.forEach { add(id, it) } }
            incoming[source.id].orEmpty().forEach { id -> targets[id]?.get(source.id).orEmpty().forEach { add(id, it) } }
        }
        if (filter != AiGraphFilter.References) {
            related.forEntry(source, 12).forEach { match ->
                match.commonTag?.let { add(match.entry.id, "Общий тег · $it") }
                if (source.topic == match.entry.topic && source.topic != "Без темы") add(match.entry.id, "Общая тема · ${source.topic}")
            }
        }
        return reasons.entries.take(12).map { (id, reason) -> AiGraphEdge(byId.getValue(id), reason.toList()) }
    }

    fun referencePath(from: String, to: String): List<LibraryEntry> {
        if (from !in byId || to !in byId) return emptyList()
        val parent = hashMapOf(from to from)
        val queued = ArrayDeque<String>()
        queued.add(from)
        while (queued.isNotEmpty()) {
            val id = queued.removeFirst()
            if (id == to) return generateSequence(to) { node ->
                if (node == from) null else parent.getValue(node)
            }.toList().asReversed().map(byId::getValue)
            val adjacent = targets[id].orEmpty().keys + incoming[id].orEmpty()
            for (neighbor in adjacent) {
                if (neighbor in byId && parent.putIfAbsent(neighbor, id) == null) queued.add(neighbor)
            }
        }
        return emptyList()
    }
}

@Composable
internal fun AiGraphOverview(edges: List<AiGraphEdge>, store: LibraryStore,
    onOpen: (String) -> Unit, onRecenter: (String) -> Unit,
) {
    Box(Modifier.fillMaxWidth().testTag("ai-connection-graph")) {
        Canvas(Modifier.matchParentSize()) {
            val x = 8.dp.toPx()
            drawLine(HubPalette.Border, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
        }
        Column(verticalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap)) {
            edges.forEach { edge ->
                val entry = edge.entry
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Canvas(Modifier.width(18.dp).height(8.dp)) {
                        drawLine(HubPalette.Border, Offset(8.dp.toPx(), center.y),
                            Offset(size.width, center.y), 1.dp.toPx())
                    }
                    DashboardResult(entry.readerTitle, edge.reasons.joinToString(" · "), entry, store, "link",
                        modifier = Modifier.weight(1f)) { onOpen(entry.id) }
                    HubIcon("link", "Показать связи: ${entry.readerTitle}", { onRecenter(entry.id) },
                        modifier = Modifier.testTag("ai-graph-node-${entry.id}"))
                }
            }
        }
    }
}
