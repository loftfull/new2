package com.inspira.app.recovery

import org.json.JSONObject
import java.util.Locale
import java.util.PriorityQueue

internal const val AiResearchScanKind = "Текст с изображения"
private val researchWord = Regex("""[\p{L}\p{N}][\p{L}\p{N}\p{M}]*""")
private val researchFiller = setOf("какие", "какой", "какая", "какое", "каких", "сравни", "сравнить", "найди", "найти",
    "покажи", "почему", "помоги", "можно", "материалы", "источники", "нужно", "есть", "this", "that", "which", "could",
    "would", "what", "with", "from", "find", "compare", "please")

// Small, curated bilingual concept vocabulary. It widens recall without a network request or an embedding model.
internal val researchConcepts = listOf(
    listOf("ocr", "распознавание текста", "извлечение текста", "optical character recognition", "tesseract"),
    listOf("транскрипция", "расшифровка речи", "субтитры", "транскрипт", "transcript", "subtitles", "captions"),
    listOf("резервная копия", "бэкап", "backup", "сохранение архива"),
    listOf("нейросеть", "нейронная сеть", "ии", "ai", "neural network", "machine learning", "машинное обучение"),
    listOf("бюджет", "смета", "расходы", "стоимость", "cost", "budget", "expense"),
    listOf("керамика", "керамическая плитка", "кафель", "ceramic", "tiling"),
    listOf("доступность", "скринридер", "screen reader", "accessibility", "talkback"),
    listOf("поиск", "поисковая выдача", "search", "retrieval"),
    listOf("локально", "автономно", "офлайн", "без интернета", "offline", "on-device"),
)

internal fun researchWords(value: String): List<String> = researchWord.findAll(value)
    .map { it.value.lowercase(Locale.ROOT).replace('ё', 'е') }.toList()

internal fun researchTerms(question: String): List<String> = researchWords(question.take(400))
    .filter { (it.length >= 3 || it in setOf("ии", "ai")) && it !in researchFiller }.distinct().take(12)

private data class ResearchCandidate(val entry: LibraryEntry, val source: AiCenterSource, val score: Int)
private data class ResearchText(val kind: String, val body: String, val asset: JSONObject? = null,
    val marks: List<Pair<Int, AiVideoMark>> = emptyList(), val documentPage: Int? = null)
private data class ResearchWindow(val offset: Int, val exact: Int, val concepts: Int) {
    val score: Int get() = exact * 6 + concepts * 3
}
private val researchOrder = compareByDescending<ResearchCandidate> { it.score }
    .thenByDescending { it.entry.savedAt }.thenBy { it.entry.id }

internal fun LibraryStore.selectResearchSources(
    question: String,
    allowedIds: Set<String>,
    checkCancelled: () -> Unit = {},
): List<AiCenterSource> {
    val lexical = lexicalSources(question, allowedIds, checkCancelled)
    if (allowedIds.isEmpty() || researchTerms(question).isEmpty() || !semanticInstalled(neuralDirectory)) return lexical
    val sources = lexical.filter { it.id in allowedIds }.toMutableList()
    val alternatives = ArrayList<AiCenterSource>()
    for (entry in entries.value) {
        checkCancelled()
        if (sources.size >= 48) break
        if (entry.id !in allowedIds) continue
        val evidence = entry.researchEvidence().filter { it.body.isNotBlank() }.take(4).toList()
        for ((index, part) in evidence.withIndex()) {
            if (sources.any { it.id == entry.id && it.kind == part.kind && it.documentPage == part.documentPage &&
                it.attachmentId == part.asset?.text("id").orEmpty() }) continue
            val source = aiCenterSource(entry, part.kind, part.body, part.asset, excerptStart = 0)
            val item = source.copy(documentPage = part.documentPage, videoMarks = part.marks
                .filter { it.first < source.excerpt.length }.map { it.second }.take(AiVideoMarkLimit))
            if (index == 0 && sources.none { it.id == entry.id }) sources.add(item)
            else if (alternatives.size < 48) alternatives.add(item)
        }
        if (sources.size >= 32 && sources.size + alternatives.size >= 48) break
    }
    sources.addAll(alternatives.take(48 - sources.size))
    if (sources.isEmpty()) return lexical
    val scores = try {
        LocalSemanticSearch.scores(neuralDirectory, question.take(400),
            sources.map {
                val body = it.excerpt.take(750)
                if (body.startsWith(it.title, ignoreCase = true)) body else it.title.take(100) + " " + body
            }, checkCancelled)
    } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
    catch (_: Exception) { return lexical }
    catch (_: LinkageError) { return lexical }
    checkCancelled()
    return fuseResearchResults(lexical, sources.zip(scores), allowedIds)
}

internal fun fuseResearchResults(lexical: List<AiCenterSource>, scored: List<Pair<AiCenterSource, Float>>,
    allowed: Set<String>): List<AiCenterSource> {
    val neural = scored.filter { it.first.id in allowed && it.second.isFinite() && it.second >= .62f }
        .sortedByDescending { it.second }.distinctBy { it.first.id }.take(4).map { it.first }
    val direct = lexical.filter { it.id in allowed }
    return (direct.take(1) + neural.take(2) + direct.drop(1) + neural.drop(2))
        .distinctBy { it.id }.take(AiResearchSourceLimit)
}

private fun LibraryStore.lexicalSources(question: String, allowedIds: Set<String>,
    checkCancelled: () -> Unit): List<AiCenterSource> {
    val terms = researchTerms(question)
    if (terms.isEmpty()) return emptyList()
    val questionWords = researchWords(question.take(400))
    val concepts = researchConcepts.map { group -> group.map(::researchWords) }.filter { group ->
        group.any { containsResearchPhrase(questionWords, it) }
    }
    val expandedTerms = (terms + concepts.flatten().flatten().filter { it.length >= 3 }).distinct().take(32)
    val queryRoots = terms.map(::researchTermRoot).filter(String::isNotBlank).distinct()
    val vocabulary = expandedTerms.plus(queryRoots).distinct().take(40)
    val direct = rankedResearchSources(vocabulary, terms, concepts, allowedIds, checkCancelled, feedback = false)
    if (direct.size !in 2 until AiResearchSourceLimit) return direct
    val supports = direct.mapNotNull { source ->
        val window = hitWindow(source.excerpt, terms, concepts, checkCancelled)
        if (window.score == 0) null else source.excerpt.substring(
            (window.offset - 160).coerceAtLeast(0), (window.offset + 240).coerceAtMost(source.excerpt.length))
    }
    val hints = contextTerms(supports, vocabulary)
    if (hints.size < 2) return direct
    val remainingIds = allowedIds - direct.map { it.id }.toSet()
    if (remainingIds.isEmpty()) return direct
    val indirect = rankedResearchSources(hints, hints, emptyList(), remainingIds, checkCancelled, feedback = true)
    return direct + indirect.take(AiResearchSourceLimit - direct.size)
}

private fun LibraryStore.rankedResearchSources(
    vocabulary: List<String>, terms: List<String>, concepts: List<List<List<String>>>,
    allowedIds: Set<String>, checkCancelled: () -> Unit, feedback: Boolean,
): List<AiCenterSource> {
    val best = PriorityQueue(researchOrder.reversed())
    for (entry in researchCandidates(vocabulary, allowedIds, checkCancelled)) {
        checkCancelled()
        val title = if (feedback) 0 else hitWindow(entry.readerTitle, terms, concepts, checkCancelled).score
        val catalog = if (feedback) 0 else hitWindow((entry.tags + entry.topic + listOfNotNull(entry.topicSection)).joinToString(" "), terms, concepts,
            checkCancelled).score
        var candidate: ResearchCandidate? = null
        for (evidence in entry.researchEvidence()) {
            checkCancelled()
            val body = evidence.body.trim()
            if (body.isBlank()) continue
            val window = hitWindow(body, terms, concepts, checkCancelled, feedback)
            if (feedback && window.exact < 2) continue
            if (title == 0 && catalog == 0 && window.score == 0) continue
            val start = (window.offset - 160).coerceIn(0, (body.length - AiResearchExcerptLimit).coerceAtLeast(0))
            val safeStart = if (start > 0 && body[start].isLowSurrogate()) start - 1 else start
            val source = aiCenterSource(entry, evidence.kind, body, evidence.asset, excerptStart = safeStart)
                .copy(documentPage = evidence.documentPage)
            val marks = evidence.marks.filter { (offset) -> offset in safeStart until safeStart + source.excerpt.length }
                .map { (_, mark) -> mark }.take(AiVideoMarkLimit)
            val score = window.score * 4 + title * 3 + catalog
            if (candidate == null || score > candidate.score) {
                candidate = ResearchCandidate(entry, source.copy(videoMarks = marks), score)
            }
        }
        if (candidate == null) continue
        if (best.size < AiResearchSourceLimit) best.add(candidate)
        else if (researchOrder.compare(candidate, best.peek()) < 0) {
            best.remove()
            best.add(candidate)
        }
    }
    return best.sortedWith(researchOrder).map(ResearchCandidate::source)
}

private fun containsResearchPhrase(words: List<String>, phrase: List<String>): Boolean =
    phrase.isNotEmpty() && (0..words.size - phrase.size).any { start ->
        phrase.indices.all { startsWithResearchTerm(words[start + it], phrase[it]) }
    }

private val russianResearchEnding = Regex("(?:иями|ями|ами|ыми|ими|ого|ему|ому|ией|иям|иях|ость|ться|ать|ять|ить|еть|ов|ев|ей|ам|ям|ах|ях|ое|ая|ую|ий|ый|ие|ии|ия|ию|ом|ем|ою|ею|а|я|ы|и|у|ю|е|о)$")

internal fun researchTermRoot(term: String): String =
    if (term.length >= 6 && term.all { it in 'а'..'я' }) {
        term.replace(russianResearchEnding, "").takeIf { it.length >= 5 }.orEmpty()
    } else ""

private fun startsWithResearchTerm(word: String, term: String): Boolean =
    if (term.length <= 3) word == term else word.startsWith(term)

private fun hitWindow(value: String, terms: List<String>, concepts: List<List<List<String>>>,
    checkCancelled: () -> Unit, feedback: Boolean = false): ResearchWindow {
    val span = if (feedback) 280 else AiResearchExcerptLimit - 240
    if (value.isBlank()) return ResearchWindow(0, 0, 0)
    val positions = researchWord.findAll(value).map { it.range.first to it.value.lowercase(Locale.ROOT).replace('ё', 'е') }.toList()
    val exactTerms = terms.map { it to researchTermRoot(it) }
    val events = mutableListOf<Pair<Int, Int>>()
    positions.forEachIndexed { index, (offset, word) ->
        if (index % 256 == 0) checkCancelled()
        val wordRoot = researchTermRoot(word)
        exactTerms.forEachIndexed { i, (term, root) ->
            val matches = if (feedback) wordRoot.ifBlank { word } == term
                else startsWithResearchTerm(word, term) || root.isNotEmpty() && (word == root || wordRoot == root)
            if (matches) events += offset to i
        }
        concepts.forEachIndexed { i, phrases ->
            if (phrases.any { phrase -> index + phrase.size <= positions.size &&
                    phrase.indices.all { startsWithResearchTerm(positions[index + it].second, phrase[it]) } }) {
                events += offset to (terms.size + i)
            }
        }
    }
    var best = ResearchWindow(0, 0, 0)
    val frequencies = IntArray(terms.size + concepts.size)
    var exact = 0
    var related = 0
    var left = 0
    events.forEachIndexed { right, (offset, term) ->
        if (right % 256 == 0) checkCancelled()
        if (frequencies[term]++ == 0) { if (term < terms.size) exact++ else related++ }
        while (offset - events[left].first >= span) {
            val removed = events[left++].second
            if (--frequencies[removed] == 0) { if (removed < terms.size) exact-- else related-- }
        }
        val window = ResearchWindow(events[left].first, exact, related)
        if (window.score > best.score) best = window
    }
    return best
}

internal fun LibraryEntry.researchScanText(asset: JSONObject): String? =
    activeMediaOcr(asset)?.mediaOcrText()?.takeIf(String::isNotBlank)

private fun LibraryEntry.researchEvidence(): Sequence<ResearchText> = sequence {
    val videos = visualAttachments.filter { it.text("mimeType").startsWith("video/") }
    val videoPost = videos.isNotEmpty() || youtubeVideoId(url) != null || instagramPostIdentity(url)?.first in setOf("reel", "tv")
    if (videoPost) {
        val targets: List<JSONObject?> = if (videos.isEmpty()) listOf(null) else videos
        for (asset in targets) {
            val transcript = availableVideoTranscript(asset?.text("id"))
            if (transcript != null) {
                var offset = 0
                val marks = transcript.cues.mapNotNull { cue ->
                    val time = cue.startMs
                    val mark = time?.let { offset to AiVideoMark(it, false) }
                    offset += cue.text.length + (time?.let { playbackTime(it).length + 3 } ?: 0) + 1
                    mark
                }
                yield(ResearchText("Транскрипция", formatCenterTranscript(transcript), asset, marks))
            }
            if (asset != null) videoKnowledge(asset)?.let {
                yield(ResearchText(AiIndexedVideoKind, it.body, asset, it.marks))
            }
        }
    } else {
        yield(ResearchText(if (authoredNote) "Заметка" else "Фрагмент текста", aiCenterMaterialText(this@researchEvidence)))
    }
    val profile = MaterialIntelligence(this@researchEvidence)
    for (page in profile.pages) yield(ResearchText(AiPdfPageKind, page.text, page.asset, documentPage = page.number))
    for (scan in profile.scans) yield(ResearchText(AiResearchScanKind, scan.text, scan.asset))
}

internal data class GraphExcerpt(val location: String, val text: String)

// Resolve both sides inside this graph's snapshot. Never display the entire private payload.
internal fun LibraryEntry.graphExcerpt(terms: List<String>): GraphExcerpt? {
    val roots = terms.map { researchTermRoot(it).ifBlank { it } }.toSet()
    var best = 0
    var result: GraphExcerpt? = null
    for (evidence in researchEvidence().take(48)) {
        val text = evidence.body.take(1500)
        val words = researchWord.findAll(text).filter {
            val word = it.value.lowercase(Locale.ROOT).replace('ё', 'е')
            researchTermRoot(word).ifBlank { word } in roots
        }.toList()
        for (hit in words) {
            val offset = hit.range.first
            val count = words.filter { it.range.first in offset..offset + 120 }.map { it.value.lowercase(Locale.ROOT) }.distinct().size
            if (count <= best) continue
            best = count
            val mark = evidence.marks.lastOrNull { it.first <= offset }
            val location = evidence.documentPage?.let { "Страница $it" } ?: mark?.second?.label ?: evidence.kind
            val start = maxOf(mark?.first ?: 0, offset - 42)
            val end = minOf(text.length, offset + 158)
            val from = if (start > 0 && text[start].isLowSurrogate()) start - 1 else start
            val to = if (end < text.length && text[end].isLowSurrogate()) end - 1 else end
            result = GraphExcerpt(location, (if (from > 0) "…" else "") +
                text.substring(from, to).trim() + if (to < evidence.body.length) "…" else "")
        }
    }
    return result
}

internal fun LibraryEntry.semanticPassages(): Sequence<String> =
    researchEvidence().map { it.body }.filter(String::isNotBlank)

internal fun LibraryEntry.hasResearchEvidence(): Boolean = researchEvidence().any { it.body.isNotBlank() }

internal fun LibraryEntry.defaultResearchSource(): AiCenterSource? = researchEvidence().firstOrNull { it.body.isNotBlank() }
    ?.let { evidence ->
        val source = aiCenterSource(this, evidence.kind, evidence.body, evidence.asset, excerptStart = 0)
        source.copy(documentPage = evidence.documentPage, videoMarks = evidence.marks.takeWhile { (offset) -> offset < source.excerpt.length }
            .map { (_, mark) -> mark }.take(AiVideoMarkLimit))
    }

internal fun LibraryEntry.hasAiEditorSource(): Boolean =
    aiCenterMaterialText(this).isNotBlank() || hasResearchEvidence()

internal fun LibraryEntry.aiEditorSource(): AiCenterSource? {
    val text = aiCenterMaterialText(this)
    if (text.isBlank()) return defaultResearchSource()
    val kind = if (hasReaderBodyOverride) "Текст с правками пользователя" else "Сохранённый текст"
    return aiCenterSource(this, kind, text)
}

internal const val ResearchPdfPagesKey = "recoveryResearchPdfPages"
internal data class ResearchPdfPage(val asset: JSONObject, val number: Int, val text: String, val grid: List<List<String>>? = null, val truncated: Boolean = false)

internal fun LibraryEntry.researchPdfPages(): Sequence<ResearchPdfPage> =
    json.optJSONArray(ResearchPdfPagesKey)?.objects().orEmpty().asSequence().take(40).mapNotNull { raw ->
        val asset = referencedAiAsset(this, raw.text("id"), raw.text("sha256")) ?: return@mapNotNull null
        val page = raw.optInt("page")
        val text = raw.text("text")
        if (asset.text("mimeType") == "application/pdf" && page > 0 && text.isNotBlank()) ResearchPdfPage(asset, page, text, raw.ocrGrid(), raw.optBoolean("truncated")) else null
    }

internal fun LibraryEntry.researchPdfPage(asset: JSONObject, page: Int): String? = savedPdfPage(asset, page)?.text

internal fun LibraryEntry.savedPdfPage(asset: JSONObject, page: Int): ResearchPdfPage? =
    researchPdfPages().firstOrNull { it.number == page && it.asset.text("id") == asset.text("id") &&
        it.asset.text("sha256") == asset.text("sha256") }

private val numericCitation = Regex("""(?<![!\[])\[(\d{1,4})\](?![\[(])""")
private val explicitResearchQuote = Regex(
    """(«[^»]+»|“[^”]+”|(?<![\p{L}\p{N}])"[^"]+"|„[^“]+“)\s*(?:\(\s*\[(\d{1,4})\]\s*\)|\[(\d{1,4})\](?![\[(]))""",
)
private val quoteWhitespace = Regex("""[\p{Z}\s]+""")

internal fun verifiedResearchAnswer(text: String, sources: List<AiCenterSource>): String {
    var invalid = false
    var unverifiedQuote = false
    val quotesChecked = explicitResearchQuote.replace(text) { match ->
        val source = sources.getOrNull(match.groupValues[2].ifEmpty { match.groupValues[3] }.toInt() - 1)
        val quotedText = match.groupValues[1]
        val quote = quotedText.drop(1).dropLast(1).replace(quoteWhitespace, " ").trim()
        if (source != null && quote.isNotBlank() && source.excerpt.replace(quoteWhitespace, " ").contains(quote)) match.value
        else {
            unverifiedQuote = true
            "$quotedText (дословность не подтверждена)"
        }
    }
    val verified = numericCitation.replace(quotesChecked) { match ->
        if (match.groupValues[1].toInt() in 1..sources.size) match.value else {
            invalid = true
            "[источник не подтверждён]"
        }
    }
    return buildString {
        append(verified.trim())
        if (invalid) append("\n\nНекоторые ссылки модели не соответствовали выбранным источникам.")
        if (unverifiedQuote) append("\n\nНекоторые прямые цитаты отсутствуют в указанных фрагментах.")
        if (sources.isNotEmpty() && usedResearchCitations(verified, sources.size).isEmpty()) {
            append("\n\nОтвет не содержит ссылок на приложенные источники.")
        }
    }
}

internal fun usedResearchCitations(text: String, sourceCount: Int): Set<Int> = numericCitation.findAll(text)
    .map { it.groupValues[1].toInt() }.filter { it in 1..sourceCount }.toSet()
