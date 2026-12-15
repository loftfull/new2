package com.inspira.app.recovery

import java.text.Normalizer
import java.util.Locale
import java.util.PriorityQueue

internal enum class LibrarySearchField(val label: String) {
    Title("В заголовке"),
    Note("В заметке"),
    Tag("В тегах"),
    Topic("В теме"),
    Ocr("В распознанном тексте"),
    Text("В тексте"),
    Source("Источник"),
    Mixed("В нескольких полях"),
}

internal data class LibrarySearchHit(val entry: LibraryEntry, val field: LibrarySearchField, val snippet: String?)

private val librarySearchWords = Regex("[\\p{L}\\p{N}\\p{M}]+")
private val queryWords = Regex("[\\p{L}\\p{N}][\\p{L}\\p{N}\\p{M}]*")
private val combiningMarks = Regex("\\p{M}+")
private val accentedLatin = Regex("[\\u00C0-\\u024F\\u1E00-\\u1EFF]")
private val searchWhitespace = Regex("\\s+")

internal fun librarySearchTerms(query: String): List<String> =
    queryWords.findAll(query.take(256)).take(12).map { it.value }.toList()

internal fun searchMatchExpression(terms: List<String>): String = terms.distinct().joinToString(" ") { "\"$it*\"" }

internal fun librarySearchHighlights(text: String, query: String): List<IntRange> {
    val terms = librarySearchTerms(query).map(::foldSearchWord)
    if (terms.isEmpty()) return emptyList()
    return librarySearchWords.findAll(text).mapNotNull { match ->
        val word = foldSearchWord(match.value)
        match.range.takeIf { terms.any(word::startsWith) }
    }.toList()
}

/** Index and ranking read the same OCR revision. Removed images and superseded drafts are excluded. */
internal fun LibraryEntry.activeSearchScans(): List<String> {
    val mediaText = json.optJSONObject("recoveryMediaOcr") ?: return emptyList()
    if (mediaText.length() == 0) return emptyList()
    val activeAssets = visualAttachments.mapTo(hashSetOf()) { it.text("id") to it.text("sha256") }
    return mediaText.keys().asSequence().mapNotNull { id ->
        mediaText.optJSONObject(id)?.takeIf { (id to it.text("sha256")) in activeAssets }
            ?.let { it.text("editedText").ifBlank { it.text("text") } }
    }.toList()
}

internal fun LibraryEntry.indexedReaderSearchText(): List<String> {
    val body = readerBody
    if (hasReaderBodyOverride) return listOf(body)
    val rendered = if (body.isBlank()) readerBlocks.map { it.readerBlockText() } else listOf(body)
    return (rendered + listOf(description, sharedCaption, web?.text("readableText").orEmpty(), json.text("originalText")))
        .filter(String::isNotBlank).distinct()
}

private enum class SearchMatch { SomeTerms, AllTerms, PrefixPhrase, Phrase, WholeField }
private data class LocalSearchEvidence(val strength: SearchMatch, val start: Int, val coveredTerms: Int)
private data class RankedHit(val hit: LibrarySearchHit, val score: Int)
private val rankedHitOrder = compareByDescending<RankedHit> { it.score }
    .thenByDescending { it.hit.entry.savedAt }.thenBy { it.hit.entry.id }

internal fun rankLibrarySearch(entries: Sequence<LibraryEntry>, rawTerms: List<String>,
    tagNames: (LibraryEntry) -> List<String> = LibraryEntry::tags,
    checkCancelled: () -> Unit): List<LibrarySearchHit> {
    val terms = rawTerms.map(::foldSearchWord)
    if (terms.isEmpty()) return emptyList()
    return entries.mapNotNull {
        checkCancelled()
        rankLibraryHit(it, terms, tagNames(it), checkCancelled)
    }
        .sortedWith(rankedHitOrder)
        .map { it.hit }.toList()
}

/** Title hits whose rank cannot be displaced by body text, notes or OCR. */
internal fun rankLibraryTitlePreview(entries: Sequence<LibraryEntry>, rawTerms: List<String>, limit: Int,
    checkCancelled: () -> Unit): List<LibrarySearchHit> {
    if (limit <= 0 || rawTerms.isEmpty()) return emptyList()
    val terms = rawTerms.map(::foldSearchWord)
    val best = PriorityQueue(rankedHitOrder.reversed())
    for (entry in entries) {
        checkCancelled()
        val field = LibrarySearchField.Title
        val strength = matchLibraryField(entry.readerTitle, terms, checkCancelled)?.strength ?: continue
        val score = field.score(strength)
        if (score <= LibrarySearchField.Note.bestScore) continue
        val hit = RankedHit(LibrarySearchHit(entry, field, null), score)
        if (best.size == limit) {
            if (rankedHitOrder.compare(hit, best.peek()) >= 0) continue
            best.remove()
        }
        best.add(hit)
    }
    return best.sortedWith(rankedHitOrder).map(RankedHit::hit)
}

private fun rankLibraryHit(entry: LibraryEntry, terms: List<String>, tags: List<String>, checkCancelled: () -> Unit): RankedHit? {
    val allTerms = (1 shl terms.size) - 1
    var coveredTerms = 0
    var result = RankedHit(LibrarySearchHit(entry, LibrarySearchField.Mixed, null), 0)
    fun consider(field: LibrarySearchField, value: String, label: String? = null, keepSnippet: Boolean = true) {
        if (field.bestScore <= result.score && coveredTerms == allTerms) return
        val evidence = matchLibraryField(value, terms, checkCancelled) ?: return
        coveredTerms = coveredTerms or evidence.coveredTerms
        val score = field.score(evidence.strength)
        if (score > result.score) {
            val excerpt = label ?: if (keepSnippet) searchExcerpt(value, evidence.start) else null
            val reason = if (evidence.strength == SearchMatch.SomeTerms) LibrarySearchField.Mixed else field
            result = RankedHit(LibrarySearchHit(entry, reason, excerpt), score)
        }
    }

    consider(LibrarySearchField.Title, entry.readerTitle, keepSnippet = false)
    if (result.score > LibrarySearchField.Note.bestScore) return result
    consider(LibrarySearchField.Note, entry.note)
    tags.forEach { consider(LibrarySearchField.Tag, it) }
    val topic = listOfNotNull(entry.topic, entry.topicSection).joinToString(" › ")
    consider(LibrarySearchField.Topic, topic)
    entry.activeSearchScans().forEach { consider(LibrarySearchField.Ocr, it) }
    val readerField = if (entry.json.text("recoveryPartKind") == "Скан") LibrarySearchField.Ocr else LibrarySearchField.Text
    entry.indexedReaderSearchText().forEach { consider(readerField, it) }
    if (!entry.hasReaderBodyOverride && entry.title != entry.readerTitle) {
        consider(LibrarySearchField.Text, displayText(entry.title))
    }
    consider(LibrarySearchField.Source, entry.web?.text("author").orEmpty())
    consider(LibrarySearchField.Source, entry.url, entry.sourceLabel())
    consider(LibrarySearchField.Source, entry.source, entry.sourceLabel())
    return result.takeIf { coveredTerms == allTerms }
}

private val LibrarySearchField.priority: Int
    get() = when (this) {
        LibrarySearchField.Title -> 65
        LibrarySearchField.Note -> 56
        LibrarySearchField.Tag -> 48
        LibrarySearchField.Topic -> 42
        LibrarySearchField.Ocr -> 36
        LibrarySearchField.Text -> 28
        LibrarySearchField.Source -> 20
        LibrarySearchField.Mixed -> 0
    }

private val LibrarySearchField.bestScore: Int
    get() = if (this == LibrarySearchField.Title) 1000 else 390 + priority

private fun LibrarySearchField.score(strength: SearchMatch): Int = when (strength) {
    SearchMatch.SomeTerms -> 10 + priority
    SearchMatch.AllTerms -> if (this == LibrarySearchField.Title) 220 else 100 + priority
    SearchMatch.PrefixPhrase -> if (this == LibrarySearchField.Title) 460 else 260 + priority
    SearchMatch.Phrase -> if (this == LibrarySearchField.Title) 680 else 340 + priority
    SearchMatch.WholeField -> bestScore
}

/** Track contiguous and scattered matches in a single pass. The bit positions are query word positions. */
private fun matchLibraryField(value: String, terms: List<String>, checkCancelled: () -> Unit): LocalSearchEvidence? {
    val allTerms = (1 shl terms.size) - 1
    val lastTerm = 1 shl (terms.size - 1)
    val startOffsets = IntArray(terms.size)
    var index = 0
    var exactSequence = 0
    var prefixSequence = 0
    var allCovered = 0
    var firstTerm = -1
    var firstPrefixPhrase = -1
    var endsFirstExactPhrase = -1
    for (token in librarySearchWords.findAll(value)) {
        if (index != 0 && index % 512 == 0) checkCancelled()
        val normalized = foldSearchWord(token.value)
        var exact = 0
        var prefix = 0
        for ((bit, term) in terms.withIndex()) {
            if (normalized.startsWith(term)) {
                prefix = prefix or (1 shl bit)
                if (normalized == term) exact = exact or (1 shl bit)
            }
        }
        if (prefix != 0 && firstTerm < 0) firstTerm = token.range.first
        allCovered = allCovered or prefix
        exactSequence = ((exactSequence shl 1) or 1) and exact
        prefixSequence = ((prefixSequence shl 1) or 1) and prefix
        startOffsets[index % terms.size] = token.range.first
        if (prefixSequence and lastTerm != 0 && firstPrefixPhrase < 0) {
            firstPrefixPhrase = startOffsets[(index + 1 - terms.size) % terms.size]
        }
        if (exactSequence and lastTerm != 0) {
            val start = startOffsets[(index + 1 - terms.size) % terms.size]
            if (index + 1 != terms.size) return LocalSearchEvidence(SearchMatch.Phrase, start, allTerms)
            endsFirstExactPhrase = start
        }
        if (endsFirstExactPhrase >= 0 && index + 1 > terms.size) {
            return LocalSearchEvidence(SearchMatch.Phrase, endsFirstExactPhrase, allTerms)
        }
        index++
    }
    return when {
        endsFirstExactPhrase >= 0 -> LocalSearchEvidence(SearchMatch.WholeField, endsFirstExactPhrase, allTerms)
        firstPrefixPhrase >= 0 -> LocalSearchEvidence(SearchMatch.PrefixPhrase, firstPrefixPhrase, allTerms)
        allCovered == allTerms -> LocalSearchEvidence(SearchMatch.AllTerms, firstTerm, allCovered)
        firstTerm >= 0 -> LocalSearchEvidence(SearchMatch.SomeTerms, firstTerm, allCovered)
        else -> null
    }
}

private fun foldSearchWord(word: String): String {
    val lower = word.lowercase(Locale.ROOT)
    if (!accentedLatin.containsMatchIn(lower) && lower.none { Character.getType(it) == Character.NON_SPACING_MARK.toInt() }) return lower
    // SQLite's unicode61 removes common Latin diacritics. Keep Cyrillic letters such as ё intact.
    val folded = StringBuilder(lower.length)
    for (part in latinAndMarks.findAll(lower)) {
        val segment = part.value
        folded.append(if (segment[0] <= '\u024F' || segment[0] in '\u1E00'..'\u1EFF') {
            combiningMarks.replace(Normalizer.normalize(segment, Normalizer.Form.NFD), "")
        } else segment)
    }
    return folded.toString()
}

private val latinAndMarks = Regex(".\\p{M}*", RegexOption.DOT_MATCHES_ALL)

private fun searchExcerpt(value: String, matchStart: Int): String? {
    var start = (matchStart - 42).coerceAtLeast(0)
    val stop = (start + 150).coerceAtMost(value.length)
    if (start > 0 && !value[start - 1].isWhitespace() && !value[start].isWhitespace()) {
        while (start < matchStart && !value[start].isWhitespace()) start++
    }
    var end = stop
    if (end < value.length && !value[end - 1].isWhitespace() && !value[end].isWhitespace()) {
        while (end > (matchStart + 38).coerceAtMost(value.length) && !value[end - 1].isWhitespace()) end--
    }
    if (start < value.length && Character.isLowSurrogate(value[start])) start++
    if (end > start && Character.isHighSurrogate(value[end - 1])) end--
    if (end <= start) return null
    val excerpt = searchWhitespace.replace(value.substring(start, end), " ").trim()
    if (excerpt.isEmpty()) return null
    return (if (start > 0) "… " else "") + excerpt + (if (end < value.length) " …" else "")
}
