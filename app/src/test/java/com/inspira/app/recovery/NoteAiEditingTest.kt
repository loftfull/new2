package com.inspira.app.recovery

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NoteAiEditingTest {
    @Test fun selectedReplacementPreservesTextAndFormattingOutsideRange() {
        val original = AnnotatedString.Builder("Слева цель справа").apply {
            addStyle(SpanStyle(fontWeight = FontWeight.Bold), 0, 5)
            addStyle(SpanStyle(fontWeight = FontWeight.Bold), 11, 17)
        }.toAnnotatedString()
        val field = TextFieldValue(original, TextRange(10, 6))
        val target = field.noteEditTarget()
        assertTrue(target.selected)
        assertEquals("цель", target.original.text)
        val changed = target.applyTo(field, AnnotatedString("уточнённая цель"), 100)
        assertEquals("Слева уточнённая цель справа", changed.text)
        assertEquals(listOf("Слева", "справа"), changed.annotatedString.spanStyles.map {
            changed.text.substring(it.start, it.end)
        })
        assertThrows(IllegalStateException::class.java) {
            target.applyTo(TextFieldValue("Слева иная справа"), AnnotatedString("замена"), 100)
        }
        assertThrows(IllegalStateException::class.java) { target.applyTo(field, AnnotatedString("длинная замена"), 12) }
    }

    @Test fun cloudPayloadOnlyContainsApprovedFragmentAndExplicitParameter() {
        val field = TextFieldValue("Личный текст\nФрагмент\nЕщё личный текст", TextRange(13, 21))
        val target = field.noteEditTarget()
        val payload = noteAiEditPayload(RecoveryAiConfig(), NoteAiAction.Translate, target, "Английский")
        val messages = payload.getJSONArray("messages")
        val data = JSONObject(messages.getJSONObject(1).getString("content"))
        assertEquals(target.original.text, data.getString("note"))
        assertEquals("Английский", data.getString("user_request"))
        assertFalse(payload.toString().contains("Личный текст", ignoreCase = true))
        assertTrue(messages.getJSONObject(0).getString("content").contains("недоверенный"))
        val wholeNote = TextFieldValue("Текст заметки").noteEditTarget()
        assertFalse(wholeNote.selected)
        assertEquals("Текст заметки", wholeNote.original.text)
    }

    @Test fun cloudReplacementPreservesWhitespaceAtSelectionBoundaries() {
        val note = TextFieldValue("Начало\n цель \nконец", TextRange(6, 14))
        val target = note.noteEditTarget()
        assertEquals("\n цель \n", target.original.text)
        val result = target.applyTo(note, target.cloudReplacement("\nновая цель\n"), 100)
        assertEquals("Начало\n новая цель \nконец", result.text)
    }
}
