package com.inspira.app.recovery

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.commonmark.ext.gfm.tables.*
import org.commonmark.node.*
import org.commonmark.node.Paragraph as MarkdownParagraph
import org.commonmark.node.Text as MarkdownText
import org.commonmark.parser.Parser

private val resultMarkdown = Parser.builder().extensions(listOf(TablesExtension.create())).build()

internal fun parseAiResultDocument(body: String): Node = resultMarkdown.parse(recoveryAiPrefix(body, AiCenterAnswerLimit))

private fun Node.children(): Sequence<Node> = generateSequence(firstChild) { it.next }

internal fun aiResultLink(address: String): String? = address.toHttpUrlOrNull()
    ?.takeIf { it.username.isEmpty() && it.password.isEmpty() }
    ?.toString()

@Composable
internal fun AiResultDocument(body: String, modifier: Modifier = Modifier, onLink: ((String) -> Unit)? = null) {
    val document = remember(body) { parseAiResultDocument(body) }
    val links = remember(body, onLink != null) {
        if (onLink == null || "http" !in body.lowercase()) emptyList()
        else linksFromText(recoveryAiPrefix(body, AiCenterAnswerLimit)).mapNotNull(::aiResultLink).distinct()
    }
    SelectionContainer(modifier.fillMaxWidth().testTag("ai-result-document")) {
        var limit by remember(body) { mutableIntStateOf(32) }
        val count = remember(document) { document.children().count() }
        Column {
            ResultBlocks(document, onLink, depth = 0, limit = limit)
            if (count > limit) TextButton(onClick = { limit += 32 }, modifier = Modifier.heightIn(min = HubDimensions.TouchTarget)) {
                Text("Показать ещё")
            }
            if (links.isNotEmpty() && onLink != null) {
                var showLinks by remember(body) { mutableStateOf(false) }
                TextButton(onClick = { showLinks = !showLinks }, modifier = Modifier.heightIn(min = HubDimensions.TouchTarget)) {
                    Text(if (showLinks) "Скрыть ссылки" else "Ссылки · ${links.size}")
                }
                if (showLinks) links.forEach { address ->
                    TextButton(onClick = { onLink(address) }, modifier = Modifier.heightIn(min = HubDimensions.TouchTarget)) {
                        Text(address, Modifier.fillMaxWidth(), style = HubType.Body, color = HubPalette.Accent)
                    }
                }
            }
        }
    }
}

@Composable
private fun ResultBlocks(parent: Node, onLink: ((String) -> Unit)?, depth: Int, limit: Int = Int.MAX_VALUE) {
    if (depth >= 20) {
        Text(ResultInline(parent, onLink), style = HubType.Body, color = HubPalette.Ink)
        return
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        var number = (parent as? OrderedList)?.markerStartNumber ?: 1
        for (node in parent.children().take(limit)) {
            when (node) {
                is Heading -> Text(ResultInline(node, onLink), Modifier.semantics { heading() },
                    style = if (node.level <= 2) HubType.Section else HubType.CardTitle, color = HubPalette.Ink)
                is MarkdownParagraph -> Text(ResultInline(node, onLink), style = HubType.Body, color = HubPalette.Ink)
                is BulletList, is OrderedList -> ResultBlocks(node, onLink, depth + 1)
                is ListItem -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (parent is OrderedList) "${number++}." else "•", style = HubType.Body, color = HubPalette.Muted)
                    Box(Modifier.weight(1f)) { ResultBlocks(node, onLink, depth + 1) }
                }
                is BlockQuote -> Row(Modifier.fillMaxWidth().background(HubPalette.Soft, RoundedCornerShape(8.dp)).padding(8.dp)) {
                    Box(Modifier.weight(1f)) { ResultBlocks(node, onLink, depth + 1) }
                }
                is FencedCodeBlock -> ResultCode(node.literal, node.info.orEmpty().substringBefore(' ').take(24))
                is IndentedCodeBlock -> ResultCode(node.literal)
                is TableBlock -> ResultTable(node, onLink)
                is ThematicBreak -> HorizontalDivider(color = HubPalette.Border)
                is HtmlBlock -> Text(node.literal.trim(), style = HubType.Body, color = HubPalette.Ink)
                else -> Text(ResultInline(node, onLink), style = HubType.Body, color = HubPalette.Ink)
            }
        }
    }
}

@Composable
private fun ResultCode(code: String, language: String = "") {
    val app = LocalContext.current
    Column(Modifier.fillMaxWidth().background(HubPalette.Soft, RoundedCornerShape(HubDimensions.FieldRadius))
        .testTag("ai-result-code")) {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(language.ifBlank { "Код" }, Modifier.weight(1f), style = HubType.Metadata, color = HubPalette.Muted)
            HubIcon("copy", "Копировать код", { copyAiResult(app, code) })
        }
        Text(code.trimEnd('\n'), Modifier.horizontalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
            style = HubType.Body.copy(fontFamily = FontFamily.Monospace), color = HubPalette.Ink, softWrap = false)
    }
}

@Composable
private fun ResultTable(table: TableBlock, onLink: ((String) -> Unit)?) {
    val headers = remember(table) { table.firstChild?.firstChild?.children()?.map {
        ResultInline(it, null).text
    }?.toList().orEmpty() }
    if (headers.isEmpty()) return
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("ai-result-table")) {
        val density = LocalDensity.current
        // Reserve room for the headings, then share any space left among the columns.
        val widths = remember(headers, measurer, density, maxWidth) {
            val minimum = headers.map { label ->
                val title = measurer.measure(AnnotatedString(label.take(80)), HubType.CardTitle).size.width
                maxOf(64.dp * density.fontScale, with(density) { title.toDp() } + HubDimensions.ItemGap * 2 + 1.dp)
                    .coerceAtMost(180.dp * density.fontScale)
            }
            val extra = (maxWidth - minimum.reduce { a, b -> a + b }).coerceAtLeast(0.dp) / headers.size
            minimum.map { it + extra }
        }
        Column(Modifier.horizontalScroll(rememberScrollState())) {
            for (section in table.children()) {
                for (row in section.children()) {
                    Row(Modifier.background(if (section is TableHead) HubPalette.Soft else HubPalette.Surface)) {
                        for ((index, cell) in row.children().withIndex()) {
                            Text(ResultInline(cell, onLink), Modifier.width(widths.getOrElse(index) { 134.dp }).padding(HubDimensions.ItemGap),
                                style = if (section is TableHead) HubType.CardTitle else HubType.Body, color = HubPalette.Ink)
                        }
                    }
                    HorizontalDivider(color = HubPalette.Border)
                }
            }
        }
    }
}

private fun ResultInline(parent: Node, onLink: ((String) -> Unit)?): AnnotatedString = buildAnnotatedString {
    fun visit(node: Node, depth: Int) {
        if (depth >= 48) {
            append("…")
            return
        }
        fun children() = node.children().forEach { visit(it, depth + 1) }
        when (node) {
            is MarkdownText -> append(node.literal)
            is Code -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = HubPalette.Soft)) { append(node.literal) }
            is StrongEmphasis -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { children() }
            is Emphasis -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { children() }
            is Link -> {
                val start = length
                children()
                val target = aiResultLink(node.destination)
                if (target != null && onLink != null && length > start) addLink(LinkAnnotation.Url(target,
                    TextLinkStyles(SpanStyle(color = HubPalette.Accent, textDecoration = TextDecoration.Underline)),
                    linkInteractionListener = { onLink(target) }), start, length)
            }
            is Image -> children()
            is SoftLineBreak -> append(' ')
            is HardLineBreak -> append('\n')
            is HtmlInline -> append(node.literal)
            else -> children()
        }
    }
    parent.children().forEach { visit(it, 0) }
}
