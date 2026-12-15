package com.inspira.app.recovery

private val sourceCaptionLine = Regex(
    """^@?[A-Za-z0-9._]{1,30} on [A-Za-z]+ \d{1,2}, \d{4}:\s*""",
    RegexOption.IGNORE_CASE,
)
private val paragraphGap = Regex("\\n[ \\t]*\\n+")
private val sentenceGap = Regex("""(?<=[.!?…])\s+(?=[\p{Lu}«“])""")
private val abbreviation = Regex("""(?:\b[\p{L}]|\b(?:см|рис|стр|им|ул|гг))\.$""", RegexOption.IGNORE_CASE)
private val listStart = Regex("""^\s*(?:[-•–]|\d{1,3}[.)])\s+.+""")

internal data class ReadingParagraph(val text: String, val heading: Boolean = false)

internal fun readingParagraphs(text: String, cleanInstagramCaption: Boolean): List<ReadingParagraph> {
    val normalized = text.replace("\r\n", "\n").replace('\r', '\n').trim()
    val caption = if (cleanInstagramCaption && sourceCaptionLine.containsMatchIn(normalized)) {
        val body = normalized.replaceFirst(sourceCaptionLine, "").trim()
        if (body.startsWith('"') && (body.endsWith('"') || body.endsWith("\"."))) {
            body.drop(1).removeSuffix(".").removeSuffix("\"").trim()
        } else body
    } else normalized
    return caption.split(paragraphGap).flatMap { paragraph ->
        val lines = paragraph.lines().map(String::trim).filter(String::isNotBlank)
        if (lines.isEmpty()) return@flatMap emptyList()
        if (lines.size == 1) return@flatMap divideDenseParagraph(lines.single()).map { ReadingParagraph(it) }
        val formatted = mutableListOf<ReadingParagraph>()
        val pending = mutableListOf<String>()
        fun flush() {
            formatted += divideDenseParagraph(pending.joinToString("\n")).map { ReadingParagraph(it) }
            pending.clear()
        }
        for ((index, line) in lines.withIndex()) {
            val heading = line.length in 4..70 && index < lines.lastIndex && lines[index + 1].length > 60 &&
                line.last() !in ".?!…;" && !line.startsWith("#")
            if (heading || listStart.matches(line)) {
                flush()
                formatted += ReadingParagraph(line, heading)
            } else pending += line
        }
        flush()
        formatted
    }
}

private fun divideDenseParagraph(text: String): List<String> {
    if (text.isBlank()) return emptyList()
    if (text.length <= 440 || text.contains("://") || text.contains("```")) return listOf(text)
    var start = 0
    val chunks = mutableListOf<String>()
    for (boundary in sentenceGap.findAll(text)) {
        val end = boundary.range.first
        if (end - start < 240 || abbreviation.containsMatchIn(text.substring(maxOf(start, end - 12), end))) continue
        chunks += text.substring(start, end)
        start = boundary.range.last + 1
    }
    if (start < text.length) chunks += text.substring(start)
    return chunks
}
