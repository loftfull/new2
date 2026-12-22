package com.inspira.app.recovery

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
    val fields = schema?.labels.orEmpty().flatMap { (label, aliases) ->
        val pattern = Regex("""^(?:$aliases)\s*(?:[:№=–—]|\s+-\s+|\s{2,})\s*(\S.*)$""", RegexOption.IGNORE_CASE)
        lines.mapNotNull { line -> pattern.matchEntire(line)?.groupValues?.get(1)?.trim()?.let { value ->
            AiDocumentField(label, value, line)
        } }.distinctBy(AiDocumentField::value).take(4)
    }
    return AiDocumentData(schema?.name ?: if (table != null) "Таблица" else "Документ", fields, table)
}
