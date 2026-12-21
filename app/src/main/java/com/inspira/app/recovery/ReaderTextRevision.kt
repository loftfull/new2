package com.inspira.app.recovery

import kotlin.math.max
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.nodes.Entities

internal const val READER_LITERAL_EDIT_KEY = "recoveryReadingTextLiteral"

private val paragraphDivider = Regex("\\n[^\\S\\n]*\\n+")
private val templateWord = Regex("[\\p{L}\\p{N}]+")
private val visibleWebAddress = Regex("""(?:https?://|www\.).+""", RegexOption.IGNORE_CASE)
private const val AlignmentLimit = 65_536
private const val LinkCorrectionLimit = 3

internal fun JSONObject.editableRunText(): String = text("text").let {
    if (optBoolean("code")) it else displayText(it)
}

internal fun JSONObject.editableBlockText(): String =
    if (text("kind") == "CODE") readerBlockText()
    else optJSONArray("runs")?.objects().orEmpty().joinToString("") { it.editableRunText() }

/** Reconstructs edits using unambiguous text anchors, retaining the relative order of non-text blocks. */
internal fun reviseReaderBlocks(blocks: List<JSONObject>, body: String): List<JSONObject> {
    if (body.isBlank()) return blocks.mapNotNull { block ->
        if (block.readerBlockText().isNotBlank() || block.text("kind") == "LINK") null
        else if (block.has("caption")) JSONObject(block.toString()).apply { remove("caption") }
        else block
    }

    val source = blocks.mapNotNull { block -> block.editableBlockText().takeIf(String::isNotBlank)?.let { block to it } }
    if (source.isEmpty()) return listOf(plainReaderBlock(body)) + blocks
    val expected = source.joinToString("\n\n") { it.second }
    if (body == expected) return blocks

    // Code and preformatted (or nested) paragraphs can contain editable blank lines. Retain the intact
    // block when it is a unique exact match bounded by paragraph separators on both sides.
    val protectedSpans = source.mapNotNull { (_, text) ->
        if (!paragraphDivider.containsMatchIn(text)) return@mapNotNull null
        val offset = body.indexOf(text)
        if (offset < 0 || body.indexOf(text, offset + 1) >= 0) return@mapNotNull null
        val end = offset + text.length
        if ((offset == 0 || body.startsWith("\n\n", offset - 2)) &&
            (end == body.length || body.startsWith("\n\n", end))) (offset until end) else null
    }.sortedBy(IntRange::first)
    val parts = buildList {
        var start = 0
        for (span in protectedSpans) {
            if (span.first < start) continue
            addAll(body.substring(start, span.first).split(paragraphDivider).filter(String::isNotBlank))
            add(body.substring(span.first, span.last + 1))
            start = span.last + 1
        }
        addAll(body.substring(start).split(paragraphDivider).filter(String::isNotBlank))
    }

    val originalTexts = source.map { it.second }
    val anchors = exactParagraphAnchors(originalTexts, parts)
    val updated = alignParagraphs(originalTexts, parts, anchors)
    val candidates = Array<List<JSONObject>>(source.size) { emptyList() }
    var pending = ArrayList<JSONObject>()
    for ((partIndex, originalIndex) in updated.withIndex()) {
        if (originalIndex < 0) pending.add(plainReaderBlock(parts[partIndex]))
        else {
            candidates[originalIndex] = pending + reviseReaderBlock(source[originalIndex].first, parts[partIndex])
            pending = ArrayList()
        }
    }
    val unanchored = updated.all { it < 0 }
    if (unanchored) pending = arrayListOf(plainReaderBlock(body))
    return buildList {
        var textIndex = 0
        for (block in blocks) {
            if (block.editableBlockText().isBlank()) add(block)
            else {
                if (textIndex == 0 && unanchored) {
                    addAll(pending)
                    pending.clear()
                }
                addAll(candidates[textIndex++])
            }
        }
        addAll(pending)
    }
}

private fun plainReaderBlock(text: String): JSONObject = JSONObject().put("kind", "PARAGRAPH")
    .put("runs", JSONArray().put(JSONObject().put("text", Entities.escape(text))))

private fun exactParagraphAnchors(before: List<String>, after: List<String>): List<Pair<Int, Int>> {
    val beforeCounts = before.groupingBy { it }.eachCount()
    val afterCounts = after.groupingBy { it }.eachCount()
    val target = after.withIndex().filter { afterCounts[it.value] == 1 }.associate { it.value to it.index }
    val pairs = before.mapIndexedNotNull { index, text ->
        if (beforeCounts[text] != 1) null else target[text]?.let { index to it }
    }
    // Reordered paragraphs may carry independent headings, links or embeds. Do not anchor a
    // crossing run to the original location, and do not infer position across the reorder.
    if (pairs.zipWithNext().any { (left, right) -> left.second > right.second }) return emptyList()
    return pairs
}

private fun alignParagraphs(before: List<String>, after: List<String>, anchors: List<Pair<Int, Int>>): IntArray {
    val matched = IntArray(after.size) { -1 }
    if (anchors.isEmpty() && before.size != after.size) return matched
    var fromBefore = 0
    var fromAfter = 0
    for ((toBefore, toAfter) in anchors + (before.size to after.size)) {
        if (toBefore - fromBefore == toAfter - fromAfter && toBefore > fromBefore) {
            val unmatchedBefore = before.subList(fromBefore, toBefore)
            val unmatchedAfter = after.subList(fromAfter, toAfter)
            val duplicates = (unmatchedBefore.groupingBy { it }.eachCount().values.any { it > 1 } ||
                unmatchedAfter.groupingBy { it }.eachCount().values.any { it > 1 })
            if (!duplicates || unmatchedBefore == unmatchedAfter) {
                for (offset in unmatchedBefore.indices) {
                    if (nearbyParagraph(unmatchedBefore[offset], unmatchedAfter[offset])) {
                        matched[fromAfter + offset] = fromBefore + offset
                    }
                }
            }
        }
        if (toAfter < after.size) matched[toAfter] = toBefore
        fromBefore = toBefore + 1
        fromAfter = toAfter + 1
    }
    return matched
}

private fun nearbyParagraph(before: String, after: String): Boolean {
    if (before == after) return true
    val middle = changedMiddle(before, after)
    if (max(middle.removed, middle.inserted) <= 3 && max(before.length, after.length) <= 18) return true
    if (middle.prefix + middle.suffix >= max(before.length, after.length) / 2) return true
    val beforeWords = templateWord.findAll(before).map { it.value }.toHashSet()
    if (beforeWords.size < 3) return false
    val afterWords = templateWord.findAll(after).map { it.value }.toHashSet()
    return beforeWords.count { it in afterWords } * 2 >= maxOf(beforeWords.size, afterWords.size)
}

private data class EditMiddle(val prefix: Int, val suffix: Int, val removed: Int, val inserted: Int)

private fun changedMiddle(before: String, after: String): EditMiddle {
    val prefix = before.commonPrefixWith(after).length
    val suffix = before.regionSuffixLength(after, prefix)
    return EditMiddle(prefix, suffix, before.length - prefix - suffix, after.length - prefix - suffix)
}

private fun String.regionSuffixLength(other: String, prefix: Int): Int {
    var length = 0
    val limit = minOf(this.length, other.length) - prefix
    while (length < limit && this[lastIndex - length] == other[other.lastIndex - length]) length++
    if (length > 0 && this[this.length - length].isLowSurrogate()) length--
    return length
}

private fun reviseReaderBlock(block: JSONObject, revised: String): JSONObject {
    val before = block.editableBlockText()
    if (before == revised) return block
    if (block.text("kind") == "CODE") {
        return JSONObject(block.toString()).put("runs", JSONArray().put(JSONObject().put("text", revised)))
    }
    val runs = block.optJSONArray("runs")?.objects().orEmpty()
    val parts = runs.map { it.editableRunText() }
    val ownership = IntArray(before.length)
    var start = 0
    parts.forEachIndexed { index, part ->
        ownership.fill(index + 1, start, start + part.length)
        start += part.length
    }
    val newOwnership = alignRunOwnership(before, revised, ownership, runs, parts)
    val output = JSONArray()
    start = 0
    while (start < revised.length) {
        val owner = newOwnership[start]
        var end = start + 1
        while (end < revised.length && newOwnership[end] == owner) end++
        val fragment = revised.substring(start, end)
        val sourceRun = runs.getOrNull(owner - 1)
        val run = if (sourceRun == null) JSONObject() else JSONObject(sourceRun.toString())
        run.put("text", if (run.optBoolean("code")) fragment else Entities.escape(fragment))
        output.put(run)
        start = end
    }
    return JSONObject(block.toString()).put("runs", output)
}

private fun alignRunOwnership(
    before: String,
    revised: String,
    old: IntArray,
    runs: List<JSONObject>,
    parts: List<String>,
): IntArray {
    val middle = changedMiddle(before, revised)
    val next = IntArray(revised.length)
    val retained = IntArray(runs.size + 1)
    val first = IntArray(runs.size + 1) { -1 }
    val last = first.copyOf()
    fun retain(from: Int, to: Int) {
        next[to] = old[from]
        retained[old[from]]++
    }
    for (index in 0 until middle.prefix) retain(index, index)
    for (index in 1..middle.suffix) retain(before.length - index, revised.length - index)

    val width = middle.inserted + 1
    val beyondBudget = (middle.removed + 1L) * width > AlignmentLimit
    if (!beyondBudget) {
        val best = IntArray((middle.removed + 1) * width)
        for (row in middle.removed - 1 downTo 0) for (column in middle.inserted - 1 downTo 0) {
            val cell = row * width + column
            best[cell] = if (before[middle.prefix + row] == revised[middle.prefix + column]) best[cell + width + 1] + 1
            else max(best[cell + width], best[cell + 1])
        }
        var row = 0
        var column = 0
        while (row < middle.removed && column < middle.inserted) {
            val cell = row * width + column
            if (before[middle.prefix + row] == revised[middle.prefix + column]) {
                retain(middle.prefix + row++, middle.prefix + column++)
            } else if (best[cell + width] >= best[cell + 1]) row++ else column++
        }
    }

    // Inserted spans inherit formatting only while strictly inside the same original run.
    // A linked run requires a recognizable unchanged label and a small typographic correction.
    next.forEachIndexed { index, owner ->
        if (owner == 0) return@forEachIndexed
        if (first[owner] < 0) first[owner] = index
        last[owner] = index
    }
    val links = runs.indices.filter { runs[it].text("href").isNotBlank() }
    for ((index, run) in runs.withIndex()) {
        val linked = run.text("href").isNotBlank()
        val monospace = run.optBoolean("code")
        if (!linked && !monospace && !run.optBoolean("bold") && !run.optBoolean("italic")) continue
        val owner = index + 1
        val start = first[owner]
        val end = last[owner] + 1
        if (start < 0) continue
        val original = parts[index]
        val replacement = revised.substring(start, end)
        val contiguous = (start until end).none { next[it] != 0 && next[it] != owner }
        val formatAllowed = when {
            linked -> {
                val href = run.text("href")
                val changed = changedMiddle(original, replacement)
                val visibleAddress = visibleWebAddress.matches(original.trim()) || original.trim() == href
                val corrected = !beyondBudget && retained[owner] * 2 >= original.length &&
                    max(changed.removed, changed.inserted) <= LinkCorrectionLimit &&
                    !visibleAddress &&
                    links.none { other -> other != index && runs[other].text("href") != href &&
                        nearbyParagraph(parts[other], replacement) }
                (replacement == original || corrected) && hasUniqueLinkLabel(before, original) &&
                    hasUniqueLinkLabel(revised, replacement) && hasLinkBoundaries(revised, start, end, visibleAddress)
            }
            monospace -> replacement == original
            else -> true
        }
        if (contiguous && formatAllowed) next.fill(owner, start, end)
        else if (linked || monospace) {
            for (position in start until end) if (next[position] == owner) next[position] = 0
        }
    }
    for (index in 1 until revised.length) {
        if (revised[index].isLowSurrogate() && revised[index - 1].isHighSurrogate() && next[index] != next[index - 1]) {
            next[index] = 0
            next[index - 1] = 0
        }
    }
    return next
}

private fun hasUniqueLinkLabel(text: String, rawLabel: String): Boolean {
    val label = rawLabel.trim()
    if (label.isBlank() || label.any { it == '\n' || it == '\r' }) return false
    val first = text.indexOf(label)
    return first >= 0 && text.indexOf(label, first + 1) < 0
}

private fun hasLinkBoundaries(text: String, start: Int, end: Int, visibleAddress: Boolean): Boolean {
    fun continues(value: Char) = value.isLetterOrDigit() || (visibleAddress && value in "/?#=&_%+-")
    val left = start > 0 && continues(text[start]) && continues(text[start - 1])
    val right = end < text.length && continues(text[end - 1]) && continues(text[end])
    return !left && !right
}
