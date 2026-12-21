package com.inspira.app.recovery

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue

private val noteRevisionTokens = Regex("[\\p{L}\\p{M}\\p{N}]+|\\s+|(?s:.)")
private const val NoteRevisionAlignmentLimit = 800_000L
private const val NoteRevisionReviewLimit = 120

internal data class NoteRevisionChange(
    val from: Int, val to: Int, val before: AnnotatedString, val after: AnnotatedString,
)

/** Word-level differences keep unchanged spans independent of model formatting. */
internal fun noteRevisionChanges(original: AnnotatedString, revised: AnnotatedString): List<NoteRevisionChange> {
    if (original.text == revised.text) return emptyList()
    val old = noteRevisionTokens.findAll(original.text).toList()
    val new = noteRevisionTokens.findAll(revised.text).toList()
    var head = 0
    while (head < minOf(old.size, new.size) && old[head].value == new[head].value) head++
    var tail = 0
    while (tail < minOf(old.size, new.size) - head && old[old.lastIndex - tail].value == new[new.lastIndex - tail].value) tail++
    val rows = old.size - head - tail
    val columns = new.size - head - tail
    fun change(oldStart: Int, oldEnd: Int, newStart: Int, newEnd: Int): NoteRevisionChange {
        val from = old.getOrNull(oldStart + head)?.range?.first ?: original.length
        val to = old.getOrNull(oldEnd + head)?.range?.first ?: original.length
        val afterFrom = new.getOrNull(newStart + head)?.range?.first ?: revised.length
        val afterTo = new.getOrNull(newEnd + head)?.range?.first ?: revised.length
        return NoteRevisionChange(from, to, original.subSequence(from, to), revised.subSequence(afterFrom, afterTo))
    }
    val wholeChange = { listOf(change(0, rows, 0, columns)) }
    if (rows == 0 || columns == 0 || (rows + 1L) * (columns + 1L) > NoteRevisionAlignmentLimit) return wholeChange()

    val stride = columns + 1
    val scores = IntArray((rows + 1) * stride)
    fun matches(row: Int, column: Int) = old[row + head].value == new[column + head].value
    for (row in rows - 1 downTo 0) {
        for (column in columns - 1 downTo 0) {
            val cell = row * stride + column
            scores[cell] = if (matches(row, column)) 1 + scores[cell + stride + 1]
            else maxOf(scores[cell + stride], scores[cell + 1])
        }
    }
    val changes = mutableListOf<NoteRevisionChange>()
    var row = 0
    var column = 0
    var oldStart = 0
    var newStart = 0
    while (row < rows || column < columns) {
        if (row < rows && column < columns && matches(row, column)) {
            if (row != oldStart || column != newStart) changes += change(oldStart, row, newStart, column)
            row++
            column++
            oldStart = row
            newStart = column
        } else if (row < rows && (column == columns || scores[(row + 1) * stride + column] >= scores[row * stride + column + 1])) {
            row++
        } else {
            column++
        }
        if (changes.size >= NoteRevisionReviewLimit) return wholeChange()
    }
    if (oldStart != rows || newStart != columns) changes += change(oldStart, rows, newStart, columns)
    return changes
}

internal fun NoteEditTarget.applyReviewedChanges(
    value: TextFieldValue, accepted: List<NoteRevisionChange>, limit: Int,
): TextFieldValue {
    if (accepted.isEmpty()) return value
    check(end <= value.text.length && value.annotatedString.subSequence(start, end) == original) {
        "Текст изменился. Откройте редактирование заново."
    }
    val ordered = accepted.sortedBy(NoteRevisionChange::from)
    check(ordered.zipWithNext().all { (previous, next) -> previous.to <= next.from } && ordered.all {
        it.from in 0..it.to && it.to <= original.length && original.subSequence(it.from, it.to) == it.before
    }) { "Предложенные изменения больше не соответствуют заметке" }
    check(value.text.length + ordered.sumOf { it.after.length - (it.to - it.from) } <= limit) {
        "Результат превышает предел заметки"
    }
    val reviewed = AnnotatedString.Builder().apply {
        var cursor = 0
        for (change in ordered) {
            append(original.subSequence(cursor, change.from))
            append(change.after)
            cursor = change.to
        }
        append(original.subSequence(cursor, original.length))
    }.toAnnotatedString()
    val applied = applyTo(value, reviewed, limit)
    val cursor = start + ordered.last().to + ordered.sumOf { it.after.length - (it.to - it.from) }
    return applied.copy(selection = TextRange(cursor))
}
