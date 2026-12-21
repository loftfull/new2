package com.inspira.app.recovery

import java.time.LocalDate
import java.time.ZoneId

internal data class FilterTagOption(val label: String, val count: Int)

internal data class FilterEvaluation(
    val entries: List<LibraryEntry>,
    val formats: Map<String, Int>,
    val notes: Map<String, Int>,
    val tags: List<FilterTagOption>,
)

internal class FilterQueryEngine(
    entries: List<LibraryEntry>,
    private val aliases: TagAliases,
    checkCancelled: () -> Unit = {},
) {
    private data class Material(
        val entry: LibraryEntry, val format: String, val note: String, val savedAt: Long, val tags: Set<String>,
    )

    private val materials = buildList {
        val ids = hashSetOf<String>()
        for (entry in entries) {
            checkCancelled()
            if (entry.id.isNotEmpty() && !ids.add(entry.id)) continue
            add(Material(entry, entry.filterFormat(), if (entry.note.isBlank()) FilterWithoutNote else FilterWithNote,
                entry.savedAt, aliases.display(entry.manualTags).toTags()))
        }
    }
    val isLarge: Boolean get() = materials.size >= 400
    private val tagLabels by lazy { alphabeticalTags(aliases.display(materials.flatMap { it.entry.manualTags })) }

    private fun List<String>.toTags(): Set<String> = mapTo(hashSetOf(), ::tagKey).apply { remove("") }

    fun matching(
        filters: MaterialFilters, zone: ZoneId, today: LocalDate, checkCancelled: () -> Unit = {},
    ): List<LibraryEntry> =
        evaluate(filters, zone, today, includeCounts = false, checkCancelled).entries

    fun evaluate(
        filters: MaterialFilters,
        zone: ZoneId = ZoneId.systemDefault(),
        today: LocalDate = LocalDate.now(zone),
        checkCancelled: () -> Unit = {},
    ): FilterEvaluation = evaluate(filters, zone, today, includeCounts = true, checkCancelled)

    private fun evaluate(
        filters: MaterialFilters, zone: ZoneId, today: LocalDate, includeCounts: Boolean, checkCancelled: () -> Unit,
    ): FilterEvaluation {
        val (start, end) = filters.period?.range(today) ?: (filters.from to filters.to)
        val (firstDay, afterLastDay) = savedDayBounds(start, end, zone)
        val selectedTags = aliases.display(filters.tags).toTags()
        val selectedFormats = filters.formats.filter { it in materialFormats }.toSet()
        val selectedNotes = filters.notes.toSet()
        val results = ArrayList<LibraryEntry>()
        val formatCounts = mutableMapOf<String, Int>()
        val noteCounts = mutableMapOf<String, Int>()
        val tagCounts = mutableMapOf<String, Int>()
        for (material in materials) {
            checkCancelled()
            val entry = material.entry
            if (!matchesTopicSection(entry, filters.section)) continue
            if (firstDay != null && material.savedAt < firstDay || afterLastDay != null && material.savedAt >= afterLastDay) continue
            val formatMatches = selectedFormats.isEmpty() || material.format in selectedFormats
            val noteMatches = selectedNotes.isEmpty() || material.note in selectedNotes
            val tagMatches = selectedTags.isEmpty() || when (filters.tagMatch) {
                FilterTagMatch.Any -> selectedTags.any { it in material.tags }
                FilterTagMatch.All -> material.tags.containsAll(selectedTags)
            }
            if (formatMatches && noteMatches && tagMatches) results.add(entry)
            if (includeCounts) {
                if (noteMatches && tagMatches) formatCounts.increment(material.format)
                if (formatMatches && tagMatches) noteCounts.increment(material.note)
                if (formatMatches && noteMatches) material.tags.forEach(tagCounts::increment)
            }
        }
        return FilterEvaluation(results, formatCounts, noteCounts,
            if (includeCounts) tagLabels.map { FilterTagOption(it, tagCounts[tagKey(it)] ?: 0) } else emptyList())
    }
}

private fun MutableMap<String, Int>.increment(key: String) {
    this[key] = (this[key] ?: 0) + 1
}
