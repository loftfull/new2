package com.inspira.app.recovery

import android.content.ClipData
import android.graphics.Typeface
import android.text.Spanned
import android.text.style.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.UrlAnnotation
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.TextUnitType
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.text.HtmlCompat
import org.json.JSONArray
import org.json.JSONObject

internal const val NoteFormattingKey = "recoveryNoteFormatting"
private const val MaxNoteSpans = 1200

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
internal fun clipboardNoteText(clip: ClipData?): AnnotatedString? {
    val item = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0) ?: return null
    require((item.htmlText?.length ?: 0) <= 512_000 && (item.text?.length ?: 0) <= 200_000) { "Вставка слишком большая" }
    val text = item.htmlText?.let { HtmlCompat.fromHtml(it, HtmlCompat.FROM_HTML_MODE_COMPACT) }
        ?: item.text ?: return null
    if (text !is Spanned) return AnnotatedString(text.toString())
    val spans = text.getSpans(0, text.length, Any::class.java)
    require(spans.size <= MaxNoteSpans) { "В тексте слишком много элементов форматирования" }
    return AnnotatedString.Builder(text.toString()).apply {
        spans.forEach { span ->
            val start = text.getSpanStart(span)
            val end = text.getSpanEnd(span)
            if (start < 0 || start >= end) return@forEach
            val style = when (span) {
                is StyleSpan -> SpanStyle(
                    fontWeight = FontWeight.Bold.takeIf { span.style and Typeface.BOLD != 0 },
                    fontStyle = FontStyle.Italic.takeIf { span.style and Typeface.ITALIC != 0 },
                )
                is UnderlineSpan -> SpanStyle(textDecoration = TextDecoration.Underline)
                is StrikethroughSpan -> SpanStyle(textDecoration = TextDecoration.LineThrough)
                is ForegroundColorSpan -> SpanStyle(color = Color(span.foregroundColor))
                is BackgroundColorSpan -> SpanStyle(background = Color(span.backgroundColor))
                is RelativeSizeSpan -> SpanStyle(fontSize = span.sizeChange.coerceIn(.5f, 3f).em)
                is AbsoluteSizeSpan -> SpanStyle(fontSize = span.size.coerceIn(6, 56).sp)
                is TypefaceSpan -> SpanStyle(fontFamily = noteFontFamily(span.family))
                is SuperscriptSpan -> SpanStyle(baselineShift = BaselineShift.Superscript)
                is SubscriptSpan -> SpanStyle(baselineShift = BaselineShift.Subscript)
                is URLSpan -> {
                    if (span.url.length <= 2048 && (span.url.startsWith("https://", true) || span.url.startsWith("http://", true) ||
                        span.url.startsWith("mailto:", true))) addUrlAnnotation(UrlAnnotation(span.url), start, end)
                    SpanStyle(textDecoration = TextDecoration.Underline, color = HubPalette.Accent)
                }
                is BulletSpan -> SpanStyle()
                else -> null
            }
            style?.let { addStyle(it, start, end) }
        }
    }.toAnnotatedString().let { styled ->
        val bullets = text.getSpans(0, text.length, BulletSpan::class.java)
            .map(text::getSpanStart).filter { it in 0 until text.length }.distinct().sortedDescending()
        bullets.fold(styled) { current, start -> replaceNoteRange(current, start, start, AnnotatedString("• ")) }
    }
}

private fun noteFontFamily(family: String?) = when (family?.lowercase()) {
    "monospace", "courier", "courier new" -> FontFamily.Monospace
    "serif", "times", "times new roman" -> FontFamily.Serif
    "sans-serif", "arial", "helvetica" -> FontFamily.SansSerif
    else -> null
}

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
internal fun noteFormatting(text: AnnotatedString): String {
    val styles = text.spanStyles
    val links = text.getUrlAnnotations(0, text.length)
    if (styles.isEmpty() && links.isEmpty()) return ""
    val result = JSONArray()
    for ((style, start, end) in styles) {
        val row = JSONObject().put("s", start).put("e", end)
        if (style.fontWeight == FontWeight.Bold) row.put("b", true)
        if (style.fontStyle == FontStyle.Italic) row.put("i", true)
        style.textDecoration?.let {
            if (it.contains(TextDecoration.Underline)) row.put("u", true)
            if (it.contains(TextDecoration.LineThrough)) row.put("x", true)
        }
        if (style.color != Color.Unspecified) row.put("c", style.color.toArgb())
        if (style.background != Color.Unspecified) row.put("bg", style.background.toArgb())
        if (style.fontSize.type in setOf(TextUnitType.Em, TextUnitType.Sp)) {
            row.put("size", style.fontSize.value.toDouble()).put("relative", style.fontSize.type == TextUnitType.Em)
        }
        val family = when (style.fontFamily) {
            FontFamily.Monospace -> "monospace"
            FontFamily.Serif -> "serif"
            FontFamily.SansSerif -> "sans-serif"
            else -> null
        }
        if (family != null) row.put("font", family)
        style.baselineShift?.let { row.put("baseline", it.multiplier.toDouble()) }
        if (row.length() > 2) result.put(row)
    }
    for ((link, start, end) in links) result.put(JSONObject().put("s", start).put("e", end).put("url", link.url))
    return if (result.length() == 0) "" else result.toString()
}

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
internal fun formattedNoteText(body: String, formatting: String): AnnotatedString {
    if (formatting.isBlank()) return AnnotatedString(body)
    val rows = runCatching { JSONArray(formatting).objects() }.getOrDefault(emptyList())
    return AnnotatedString.Builder(body).apply {
        for (row in rows) {
            val start = row.optInt("s", -1)
            val end = row.optInt("e", -1)
            if (start < 0 || start >= end || end > body.length) continue
            if (row.has("url")) {
                val url = row.text("url")
                if (url.startsWith("https://", true) || url.startsWith("http://", true) ||
                    url.startsWith("mailto:", true)) addUrlAnnotation(UrlAnnotation(url), start, end)
                continue
            }
            addStyle(SpanStyle(
                fontWeight = FontWeight.Bold.takeIf { row.optBoolean("b") },
                fontStyle = FontStyle.Italic.takeIf { row.optBoolean("i") },
                textDecoration = TextDecoration.combine(buildList {
                    if (row.optBoolean("u")) add(TextDecoration.Underline)
                    if (row.optBoolean("x")) add(TextDecoration.LineThrough)
                }).takeUnless { it == TextDecoration.None },
                color = if (row.has("c")) Color(row.optInt("c")) else Color.Unspecified,
                background = if (row.has("bg")) Color(row.optInt("bg")) else Color.Unspecified,
                fontSize = row.optDouble("size").toFloat().let { size ->
                    when {
                        !size.isFinite() -> androidx.compose.ui.unit.TextUnit.Unspecified
                        row.optBoolean("relative") -> size.coerceIn(.5f, 3f).em
                        else -> size.coerceIn(6f, 56f).sp
                    }
                },
                fontFamily = noteFontFamily(row.text("font")),
                baselineShift = row.optDouble("baseline").takeIf { it.isFinite() }?.let { BaselineShift(it.toFloat().coerceIn(-1f, 1f)) },
            ), start, end)
        }
    }.toAnnotatedString()
}

internal fun replaceNoteRange(
    text: AnnotatedString, start: Int, end: Int, replacement: AnnotatedString,
): AnnotatedString = text.subSequence(0, start) + replacement + text.subSequence(end, text.length)

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
internal fun notePreview(text: AnnotatedString): AnnotatedString =
    AnnotatedString.Builder(text).apply {
        for ((link, start, end) in text.getUrlAnnotations(0, text.length)) {
            addLink(LinkAnnotation.Url(link.url), start, end)
        }
    }.toAnnotatedString()

internal fun retainNoteFormatting(before: TextFieldValue, next: TextFieldValue): TextFieldValue {
    if (before.text == next.text) return next.copy(annotatedString = before.annotatedString)
    val old = before.text
    val new = next.text
    val prefix = old.commonPrefixWith(new).length
    val tail = old.substring(prefix).commonSuffixWith(new.substring(prefix)).length
    return next.copy(annotatedString = replaceNoteRange(before.annotatedString, prefix, old.length - tail,
        next.annotatedString.subSequence(prefix, new.length - tail)))
}

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
internal fun reviseNoteFormatting(input: AnnotatedString, proofreader: OcrProofreader, options: ProofreadingOptions): AnnotatedString {
    if (input.spanStyles.isEmpty() && input.getUrlAnnotations(0, input.length).isEmpty()) {
        return AnnotatedString(proofreader.revise(input.text, options))
    }
    val links = input.getUrlAnnotations(0, input.length)
    if (links.isEmpty() && input.spanStyles.all { it.start == 0 && it.end == input.length }) {
        val revised = proofreader.revise(input.text, options)
        return AnnotatedString.Builder(revised).apply {
            if (revised.isNotEmpty()) input.spanStyles.forEach { addStyle(it.item, 0, revised.length) }
        }.toAnnotatedString()
    }
    val breaks = (listOf(0, input.length) + input.spanStyles.flatMap { listOf(it.start, it.end) } +
        links.flatMap { listOf(it.start, it.end) }).distinct().sorted()
    val coveredLinks = links.sortedBy { it.start }
    val output = AnnotatedString.Builder()
    var linkIndex = 0
    for ((start, end) in breaks.zipWithNext()) {
        val part = input.subSequence(start, end)
        while (linkIndex < coveredLinks.size && coveredLinks[linkIndex].end <= start) linkIndex++
        val text = if (coveredLinks.getOrNull(linkIndex)?.start?.let { it < end } == true) part.text
            else proofreader.revise(part.text, options, wholeParagraph = false)
        if (text == part.text) output.append(part)
        else {
            val offset = output.length
            output.append(text)
            part.spanStyles.forEach { output.addStyle(it.item, offset, output.length) }
        }
    }
    return output.toAnnotatedString()
}

internal fun TextFieldValue.insertNoteText(value: AnnotatedString): TextFieldValue {
    val position = selection.min + value.length
    return TextFieldValue(replaceNoteRange(annotatedString, selection.min, selection.max, value), TextRange(position))
}
