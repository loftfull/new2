package com.inspira.app.recovery

import org.json.JSONObject

internal const val ResearchClaimProtocol = """
Верни только JSON без пояснений и Markdown-обёртки:
{"claims":[{"text":"одно атомарное утверждение","evidence":[{"source":1,"quote":"точный фрагмент источника"}]}],"inferences":["вывод или гипотеза"],"gaps":["чего нельзя установить"]}.
Номера источников начинаются с 1. Каждый факт помести в отдельную строку claims и приложи достаточную дословную цитату.
Если источники расходятся, передай их позиции отдельными фактами, укажи расхождение в inferences.
"""

internal data class ResearchClaimAudit(val markdown: String, val citedClaims: Int, val unverifiedClaims: Int)

private val numberInResearchClaim = Regex("""(?<![\p{L}\p{N}])[-−]?\d+(?:[.,]\d+)?(?:\s?%)?""")
private val claimWhitespace = Regex("""[\p{Z}\s]+""")
private fun normalizeClaim(value: String) = value.replace(claimWhitespace, " ").trim()
private fun literalMarkdown(value: String): String = buildString {
    val special = "\\[]()*_~`<>#!|"
    value.forEach { ch -> if (ch in special) append('\\'); append(ch) }
}
private fun claimNumbers(value: String) = numberInResearchClaim.findAll(value).map {
    it.value.replace(',', '.').replace("−", "-").replace(" ", "")
}.toSet()

internal fun auditResearchClaims(raw: String, sources: List<AiCenterSource>): ResearchClaimAudit {
    val text = recoveryAiPrefix(raw.trim(), AiCenterAnswerLimit)
    val json = runCatching {
        JSONObject(if (text.startsWith("```")) text.substringAfter('\n').removeSuffix("```").trim() else text)
    }.getOrNull()
    val claims = json?.optJSONArray("claims")?.objects()
    if (claims == null || claims.isEmpty() && json.optJSONArray("gaps")?.length() == 0) {
        return ResearchClaimAudit("### Требуют сверки\nМодель вернула ответ без проверяемой структуры.\n\n" +
            verifiedResearchAnswer(text, sources), 0, 1)
    }
    val normalizedSources = sources.map { normalizeClaim(it.excerpt) }
    val attached = mutableListOf<String>()
    var invalidClaims = 0
    val unchecked = mutableListOf<String>()
    for (claim in claims.take(24)) {
        val assertion = recoveryAiPrefix(normalizeClaim(claim.text("text")), 600)
        if (assertion.isEmpty()) {
            invalidClaims++
            continue
        }
        val related = claim.optJSONArray("evidence")?.objects().orEmpty().take(4).mapNotNull { row ->
            val number = row.opt("source") as? Int ?: return@mapNotNull null
            val quote = normalizeClaim(row.text("quote"))
            val excerpt = normalizedSources.getOrNull(number - 1) ?: return@mapNotNull null
            if (quote.length !in 12..520 || !excerpt.contains(quote)) null else number to quote
        }.distinct()
        val numbers = claimNumbers(assertion)
        val evidenceNumbers = related.flatMapTo(hashSetOf()) { (_, quote) -> claimNumbers(quote) }
        if (related.isEmpty() || !evidenceNumbers.containsAll(numbers)) {
            unchecked += "- ${literalMarkdown(assertion)}"
        } else {
            attached += "- ${literalMarkdown(assertion)}\n" + related.joinToString("\n") { (number, quote) ->
                "  > «${literalMarkdown(quote)}» [$number]"
            }
        }
    }
    val markdown = buildString {
        if (attached.isNotEmpty()) {
            appendLine("### Утверждения с дословными цитатами")
            appendLine("Цитаты сверены с приложенным текстом. Связь вывода с цитатой можно проверить по источнику.")
            attached.forEach { appendLine(it) }
        }
        if (unchecked.isNotEmpty() || claims.size > 24 || invalidClaims > 0) {
            appendLine("\n### Требуют сверки")
            unchecked.forEach { appendLine(it) }
            if (claims.size > 24) appendLine("Часть утверждений превышает лимит проверки.")
            if (invalidClaims > 0) appendLine("Модель вернула пустые утверждения.")
        }
        for ((key, label) in listOf("inferences" to "Выводы модели", "gaps" to "Пробелы в данных")) {
            val rows = json.optJSONArray(key)?.strings().orEmpty().map(::normalizeClaim).filter(String::isNotBlank).take(8)
            if (rows.isNotEmpty()) {
                appendLine("\n### $label")
                rows.forEach { appendLine("- ${literalMarkdown(recoveryAiPrefix(it, 500))}") }
            }
        }
    }.trim()
    val uncheckedCount = unchecked.size + invalidClaims + (claims.size - 24).coerceAtLeast(0)
    if (markdown.isBlank()) return ResearchClaimAudit("### Требуют сверки\nМодель не вернула утверждений или проверяемых источников.", 0, 1)
    return ResearchClaimAudit(recoveryAiPrefix(markdown, AiCenterAnswerLimit), attached.size, uncheckedCount)
}
