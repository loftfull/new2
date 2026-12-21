package com.inspira.app.recovery

import java.util.Locale
import java.util.PriorityQueue

private val researchWord = Regex("""[\p{L}\p{N}][\p{L}\p{N}\p{M}]*""")
private val researchFiller = setOf("какие", "какой", "какая", "какое", "каких", "сравни", "сравнить", "найди", "найти",
    "покажи", "почему", "помоги", "можно", "материалы", "источники", "нужно", "есть", "this", "that", "which", "could",
    "would", "what", "with", "from", "find", "compare", "please")

internal fun researchTerms(question: String): List<String> =
    researchWord.findAll(question.take(400)).map { it.value.lowercase(Locale.ROOT) }
        .filter { it.length >= 3 && it !in researchFiller }.distinct().take(12).toList()

private data class ResearchCandidate(val entry: LibraryEntry, val source: AiCenterSource, val score: Int)
private val researchOrder = compareByDescending<ResearchCandidate> { it.score }
    .thenByDescending { it.entry.savedAt }.thenBy { it.entry.id }

internal fun LibraryStore.selectResearchSources(
    question: String,
    allowedIds: Set<String>,
    checkCancelled: () -> Unit = {},
): List<AiCenterSource> {
    val terms = researchTerms(question)
    val best = PriorityQueue(researchOrder.reversed())
    for (entry in researchCandidates(terms, allowedIds, checkCancelled)) {
        checkCancelled()
        val body = aiCenterMaterialText(entry)
        if (body.isBlank()) continue
        val titleMatches = matchingResearchTerms(entry.readerTitle, terms)
        val occurrences = mutableListOf<Pair<Int, Int>>()
        researchWord.findAll(body).forEachIndexed { index, word ->
            if (index % 256 == 0) checkCancelled()
            val folded = word.value.lowercase(Locale.ROOT)
            terms.forEachIndexed { termIndex, term ->
                if (folded.startsWith(term)) occurrences += word.range.first to termIndex
            }
        }
        var bestCount = 0
        var bestOffset = 0
        val window = IntArray(terms.size)
        var distinct = 0
        var left = 0
        for (right in occurrences.indices) {
            if (right % 256 == 0) checkCancelled()
            val (offset, term) = occurrences[right]
            if (window[term]++ == 0) distinct++
            while (offset - occurrences[left].first >= AiResearchExcerptLimit - 240) {
                if (--window[occurrences[left++].second] == 0) distinct--
            }
            if (distinct > bestCount) {
                bestCount = distinct
                bestOffset = occurrences[left].first
            }
        }
        if (titleMatches == 0 && bestCount == 0) continue
        val start = (bestOffset - 160).coerceIn(0, (body.length - AiResearchExcerptLimit).coerceAtLeast(0))
        val safeStart = if (start > 0 && body[start].isLowSurrogate()) start - 1 else start
        val source = aiCenterSource(entry, if (entry.authoredNote) "Заметка" else "Фрагмент текста",
            body, excerptStart = safeStart)
        val candidate = ResearchCandidate(entry, source, titleMatches * 3 + bestCount * 4)
        if (best.size < AiResearchSourceLimit) best.add(candidate)
        else if (researchOrder.compare(candidate, best.peek()) < 0) {
            best.remove()
            best.add(candidate)
        }
    }
    return best.sortedWith(researchOrder).map(ResearchCandidate::source)
}

private fun matchingResearchTerms(value: String, terms: List<String>): Int {
    val words = researchWord.findAll(value.lowercase(Locale.ROOT)).map { it.value }.toList()
    return terms.count { term -> words.any { it.startsWith(term) } }
}
