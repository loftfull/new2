package com.inspira.app.recovery

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

private enum class Presentation(val label: String) {
    Findings("Выводы"), Compare("Сравнение"), Sources("Источники"),
    Document("Документ"), Text("Текст"), Original("Оригинал"),
}

private const val OcrTextHeading = "\n\n## Распознанный текст\n\n"

internal fun AiCenterResult.hasOriginalView(): Boolean =
    sources.isNotEmpty() && when (task) {
        AiCenterTask.Table, AiCenterTask.Document -> true
        AiCenterTask.Text -> text.contains(OcrTextHeading) || structureAiDocument(text).let {
            it.fields.size >= 2 || it.table != null
        }
        else -> false
    }

// All modes project the same result. Actions outside this view keep using the complete answer.
@Composable
internal fun AiResultView(
    output: AiCenterResult, text: String, entries: List<LibraryEntry>,
    onOpen: (String) -> Unit, onCitation: OpenAiCitation?, onOpenPage: ((String, String, Int) -> Unit)?,
    modifier: Modifier = Modifier, onLink: ((String) -> Unit)? = null,
) {
    val research = output.task.usesResearchCitations
    val document = output.task in setOf(AiCenterTask.Text, AiCenterTask.Table, AiCenterTask.Document)
    val raw = remember(text, output.task) {
        if (document && output.task == AiCenterTask.Text && text.startsWith("## ")) text.substringAfter(OcrTextHeading)
        else text
    }
    val structure = remember(text, document, raw) { if (document) structureAiDocument(raw) else null }
    val comparison = remember(output, entries) {
        if (!research) emptyList() else output.sources.map { source ->
            val ref = source.reference()
            val target = resolveAiCenterReferenceTarget(ref, entries)
            val entry = target?.let { item -> entries.firstOrNull { it.id == item.materialId } }
            val excerpt = entry?.let { currentAiReferenceExcerpt(ref, it) }
            source.copy(excerpt = excerpt.orEmpty())
        }
    }
    val options = buildList {
        if (research) {
            add(Presentation.Findings)
            if (comparison.count { it.excerpt.isNotBlank() } >= 2) add(Presentation.Compare)
            add(Presentation.Sources)
        } else if (structure != null && (structure.fields.size >= 2 || structure.table != null || raw != text ||
                output.task != AiCenterTask.Text)) {
            add(Presentation.Document)
            add(Presentation.Text)
            if (output.sources.isNotEmpty()) add(Presentation.Original)
        }
    }
    if (options.isEmpty()) {
        AiResultDocument(text, modifier, onLink)
        return
    }
    var selection by rememberSaveable(output, options) { mutableStateOf(options.first()) }
    val current = selection.takeIf { it in options } ?: options.first()
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap)) {
        HubSectionTabs(options, current, Presentation::label, tag = { "ai-result-tab-${it.name}" }) { selection = it }
        AnimatedContent(current, transitionSpec = {
            (fadeIn(tween(140, delayMillis = 40)) togetherWith fadeOut(tween(100)))
                .using(SizeTransform { _, _ -> tween(180) })
        }, label = "ai-result-mode") { mode ->
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap)) {
                when (mode) {
                    Presentation.Document -> {
                        val data = structure
                        if (data != null && data.fields.size >= 2 && output.task == AiCenterTask.Text) {
                            val ambiguous = data.fields.filterNot { it.label == "Позиция" }
                                .groupBy { it.label }.filterValues { it.size > 1 }.keys
                            if (ambiguous.isNotEmpty()) Text(
                                "Сверьте с оригиналом несколько значений поля «" + ambiguous.joinToString("», «") + "».",
                                style = HubType.Body, color = HubPalette.Danger)
                            SelectionContainer {
                                AiDocumentFields(data, data.fields.map { it.copy(evidence = "") })
                            }
                            val table = remember(text) { structureAiDocument(text.substringBefore(OcrTextHeading)).table }
                            table?.let { AiResultDocument(it, onLink = onLink) }
                        } else AiResultDocument(if (raw != text) text.substringBefore(OcrTextHeading) else text, onLink = onLink)
                    }
                    Presentation.Text -> SelectionContainer { Text(raw, style = HubType.Body, color = HubPalette.Ink) }
                    Presentation.Findings -> AiResultDocument(text, onLink = onLink)
                    Presentation.Compare -> EvidenceComparison(comparison)
                    Presentation.Sources, Presentation.Original ->
                        AiResultCitations(output, text, entries, onOpen, onCitation, onOpenPage)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EvidenceComparison(sources: List<AiCenterSource>) {
    Text("Фрагменты источников на момент ответа", style = HubType.Metadata, color = HubPalette.Muted)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = if (maxWidth >= 376.dp * LocalDensity.current.fontScale) (maxWidth - HubDimensions.ItemGap) / 2 else maxWidth
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap),
            verticalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap)) {
            sources.forEachIndexed { index, source ->
                if (source.excerpt.isBlank()) return@forEachIndexed
                Column(Modifier.width(width).background(HubPalette.Soft, RoundedCornerShape(HubDimensions.FieldRadius))
                    .padding(12.dp), verticalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap)) {
                    Text("[${index + 1}] ${source.title}", style = HubType.CardTitle, color = HubPalette.Ink)
                    Text(source.kind, style = HubType.Metadata, color = HubPalette.Muted)
                    var expanded by remember(source) { mutableStateOf(false) }
                    val excerpt = if (expanded) source.excerpt else recoveryAiPrefix(source.excerpt, 560)
                    SelectionContainer { Text(excerpt, style = HubType.Body, color = HubPalette.Ink) }
                    if (source.excerpt.length > 560) TextButton({ expanded = !expanded },
                        Modifier.heightIn(min = HubDimensions.TouchTarget)) { Text(if (expanded) "Свернуть" else "Весь фрагмент") }
                }
            }
        }
    }
}
