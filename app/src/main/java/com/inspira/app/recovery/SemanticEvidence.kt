package com.inspira.app.recovery

import kotlin.math.ln
import kotlin.math.sqrt

private val boilerplate = setOf("http", "https", "instagram", "youtube", "youtu", "telegram", "facebook",
    "кадр", "речь", "ссылка", "канал", "подписывайтесь", "материал", "видео", "сегодня", "также", "только", "тогда", "если",
    "когда", "которые", "который", "которая", "чтобы", "потом", "после", "этого", "этот", "очень", "было",
    "более", "здесь", "того", "просто", "будет", "есть", "можно", "этой", "такие", "нужно", "первый",
    "that", "with", "this", "from", "your", "have", "will", "what", "they", "their", "about")

private val address = Regex("""(?i)https?://\S+|\S+@\S+""")

private fun termsOf(text: String): Sequence<Pair<String, String>> =
    researchWords(address.replace(text, " ")).asSequence()
        .filter { it.length in 4..36 && it.all(Char::isLetter) && it !in boilerplate }
        .map { (researchTermRoot(it).ifBlank { it }) to it }

// One feedback round. Two separate matching passages must support a term, and a
// candidate needs two such terms close together. A hit cannot bootstrap itself.
internal fun contextTerms(excerpts: List<String>, query: List<String>): List<String> {
    val excluded = query.map { researchTermRoot(it).ifBlank { it } }
    val support = mutableMapOf<String, Int>()
    excerpts.map { text -> termsOf(text).map { it.first }.toSet() }.distinct().forEach { keys ->
        keys.filterNot { key -> excluded.any { key.startsWith(it) } }.forEach { key ->
            support[key] = support.getOrDefault(key, 0) + 1
        }
    }
    return support.entries.filter { it.value >= 2 }
        .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
        .take(8).map { it.key }
}

internal data class ContentMatch(val id: String, val score: Double, val terms: List<String>, val otherTerms: List<String>) {
    fun explanation() = terms.zip(otherTerms).joinToString(", ") { (left, right) ->
        if (left == right || researchTermRoot(left).ifBlank { left } == researchTermRoot(right).ifBlank { right }) left
        else "$left ↔ $right"
    }
}

// An unambiguous, single-word alias set is shared with Studio. Do not map a lone
// word from a multi-word concept ("сеть", "копия") to the whole concept.
private val conceptWords = buildMap<String, String> {
    for (group in researchConcepts) {
        val aliases = group.filter { it.length >= 4 && it.all(Char::isLetter) }
        if (aliases.size > 1) for (alias in aliases) put(researchTermRoot(alias).ifBlank { alias }, "@${aliases.first()}")
    }
}

// Compact binary term vectors, scoped to a single graph. Index only evidence
// accepted by citation resolution. Never mix in URLs, raw JSON or private notes.
internal class SemanticEvidence(entries: Collection<LibraryEntry>) {
    private val vectors = entries.associate { entry ->
        val terms = linkedMapOf<String, String>()
        for (passage in entry.semanticPassages().take(48)) {
            for ((key, word) in termsOf(passage.take(1500)).take(48)) {
                terms.putIfAbsent(conceptWords[key] ?: key, word)
                if (terms.size >= 96) break
            }
            if (terms.size >= 96) break
        }
        entry.id to terms
    }
    private val documents = vectors.count { it.value.isNotEmpty() }
    private val weights = vectors.values.asSequence().flatMap { it.keys.asSequence() }
        .groupingBy { it }.eachCount().mapValues { (_, count) ->
            if (documents >= 6 && 4 * count > 3 * documents) 0.0
            else (1 + ln((documents + 1.0) / (count + 1.0))).let { it * it }
        }
    private val norms = vectors.mapValues { (_, vector) -> sqrt(vector.keys.sumOf { weights.getValue(it) }) }

    fun neighbors(id: String): List<ContentMatch> {
        val source = vectors[id] ?: return emptyList()
        val norm = norms.getValue(id)
        if (norm == 0.0) return emptyList()
        return vectors.asSequence().mapNotNull { (other, vector) ->
            if (other == id) return@mapNotNull null
            val overlap = vector.keys.filter { it in source && weights.getValue(it) > 0.0 }
            if (overlap.size < 2) return@mapNotNull null
            val score = overlap.sumOf { weights.getValue(it) } / (norm * norms.getValue(other))
            if (score < 0.16) return@mapNotNull null
            val shared = overlap.sortedByDescending(weights::getValue).take(3)
            ContentMatch(other, score, shared.map(source::getValue), shared.map(vector::getValue))
        }.sortedWith(compareByDescending<ContentMatch> { it.score }.thenBy { it.id }).take(12).toList()
    }
}
