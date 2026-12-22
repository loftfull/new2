package com.inspira.app.recovery

internal data class RelatedMaterial(
    val entry: LibraryEntry,
    val commonTag: String?,
)

internal class RelatedMaterials(
    entries: List<LibraryEntry>,
    private val aliases: TagAliases,
    private val hiddenLegacyTags: Set<String>,
) {
    private val serviceTags = serviceTagKeys(entries)
    private val candidates = entries.filterNot(LibraryEntry::collectionOnly)
    private val byTopic = candidates.filter { it.topic != "Без темы" }.groupBy(LibraryEntry::topic)
    private val byTag: Map<String, List<LibraryEntry>> = run {
        val groups = mutableMapOf<String, MutableList<LibraryEntry>>()
        for (entry in candidates) {
            for (tag in tags(entry)) groups.getOrPut(tagKey(tag)) { mutableListOf() }.add(entry)
        }
        groups
    }

    fun forEntry(entry: LibraryEntry, limit: Int = 3): List<RelatedMaterial> {
        data class Match(val entry: LibraryEntry, val tags: MutableList<String> = mutableListOf())
        val matches = mutableMapOf<String, Match>()
        if (entry.topic != "Без темы") {
            byTopic[entry.topic].orEmpty().filter { it.id != entry.id }.forEach { matches[it.id] = Match(it) }
        }
        for (tag in tags(entry)) {
            byTag[tagKey(tag)].orEmpty().filter { it.id != entry.id }.forEach { candidate ->
                matches.getOrPut(candidate.id) { Match(candidate) }.tags.add(tag)
            }
        }
        return matches.values.sortedWith(
            compareByDescending<Match> { it.tags.size }
                .thenByDescending { entry.topic != "Без темы" && it.entry.topic == entry.topic }
                .thenByDescending { it.entry.savedAt }
                .thenBy { it.entry.id },
        ).take(limit).map { RelatedMaterial(it.entry, it.tags.firstOrNull()) }
    }

    private fun tags(entry: LibraryEntry): List<String> {
        val manual = aliases.display(entry.manualTags)
        val legacy = aliases.display(entry.automaticTags.filter(::isSemantic)).filterNot {
            tagKey(it) in hiddenLegacyTags
        }
        return cleanTags(manual + legacy).filter(::isSemantic)
    }

    private fun isSemantic(tag: String) = isImportSemanticTag(tag) && tagKey(tag) !in serviceTags
}
