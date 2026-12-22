package com.inspira.app.recovery

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

internal enum class AiGraphFilter(val label: String) { All("Все связи"), References("Исходники"), Catalog("Темы и теги"), Semantic("По содержанию") }

internal data class GraphComparison(val source: LibraryEntry, val left: GraphExcerpt, val right: GraphExcerpt)
internal data class AiGraphEdge(val entry: LibraryEntry, val reasons: List<String>, val comparison: GraphComparison? = null)

internal class AiConnectionGraph(entries: List<LibraryEntry>, aliases: TagAliases, hidden: Set<String>) {
    private val byId = entries.associateBy(LibraryEntry::id)
    private val semantic by lazy { SemanticEvidence(byId.values) }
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
        if (source.id !in byId) return emptyList()
        val comparisons = mutableMapOf<String, GraphComparison>()
        val reasons = linkedMapOf<String, MutableSet<String>>()
        fun add(id: String, reason: String) {
            if (id != source.id && id in byId) reasons.getOrPut(id, ::linkedSetOf).add(reason)
        }
        if (filter == AiGraphFilter.All || filter == AiGraphFilter.References) {
            targets[source.id].orEmpty().forEach { (id, links) -> links.forEach { add(id, it) } }
            incoming[source.id].orEmpty().forEach { id -> targets[id]?.get(source.id).orEmpty().forEach { add(id, it) } }
        }
        if (filter == AiGraphFilter.All || filter == AiGraphFilter.Semantic) {
            semantic.neighbors(source.id).forEach { match ->
                add(match.id, "Похожее содержание · " + match.explanation())
                if (filter == AiGraphFilter.Semantic) {
                    val center = byId.getValue(source.id)
                    val left = center.graphExcerpt(match.terms)
                    val right = byId.getValue(match.id).graphExcerpt(match.otherTerms)
                    if (left != null && right != null) comparisons[match.id] = GraphComparison(center, left, right)
                }
            }
        }
        if (filter == AiGraphFilter.All || filter == AiGraphFilter.Catalog) {
            related.forEntry(source, 12).forEach { match ->
                match.commonTag?.let { add(match.entry.id, "Общий тег · $it") }
                if (source.topic == match.entry.topic && source.topic != "Без темы") add(match.entry.id, "Общая тема · ${source.topic}")
            }
        }
        return reasons.entries.take(12).map { (id, reason) -> AiGraphEdge(byId.getValue(id), reason.toList(), comparisons[id]) }
    }

    /** Suggestions remain separate from explicit links and cannot create a reference path. */
    fun withNeuralNeighbors(source: LibraryEntry, base: List<AiGraphEdge>, directory: java.io.File,
        checkCancelled: () -> Unit): List<AiGraphEdge> {
        if (!semanticInstalled(directory)) return base
        val center = byId[source.id] ?: return base
        val left = center.defaultResearchSource() ?: return base
        val candidates = byId.values.asSequence().filter { it.id != center.id }
            .mapNotNull { item -> checkCancelled(); item.defaultResearchSource() }.take(48).toList()
        if (candidates.isEmpty()) return base
        val scores = try {
            LocalSemanticSearch.scores(directory, left.excerpt.take(600), candidates.map { it.excerpt.take(600) }, checkCancelled)
        } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
        catch (_: Exception) { return base }
        catch (_: LinkageError) { return base }
        checkCancelled()
        return mergeNeuralEdges(center, left, base, candidates.zip(scores))
    }

    internal fun mergeNeuralEdges(center: LibraryEntry, anchor: AiCenterSource, base: List<AiGraphEdge>,
        candidates: List<Pair<AiCenterSource, Float>>): List<AiGraphEdge> {
        if (anchor.id != center.id || center.id !in byId) return base
        fun quote(source: AiCenterSource) = GraphExcerpt(source.kind + (source.documentPage?.let { " · стр. $it" } ?: ""),
            recoveryAiPrefix(source.excerpt, 260))
        val related = candidates.filter { (source, score) ->
            score.isFinite() && score >= .70f && source.id in byId && source.id != center.id && source.excerpt.isNotBlank()
        }.sortedByDescending { it.second }.distinctBy { it.first.id }.take(4).map { (source, _) ->
            val known = base.firstOrNull { it.entry.id == source.id }
            AiGraphEdge(byId.getValue(source.id), known?.reasons.orEmpty() + "Сходство по версии RuBERT",
                known?.comparison ?: GraphComparison(center, quote(anchor), quote(source)))
        }
        return (related + base).distinctBy { it.entry.id }.take(12)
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
                edge.comparison?.let { pair ->
                    val expanded = androidx.compose.runtime.remember(pair.source.id, entry.id) {
                        androidx.compose.runtime.mutableStateOf(false)
                    }
                    Column(Modifier.fillMaxWidth().padding(start = 18.dp)) {
                        androidx.compose.material3.TextButton(
                            onClick = { expanded.value = !expanded.value },
                            modifier = Modifier.heightIn(min = HubDimensions.TouchTarget),
                        ) {
                            androidx.compose.material3.Text(if (expanded.value) "Свернуть сравнение" else "Почему связаны",
                                color = HubPalette.Accent)
                        }
                        androidx.compose.animation.AnimatedVisibility(expanded.value) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(pair.source to pair.left, entry to pair.right).forEach { (item, excerpt) ->
                                    androidx.compose.material3.Text(item.readerTitle + " · " + excerpt.location,
                                        style = HubType.Metadata, color = HubPalette.Muted)
                                    androidx.compose.material3.Text(excerpt.text, style = HubType.Body, color = HubPalette.Ink)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
