package com.inspira.app.recovery

import kotlin.math.abs

internal data class OcrFragment(val left: Int, val top: Int, val right: Int, val bottom: Int, val text: String) {
    val height get() = bottom - top
    val center get() = (top + bottom) / 2f
}

internal fun arrangeOcrText(fragments: List<OcrFragment>): String {
    val rows = mutableListOf<MutableList<OcrFragment>>()
    for (fragment in fragments.sortedWith(compareBy<OcrFragment> { it.center }.thenBy { it.left })) {
        val row = rows.asReversed().firstOrNull { members ->
            val anchor = members.first()
            val height = minOf(anchor.height, fragment.height)
            abs(anchor.center - fragment.center) <= .34f * height ||
                (minOf(anchor.bottom, fragment.bottom) - maxOf(anchor.top, fragment.top) >= .65f * height &&
                    abs(anchor.bottom - fragment.bottom) <= .24f * maxOf(anchor.height, fragment.height))
        }
        if (row == null) rows += mutableListOf(fragment) else row += fragment
    }
    return buildString {
        var previous: OcrFragment? = null
        for (row in rows.sortedBy { members -> members.minOf { it.top } }) {
            val segments = mutableListOf<MutableList<OcrFragment>>()
            for (fragment in row.sortedBy { it.left }) {
                val part = segments.lastOrNull()
                if (part != null && fragment.left - part.maxOf { it.right } <= 3f * fragment.height) {
                    part += fragment
                } else segments += mutableListOf(fragment)
            }
            for (parts in segments) {
                val line = OcrFragment(parts.first().left, parts.minOf { it.top }, parts.maxOf { it.right },
                    parts.maxOf { it.bottom }, parts.joinToString(" ") { it.text.trim() })
                previous?.let { last ->
                    val gap = line.top - last.bottom
                    val height = maxOf(last.height, line.height)
                    val separate = line.left > last.right + height || last.left > line.right + height
                    val paragraph = separate || gap > height * .60f ||
                        (gap > height * .24f && last.text.lastOrNull() in listOf('.', '!', '?', '»'))
                    append(if (paragraph) "\n\n" else "\n")
                }
                append(normalizeOcrLetters(line.text))
                previous = line
            }
        }
    }
}

internal fun hasOcrColumnLayout(fragments: List<OcrFragment>): Boolean {
    if (fragments.size < 8) return false
    val median = fragments.map(OcrFragment::height).sorted()[fragments.size / 2].coerceAtLeast(1)
    val sorted = fragments.sortedBy(OcrFragment::center)
    val boundaries = mutableMapOf<Int, Int>()
    var start = 0
    while (start < sorted.size) {
        var end = start + 1
        while (end < sorted.size && sorted[end].center - sorted[start].center <= .70f * median) end++
        val columns = sorted.subList(start, end).sortedBy(OcrFragment::left)
        val starts = columns.zipWithNext().mapNotNull { (before, after) ->
            if (after.left - before.right > 2.6f * median) after.left / median else null
        }.distinct()
        for (boundary in starts) {
            val count = (boundaries[boundary] ?: 0) + 1
            boundaries[boundary] = count
            if (count + (boundaries[boundary - 1] ?: 0) >= 4 ||
                count + (boundaries[boundary + 1] ?: 0) >= 4) return true
        }
        start = end
    }
    return false
}

private val ocrWord = Regex("[A-Za-zА-Яа-яЁё]+")
private val cyrillicLookalikes = "АВЕКМНОРСТУХаеорсух"
private val latinLookalikes = "ABEKMHOPCTYXaeopcyx"

private fun normalizeOcrLetters(text: String): String = ocrWord.replace(text) { match ->
    val word = match.value
    val english = word.count { it in 'A'..'Z' || it in 'a'..'z' }
    val russian = word.length - english
    if (english == 0 || russian == 0 || word.length < 4) return@replace word
    val useLatin = english >= russian * 2
    val useCyrillic = russian >= english * 2
    if (!useLatin && !useCyrillic) return@replace word
    val source = if (useLatin) cyrillicLookalikes else latinLookalikes
    val replacement = if (useLatin) latinLookalikes else cyrillicLookalikes
    val minority = word.filter { if (useLatin) it in 'А'..'я' || it in "Ёё" else it in 'A'..'Z' || it in 'a'..'z' }
    if (minority.any { it !in source }) word
    else word.map { char -> source.indexOf(char).let { if (it >= 0) replacement[it] else char } }.joinToString("")
}

private val tableNumber = Regex("""^(\d{1,3})[.)]?(?:\s+|$)(.*)$""")
private val bareTableCommand = Regex("""^([/|\[][A-Za-z][A-Za-z0-9_-]{1,30})$""")
private val tableCommand = Regex("""^([/|\[]?[A-Za-z][A-Za-z0-9_-]{1,30})\s*[:：](?:\s*(.*))$""")

internal fun arrangeOcrTable(fragments: List<OcrFragment>): String? {
    val boxes = fragments.filter { it.height > 0 && it.text.isNotBlank() }
    if (boxes.size < 9) return null
    val median = boxes.map { it.height }.sorted()[boxes.size / 2]
    data class Anchor(val box: OcrFragment, val number: String, val command: String, val inline: String)
    val anchors = boxes.mapNotNull { box ->
        val number = tableNumber.matchEntire(box.text.trim())
        val rest = number?.groupValues?.get(2).orEmpty()
        val candidate = rest.ifBlank { box.text.trim() }
        val command = tableCommand.matchEntire(candidate) ?: bareTableCommand.matchEntire(candidate) ?: return@mapNotNull null
        val prefix = command.groupValues[1]
        // Punctuation may be missing from a command. Require a column of aligned commands before grouping.
        Anchor(box, number?.groupValues?.get(1).orEmpty(), "/" + prefix.trimStart('/', '|', '['), command.groupValues.getOrNull(2).orEmpty())
    }
    val reference = anchors.maxByOrNull { anchor ->
        anchors.count { abs(it.box.left - anchor.box.left) <= median * 1.3f }
    } ?: return null
    val rows = anchors.filter { abs(it.box.left - reference.box.left) <= median * 1.3f }.sortedBy { it.box.center }
    if (rows.size < 3 || rows.zipWithNext().any { (a, b) -> b.box.center - a.box.center < median * 1.15f }) return null

    val anchorBoxes = rows.map { it.box }.toSet()
    val rightOfCommands = rows.map { it.box.right }.sorted()[rows.size / 2] + median
    val content = boxes.filter { box ->
        box !in anchorBoxes && box.left > rightOfCommands && box.bottom > rows.first().box.top &&
            box.text.any(Char::isLetterOrDigit)
    }.sortedBy { it.center }
    if (content.isEmpty()) return null
    val numbers = boxes.filter { it.left + median / 2 < reference.box.left && tableNumber.matches(it.text.trim()) }
    val bodyByRow = Array(rows.size) { mutableListOf<OcrFragment>() }
    for (part in content) {
        // A taller command cell can be vertically centered between two description baselines.
        // In that case the first baseline still belongs to the row immediately below it.
        val rowIndex = rows.indexOfLast { it.box.center - median * .88f <= part.center }
        if (rowIndex >= 0) bodyByRow[rowIndex] += part
    }
    if (bodyByRow.count { it.isNotEmpty() } + rows.count { it.inline.isNotBlank() } < rows.size * .7f) return null
    val heading = boxes.filter { it.bottom < rows.first().box.top - median * .5f }
        .let(::arrangeOcrText).replace(Regex("\n+"), " ")
    val observedNumbers = rows.map { row -> row.number.ifBlank {
        numbers.minByOrNull { abs(it.center - row.box.center) }?.takeIf { abs(it.center - row.box.center) < median }
            ?.let { tableNumber.matchEntire(it.text.trim())?.groupValues?.get(1) }.orEmpty()
    } }
    // Only fill a missing index when surrounding detected numbers agree on a sequence.
    val spacing = rows.zipWithNext { first, second -> second.box.center - first.box.center }.sorted()
    val regularSpacing = spacing[spacing.size / 2]
    if (spacing.any { it > regularSpacing * 1.9f }) return null
    val sequence = observedNumbers.mapIndexedNotNull { i, value -> value.toIntOrNull()?.minus(i) }
    val offset = sequence.firstOrNull()?.takeIf { sequence.size >= 3 && sequence.all { other -> other == it } }
    return buildString {
        if (heading.isNotBlank()) append(heading).append("\n\n")
        rows.forEachIndexed { index, row ->
            if (index > 0) append('\n')
            val number = observedNumbers[index].ifBlank { offset?.plus(index)?.toString().orEmpty() }
            if (number.isNotBlank()) append(number).append(". ")
            append(row.command).append(':')
            val body = arrangeOcrText(bodyByRow[index]).replace(Regex("\n+"), " ")
            val description = listOf(row.inline, body).map(String::trim).filter(String::isNotBlank).joinToString(" ")
            if (description.isNotBlank()) append(' ').append(normalizeOcrLetters(description))
        }
    }
}

// Wide gutters and recurring column starts are required before presenting a grid.
internal fun detectOcrGrid(fragments: List<OcrFragment>): List<List<String>>? =
    detectOcrGridCells(fragments)?.map { row -> row.map { it.text } }

internal fun detectOcrGridCells(fragments: List<OcrFragment>): List<List<OcrFragment>>? {
    val boxes = fragments.filter { it.height > 0 && it.text.isNotBlank() }
    if (boxes.size !in 6..2_000) return null
    val rowHeight = boxes.map(OcrFragment::height).sorted()[boxes.size / 2]
    val rows = mutableListOf<MutableList<OcrFragment>>()
    boxes.sortedBy(OcrFragment::center).forEach { box ->
        val row = rows.lastOrNull()
        if (row == null || box.center - row.first().center > rowHeight * .56f) rows += mutableListOf(box)
        else row += box
    }
    val cells = rows.map { row ->
        val columns = mutableListOf<MutableList<OcrFragment>>()
        for (word in row.sortedBy(OcrFragment::left)) {
            val cell = columns.lastOrNull()
            if (cell == null || word.left - cell.maxOf { it.right } > rowHeight * 1.8f) columns += mutableListOf(word)
            else cell += word
        }
        columns
    }
    for ((start, header) in cells.withIndex()) {
        if (header.size !in 2..8 || header.any { cell -> cell.none { word -> word.text.any(Char::isLetter) } }) continue
        val block = cells.drop(start + 1).take(59).takeWhile { row ->
            row.size == header.size && row.zip(header).all { (value, heading) ->
                abs(value.first().left - heading.first().left) <= rowHeight * 1.25f ||
                    abs(value.last().right - heading.last().right) <= rowHeight * 1.25f
            }
        }
        if (block.size < 2) continue
        val numericColumn = header.indices.any { column ->
            block.count { row -> row[column].joinToString(" ", transform = OcrFragment::text)
                .let { it.count(Char::isDigit) > it.count(Char::isLetter) } } * 4 >= block.size * 3
        }
        if (!numericColumn && (header.size < 3 || block.size < 3)) continue
        return (listOf(header) + block).map { row ->
            row.map { cell ->
                OcrFragment(cell.first().left, cell.minOf(OcrFragment::top), cell.maxOf(OcrFragment::right),
                    cell.maxOf(OcrFragment::bottom), cell.joinToString(" ", transform = OcrFragment::text).take(120))
            }
        }
    }
    return null
}

internal fun ocrGridMarkdown(table: List<List<String>>): String = buildString {
    val cellLimit = (12_000 / (table.size * table.first().size)).coerceAtMost(120)
    fun row(values: List<String>) = appendLine(values.joinToString(" | ", "| ", " |") { cell ->
        cell.take(cellLimit).replace(Regex("[\\\\|`*_~<>\\[\\]!]")) { "\\" + it.value }
    })
    val header = table.first()
    row(header)
    row(List(header.size) { "---" })
    table.drop(1).forEach { row(it) }
}.trimEnd()
