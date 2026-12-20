package com.inspira.app.data

import com.inspira.app.domain.SavedMaterial
import com.inspira.app.domain.Tag
import com.inspira.app.domain.Topic
import java.util.Locale

data class LocalSearchResult(
    val materials: List<SavedMaterial>,
    val topics: List<Topic>,
)

/** Deterministic offline Phase-1 search over the accepted fixture library. */
object LocalLibrarySearch {
    private val materialVariants: Map<String, List<SavedMaterial>> =
        (ReferenceFixtureRepository.savedLibrary + ReferenceFixtureRepository.saved)
            .groupBy { it.id.value }

    private val materials: List<SavedMaterial> =
        materialVariants.values.map { variants -> variants.first() }

    fun queryForTopic(topic: Topic): String = normalize(topic.name)

    fun queryForTag(tag: Tag): String = normalize(tag.value)

    fun search(query: String): LocalSearchResult {
        val terms = searchTerms(query)
        if (terms.isEmpty()) {
            return LocalSearchResult(
                materials = emptyList(),
                topics = emptyList(),
            )
        }

        return LocalSearchResult(
            materials = materials.mapNotNull { canonical ->
                materialVariants.getValue(canonical.id.value)
                    .firstOrNull { variant -> variant.matchesAll(terms) }
            },
            topics = ReferenceFixtureRepository.topics.filter { topic ->
                topic.name.matchesAll(terms)
            },
        )
    }

    private fun SavedMaterial.matchesAll(terms: List<String>): Boolean =
        terms.all { term ->
            title.normalizedContains(term) ||
                tags.any { tag -> tag.value.normalizedContains(term) }
        }

    private fun String.matchesAll(terms: List<String>): Boolean =
        terms.all { term -> normalizedContains(term) }

    private fun String.normalizedContains(query: String): Boolean {
        val candidate = normalize(this)
        if (candidate.contains(query)) return true

        val queryStem = russianSearchStem(query)
        if (queryStem == query) return false

        return candidate
            .split(Regex("""[^\p{L}\p{N}]+"""))
            .any { token -> russianSearchStem(token) == queryStem }
    }

    private fun searchTerms(value: String): List<String> =
        normalize(value)
            .split(Regex("""[^\p{L}\p{N}]+"""))
            .filter { it.isNotBlank() }

    private fun russianSearchStem(token: String): String {
        if (token.length < 5) return token
        return if (token.last() in "аеёиоуыэюя") token.dropLast(1) else token
    }

    private fun normalize(value: String): String =
        value.trim()
            .removePrefix("#")
            .lowercase(Locale.ROOT)
}
