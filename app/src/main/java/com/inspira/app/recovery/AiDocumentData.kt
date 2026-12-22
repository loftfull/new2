package com.inspira.app.recovery

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

internal data class AiDocumentField(val label: String, val value: String, val evidence: String)
internal data class AiDocumentData(val type: String, val fields: List<AiDocumentField>, val table: String?)

private data class AiDocumentSchema(val name: String, val signature: Regex, val labels: Map<String, String>)

private val documentSchemas = listOf(
    AiDocumentSchema("Билет", Regex("билет|поезд|вагон|посадка", RegexOption.IGNORE_CASE), linkedMapOf(
        "Маршрут" to "маршрут|направление", "Откуда" to "откуда|станция отправления", "Куда" to "куда|станция прибытия",
        "Отправление" to "отправление|дата отправления|время отправления", "Прибытие" to "прибытие|дата прибытия|время прибытия",
        "Поезд" to "поезд", "Вагон" to "вагон", "Место" to "место", "В пути" to "в пути|продолжительность",
    )),
    AiDocumentSchema("Чек", Regex("кассовый чек|фискальный|касса|к оплате", RegexOption.IGNORE_CASE), linkedMapOf(
        "Продавец" to "продавец|магазин|организация", "Дата" to "дата|дата и время", "Итого" to "итого|итог|к оплате",
    )),
    AiDocumentSchema("Договор", Regex("договор|соглашение|стороны", RegexOption.IGNORE_CASE), linkedMapOf(
        "Номер" to "договор|номер договора", "Дата" to "дата|дата договора", "Заказчик" to "заказчик|покупатель",
        "Исполнитель" to "исполнитель|продавец", "Предмет" to "предмет договора", "Срок" to "срок|срок действия",
        "Стоимость" to "стоимость|сумма договора", "Условия" to "условия|особые условия|важные положения",
    )),
)
private val tableRule = Regex("""^\s*\|?\s*:?-{3,}:?\s*(?:\|\s*:?-{3,}:?\s*)+\|?\s*$""")

internal fun structureAiDocument(source: String): AiDocumentData {
    val lines = source.lineSequence().map(String::trim).filter(String::isNotBlank).take(2_000).toList()
    val schema = documentSchemas.firstOrNull { it.signature.containsMatchIn(source) }
    val table = lines.indexOfFirst { tableRule.matches(it) }.takeIf { it > 0 && '|' in lines[it - 1] }?.let { delimiter ->
        val rows = lines.drop(delimiter + 1).takeWhile { '|' in it }.take(100)
        (lines.subList(delimiter - 1, delimiter + 1) + rows).joinToString("\n")
    }
    val ticket = railTicketDetails(source)
    val ticketFields = ticket.map { (label, value) -> AiDocumentField(label, value, "") }
    val fields = schema?.labels.orEmpty().flatMap { (label, aliases) ->
        val pattern = Regex("""^(?:$aliases)\s*(?:[:№=–—]|\s+-\s+|\s{2,})\s*(\S.*)$""", RegexOption.IGNORE_CASE)
        lines.mapNotNull { line -> pattern.matchEntire(line)?.groupValues?.get(1)?.trim()?.let { value ->
            AiDocumentField(label, value, line)
        } }.distinctBy(AiDocumentField::value).take(4)
    }
    return AiDocumentData(if (ticket.isNotEmpty()) "Железнодорожный билет"
        else schema?.name ?: if (table != null) "Таблица" else "Документ",
        ticketFields + fields.filter { field -> ticketFields.none { it.label == field.label } }, table)
}

internal fun MediaOcrResult.asAiDocumentResult(): String {
    val document = structureAiDocument(text)
    val table = grid?.let(::ocrGridMarkdown) ?: document.table
    val fields = document.fields.takeIf { it.size >= 2 }.orEmpty()
    if (table == null && fields.isEmpty()) return text
    val structured = buildList {
        if (fields.isNotEmpty()) {
            add("## ${document.type}")
            add(fields.take(24).joinToString("\n") { "- **${it.label}** ${it.value}" })
        }
        if (table != null) add("## Распознанный фрагмент таблицы\n\n$table")
    }.joinToString("\n\n")
    val formatted = recoveryAiPrefix(structured, AiCenterAnswerLimit / 2)
    val original = recoveryAiPrefix(text, AiCenterAnswerLimit - formatted.length - 80)
    return "$formatted\n\n## Распознанный текст\n\n$original" +
        if (original.length < text.length) "\n\n[Текст сокращён]" else ""
}

@Composable
internal fun AiDocumentFields(document: AiDocumentData, fields: List<AiDocumentField> = document.fields) {
    if (fields.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(document.type, style = HubType.Section)
        fields.forEach { field ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(field.label, Modifier.weight(1f), style = HubType.Metadata, color = HubPalette.Muted)
                Column(Modifier.weight(2f)) {
                    Text(field.value, style = HubType.Body)
                    if (field.evidence.isNotBlank()) Text(field.evidence, style = HubType.Metadata, color = HubPalette.Muted)
                }
            }
        }
    }
}
