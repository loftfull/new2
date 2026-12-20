package com.inspira.app.recovery

import java.io.Serializable
import java.text.Collator
import java.util.Locale
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal enum class SearchDestinationKind(val title: String, val icon: String) {
    Topic("Темы", "folder"),
    Tag("Теги", "tag"),
}

internal data class SearchDestination(
    val kind: SearchDestinationKind,
    val key: String,
)

internal data class SearchDestinationMatch(
    val destination: SearchDestination,
    val label: String,
    val count: Int,
)

internal data class CatalogFiltersSnapshot(
    val sources: List<String>,
    val topic: String?,
    val filters: MaterialFilters,
    val query: String,
    val favoritesOnly: Boolean,
    val searchTag: String? = null,
) : Serializable

internal data class SearchCatalogReturn(
    val navigation: String,
    val layout: CatalogLayout,
    val selection: CatalogFiltersSnapshot,
) : Serializable

internal class SearchDestinations(
    entries: List<LibraryEntry>,
    savedTopics: List<String>,
    topicLabels: Map<String, String>,
    aliases: TagAliases,
    hiddenLegacyTags: Set<String>,
) {
    private val catalog = entries.filterNot { it.collectionOnly || it.savedInNotes || it.isNotesLink() }
    private val counts = tagUsageCounts(catalog, aliases)
    private val tags = catalogTagsByOrigin(catalog, aliases, hiddenLegacyTags)
    private val topics = catalog.groupingBy(LibraryEntry::topic).eachCount()
    private val options = mapOf(
        SearchDestinationKind.Topic to (topics.keys + savedTopics).map { topic ->
            SearchDestinationMatch(SearchDestination(SearchDestinationKind.Topic, topic),
                topicLabels[topic] ?: if (topic == "Без темы") "Входящие" else topic, topics[topic] ?: 0)
        },
        SearchDestinationKind.Tag to (tags.first + tags.second).map { tag ->
            SearchDestinationMatch(SearchDestination(SearchDestinationKind.Tag, tag), "#$tag", counts[tagKey(tag)] ?: 0)
        },
    )

    fun matches(kind: SearchDestinationKind, query: String, checkCancelled: () -> Unit = {}): List<SearchDestinationMatch> {
        val terms = librarySearchTerms(query)
        if (query.isNotBlank() && terms.isEmpty()) return emptyList()
        fun rank(label: String): Int {
            val name = label.removePrefix("#")
            return when {
                query.isBlank() -> 0
                name.equals(query.removePrefix("#"), ignoreCase = true) -> 3
                name.startsWith(query.removePrefix("#"), ignoreCase = true) -> 2
                terms.all { term -> librarySearchHighlights(name, term).isNotEmpty() } -> 1
                else -> -1
            }
        }
        val collator = Collator.getInstance(Locale.forLanguageTag("ru"))
        return options.getValue(kind).mapNotNull { item ->
            checkCancelled()
            val names = when (kind) {
                SearchDestinationKind.Topic -> listOf(item.label, item.destination.key)
                SearchDestinationKind.Tag -> listOf(item.label) + aliasesFor(item.destination.key)
            }
            val score = names.maxOf(::rank)
            if (score >= 0) item to score else null
        }.sortedWith(compareByDescending<Pair<SearchDestinationMatch, Int>> { it.second }
            .thenByDescending { it.first.count }
            .thenComparator { a, b -> collator.compare(a.first.label, b.first.label) })
            .map { it.first }
    }

    private val aliasesByTarget = aliases.rules.entries.groupBy({ tagKey(it.value) }, { it.key })
    private fun aliasesFor(tag: String): List<String> = aliasesByTarget[tagKey(tag)].orEmpty()

    suspend fun find(query: String): Map<SearchDestinationKind, List<SearchDestinationMatch>> {
        val context = currentCoroutineContext()
        return SearchDestinationKind.entries.associateWith { kind -> matches(kind, query, context::ensureActive) }
    }
}
