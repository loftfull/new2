package com.inspira.app.recovery

import android.content.Context
import java.util.Locale

private val ambiguousOcrUnit = Regex("""(?<![\p{L}\p{N}])[0-9]+(?:[.,][0-9]+)?[ \u00a0]?[рp](?![\p{L}\p{N}])""", RegexOption.IGNORE_CASE)

internal fun ambiguousOcrUnits(text: String): List<String> = ambiguousOcrUnit.findAll(text).map { it.value }.distinct().take(4).toList()

internal data class ProofreadingOptions(
    val grammar: Boolean = true,
    val punctuation: Boolean = true,
    val spacing: Boolean = true,
    val letterCase: Boolean = false,
) {
    val any get() = grammar || punctuation || spacing || letterCase
}

/** Offline, conservative corrections. All results remain an editable proposal. */
internal class OcrProofreader(private val russian: Set<String>, private val english: Set<String>) {
    private val protected = Regex(
        """https?://\S+|[\w.%+\-]+@[\w.\-]+\.[A-Za-z]{2,}|(?:[A-Za-z0-9-]+\.)+[A-Za-z]{2,}(?:/\S*)?|[@#][\p{L}\p{N}_]+|`[^`\n]+`|[\p{L}\p{N}]+(?:[_/][\p{L}\p{N}_./]+)+""",
        RegexOption.IGNORE_CASE,
    )
    private val token = Regex("""[\p{L}\p{N}]+""")
    private val grammarRules = listOf(
        "врят +ли|врядли" to "вряд ли",
        "нав(е|и)рно[еи]" to "наверное",
        "изза" to "из-за",
        "в +общемто" to "в общем-то",
        "(?:втечении|в течении) (дня|недели|месяца|года|часа|двух|тр[её]х)" to "в течение $1",
        "не смотря на то" to "несмотря на то",
        "(он|она|реб[её]нок) учиться" to "$1 учится",
        "(нужно|можно|хочет|должен|должна) учится" to "$1 учиться",
        "зделать" to "сделать",
        "сдесь" to "здесь",
        "будующее" to "будущее",
        "teh" to "the",
        "recieve" to "receive",
        "definately" to "definitely",
        "(could|should|would) of" to "$1 have",
        "(you|we|they) is" to "$1 are",
        "(he|she) are" to "$1 is",
        "i (am|was|have|had|can|will|would|should|think|know|want|like|need|see)" to "I $1",
    ).map(::boundedRule)
    private val punctuationRules = listOf(
        "(для того)( +)(чтобы)" to "$1, $3",
        "(не знаю|не знал|не знала|я думаю|я знаю|он сказал|она сказала|понятно)( +)(что)" to "$1, $3",
        "(не уверен|не уверена|мы знаем|я заметил|я заметила)( +)(что)" to "$1, $3",
    ).map(::boundedRule)

    private fun boundedRule(rule: Pair<String, String>): Pair<Regex, String> {
        val (pattern, replacement) = rule
        return Regex("(?<![\\p{L}\\p{N}_])(?:$pattern)(?![\\p{L}\\p{N}_])", RegexOption.IGNORE_CASE) to replacement
    }

    fun revise(
        source: String,
        options: ProofreadingOptions = ProofreadingOptions(),
        wholeParagraph: Boolean = true,
    ): String {
        if (!options.any) return source
        val enabledRules = grammarRules.takeIf { options.grammar }.orEmpty() +
            punctuationRules.takeIf { options.punctuation }.orEmpty()
        var fenced = false
        var sentenceStart = wholeParagraph
        return source.replace("\r\n", "\n").split("\n").joinToString("\n") { line ->
            if (line.trimStart().startsWith("```")) {
                fenced = !fenced
                return@joinToString line
            }
            if (line.isBlank()) sentenceStart = wholeParagraph
            if (fenced || line.isBlank() || line.startsWith("    ") || line.startsWith('\t') || line.trimStart().startsWith("# ")) return@joinToString line
            val spans = protected.findAll(line).toList()
            var index = 0
            val corrected = buildString {
                for (match in spans) {
                    append(reviseLine(line.substring(index, match.range.first), options, enabledRules))
                    append(match.value)
                    index = match.range.last + 1
                }
                append(reviseLine(line.substring(index), options, enabledRules))
            }.let { if (options.spacing && wholeParagraph) it.trimEnd() else it }
            val result = when {
                options.letterCase -> normalizeSentenceCaps(corrected, sentenceStart)
                sentenceStart && options.grammar -> sentenceCase(corrected)
                else -> corrected
            }
            sentenceStart = wholeParagraph && corrected.lastOrNull() in listOf('.', '!', '?')
            result
        }.let { if (options.punctuation && wholeParagraph) completeParagraphs(it) else it }
    }

    private fun reviseLine(
        text: String,
        options: ProofreadingOptions,
        enabledRules: List<Pair<Regex, String>>,
    ): String {
        var value = if (options.spacing) text.replace(Regex("[ \u00a0]+(?=[,;:!?])"), "")
            .replace(Regex("(?<=[\\p{L}]),(?=[\\p{L}])"), ", ")
            .replace(Regex("(?<=[\\p{L}])[ \t]{2,}(?=[\\p{L}])"), " ")
        else text
        for ((regex, replacement) in enabledRules) {
            value = regex.replace(value) { match ->
                val revised = capture.replace(replacement) { group ->
                    match.groupValues[group.groupValues[1].toInt()]
                }
                preserveWordCase(match.value, revised)
            }
        }
        if (options.letterCase) value = token.replace(value) { match -> normalizeMixedCase(match.value) }
        if (!options.grammar) return value
        return token.replace(value) { match ->
            val word = match.value
            val dictionary = when {
                word.all { it in 'а'..'я' || it == 'ё' } -> russian
                word.all { it in 'a'..'z' } -> english
                else -> return@replace word
            }
            if (word.length !in 5..40 || word in dictionary) return@replace word
            val candidates = buildSet {
                for (i in 0 until word.lastIndex) {
                    val swapped = word.toCharArray()
                    swapped[i] = word[i + 1]
                    swapped[i + 1] = word[i]
                    val suggestion = swapped.concatToString()
                    if (suggestion in dictionary) add(suggestion)
                }
                for (i in 1 until word.length) {
                    if (word[i] != word[i - 1]) continue
                    val suggestion = word.removeRange(i, i + 1)
                    if (suggestion in dictionary) add(suggestion)
                }
            }
            candidates.singleOrNull() ?: word
        }
    }

    private fun languageDictionary(word: String): Set<String> = when {
        word.all { it in 'а'..'я' || it == 'ё' } -> russian
        word.all { it in 'a'..'z' } -> english
        else -> emptySet()
    }

    private fun normalizeMixedCase(word: String): String {
        if (word.length < 4 || word.any { !it.isLetter() } || word.none(Char::isLowerCase) ||
            word.drop(1).none(Char::isUpperCase) || word in mixedCaseNames) return word
        val lower = word.lowercase(Locale.ROOT)
        if (lower !in languageDictionary(lower)) return word
        return if (word.first().isUpperCase()) lower.replaceFirstChar(Char::uppercaseChar) else lower
    }

    private fun normalizeSentenceCaps(line: String, initial: Boolean): String {
        val quoted = protected.findAll(line).map { it.range }.toList()
        var start = initial
        var previous = ""
        var cursor = 0
        var protectedIndex = 0
        return token.replace(line) { match ->
            val range = match.range
            val gap = line.substring(cursor, range.first)
            cursor = range.last + 1
            while (protectedIndex < quoted.size && quoted[protectedIndex].last < range.first) protectedIndex++
            val shielded = protectedIndex < quoted.size && range.first in quoted[protectedIndex]
            val word = match.value
            val followsPunctuation = terminalGap.containsMatchIn(gap) &&
                (previous.length > 2 || gap.trim().firstOrNull() in listOf('!', '?'))
            val result = if (shielded || word in mixedCaseNames || word.none(Char::isLetter)) word
                else if (start || followsPunctuation) word.replaceFirstChar(Char::uppercaseChar)
                else if (word.first().isUpperCase() && word.drop(1).all(Char::isLowerCase) &&
                    word.lowercase(Locale.ROOT) in commonOcrWords) word.lowercase(Locale.ROOT)
                else word
            start = false
            previous = word
            result
        }
    }

    private fun sentenceCase(line: String): String {
        val leading = line.indexOfFirst(Char::isLetter)
        if (leading < 0 || listMarker.containsMatchIn(line.trimStart()) || protected.find(line)?.range?.first == leading) return line
        if (line.trimStart().firstOrNull() != line.getOrNull(leading)) return line
        return line.replaceRange(leading, leading + 1, line[leading].uppercaseChar().toString())
    }

    private fun completeParagraphs(text: String): String = text.split("\n\n").joinToString("\n\n") { paragraph ->
        val tail = paragraph.lineSequence().lastOrNull().orEmpty().trimEnd()
        val prose = tail.count(Char::isWhitespace) >= 4 &&
            tail.firstOrNull()?.isLetter() == true && tail.lastOrNull()?.isLetter() == true &&
            protected.find(tail)?.range?.last != tail.lastIndex
        if (prose && "```" !in paragraph && !listMarker.containsMatchIn(paragraph.trimStart())) paragraph.trimEnd() + "." else paragraph
    }

    private fun preserveWordCase(before: String, after: String): String = when {
        before.none(Char::isLowerCase) -> after.uppercase()
        before.firstOrNull()?.isUpperCase() == true -> after.replaceFirstChar(Char::uppercaseChar)
        else -> after
    }

    companion object {
        private val capture = Regex("""\$([1-9])""")
        private val listMarker = Regex("^(?:[-–•#]|\\d+[.)])\\s")
        private val terminalGap = Regex("""[.!?…][»”"')\]]*\s+""")
        private val mixedCaseNames = setOf("iPhone", "iPad", "macOS", "iOS", "GitHub", "ChatGPT", "OpenAI", "YouTube", "eSIM", "OAuth", "кВт", "МВт")
        private val commonOcrWords = setOf("дождь", "сегодня", "завтра", "нужно", "можно", "пример", "текст", "текста",
            "результат", "проверка", "предложение", "работает", "который", "которые", "после", "перед", "только",
            "the", "and", "with", "from", "into", "today", "tomorrow", "because", "text", "example", "result", "reading")
        @Volatile private var shared: OcrProofreader? = null

        fun load(context: Context): OcrProofreader = shared ?: synchronized(this) {
            shared ?: OcrProofreader(loadWords(context, "ru"), loadWords(context, "en")).also { shared = it }
        }

        private fun loadWords(context: Context, language: String): Set<String> =
            context.assets.open("ocr/proof/$language-frequency.txt").bufferedReader().useLines { lines ->
                lines.map { it.substringBefore(' ') }.toSet()
            }
    }
}
