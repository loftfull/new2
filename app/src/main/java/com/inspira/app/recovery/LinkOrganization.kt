package com.inspira.app.recovery

import android.net.Uri
import android.icu.text.Collator
import android.icu.text.RuleBasedCollator
import org.json.JSONObject
import java.net.URI
import java.util.Locale

internal const val MAX_LINKS_PER_SAVE = 50
private val linkPattern = Regex("""https?://[^\s<>"«»]+""", RegexOption.IGNORE_CASE)

internal fun linksFromText(text: String): List<String> {
    val input = text.trim()
    if (linkPattern.matches(input) && runCatching { canonicalUrl(input) }.isSuccess) return listOf(input)
    return linkPattern.findAll(input)
        .map { match ->
            var url = match.value.trimEnd('.', ',', ';', ']', '}')
            while (url.endsWith(')') && url.count { it == ')' } > url.count { it == '(' }) url = url.dropLast(1)
            url
        }
        .mapNotNull { url -> runCatching { canonicalUrl(url) to url }.getOrNull() }
        .distinctBy { it.first }
        .take(MAX_LINKS_PER_SAVE + 1)
        .map { it.second }
        .toList()
}

internal fun extractSharedUrl(payload: String): String = linksFromText(payload).firstOrNull().orEmpty()

internal fun webDestination(url: String): String {
    val uri = Uri.parse(url)
    if (uri.scheme != "https" || uri.host !in setOf("www.google.com", "google.com", "www.google.ru", "google.ru") ||
        uri.path != "/url" || uri.userInfo != null || uri.port !in setOf(-1, 443)) return url
    val target = (uri.getQueryParameter("url") ?: uri.getQueryParameter("q"))?.trim() ?: return url
    return target.takeIf { runCatching { canonicalUrl(it) }.isSuccess } ?: url
}

internal fun importLinksFromText(text: String): List<String> = linksFromText(text)
    .map(::webDestination).distinctBy(::canonicalUrl)

internal fun publicTelegramEmbedUrl(url: String): String? {
    val uri = runCatching { URI(url) }.getOrNull() ?: return null
    if (!telegramLinkHost(uri.host) || uri.userInfo != null || uri.port !in setOf(-1, 443)) return null
    val parts = uri.path.orEmpty().trim('/').removePrefix("s/").split('/')
    if (parts.size != 2 || !parts[0].matches(Regex("[A-Za-z][A-Za-z0-9_]{3,31}")) ||
        (parts[1].toLongOrNull() ?: 0) <= 0) return null
    return "https://t.me/${parts[0]}/${parts[1]}?embed=1"
}

internal fun telegramLinkHost(host: String?): Boolean =
    host.orEmpty().lowercase(Locale.ROOT).removePrefix("www.") in setOf("t.me", "telegram.me")

internal fun canAssociateSharedMedia(url: String): Boolean = when {
    telegramLinkHost(URI(url).host) -> publicTelegramEmbedUrl(url) != null
    sourceName(url) == "Instagram" -> instagramPostIdentity(url) != null
    else -> true
}

private fun cleanTag(tag: String): String = tag.trim().removePrefix("#").trim()

internal fun tagKey(tag: String): String = cleanTag(tag).lowercase(Locale.ROOT)

internal fun cleanTags(tags: List<String>): List<String> = tags
    .map(::cleanTag)
    .filter(String::isNotBlank)
    .distinctBy(::tagKey)

private val tagCollator by lazy {
    val russian = Collator.getInstance(Locale.forLanguageTag("ru")) as RuleBasedCollator
    RuleBasedCollator(russian.rules + "&Е < ё <<< Ё").apply { strength = Collator.SECONDARY }.freeze()
}

internal fun alphabeticalTags(tags: List<String>): List<String> = cleanTags(tags).sortedWith { first, second ->
    tagCollator.compare(first, second).takeIf { it != 0 } ?: first.compareTo(second)
}

internal data class LinkOrganization(
    val topic: String?,
    val tags: List<String>,
    val confidence: Int,
    val semanticTags: List<String> = tags,
)

private fun topicRule(topic: String, vararg roots: String) = topic to roots.map { root ->
    Regex("(?<![\\p{L}\\p{N}])(?:$root)(?![\\p{L}\\p{N}])")
}

private val topicRules = listOf(
    topicRule("Нейросети", "нейросет\\p{L}*", "искусственн\\p{L}+ интеллект\\p{L}*", "deepseek", "chatgpt", "llm", "генеративн\\p{L}+ ии"),
    topicRule("Недвижимость", "недвижимост\\p{L}*", "новостройк\\p{L}*", "ипотек\\p{L}*", "real estate"),
    topicRule("Автомобили", "кроссовер\\p{L}*", "тест[- ]драйв\\p{L}*", "автомобил\\p{L}*", "test drive"),
    topicRule("Кино", "блокбастер\\p{L}*", "фильм\\p{L}*", "трейлер\\p{L}*", "movie trailer"),
    topicRule("Технологии", "фонар(?:ь|и|я|ю|е|ей|ём|ям|ями|ях)", "flashlight\\p{L}*", "гаджет\\p{L}*"),
    topicRule("Политика", "путин\\p{L}*", "мадуро", "геополитик\\p{L}*", "международн\\p{L}+ отношени\\p{L}*"),
    topicRule("Бизнес", "бизнес(?:а|у|ом|е|ы|ов)?", "бизнес[- ]ниш\\p{L}*", "предпринимательств\\p{L}*"),
    topicRule("Разработка", "github", "программировани\\p{L}*", "kotlin", "python", "javascript"),
    topicRule("Дизайн", "ui[/ ]ux", "figma", "дизайн\\p{L}*", "типографик\\p{L}*"),
    topicRule("Путешествия", "путешестви\\p{L}*", "туристическ\\p{L}*", "travel itinerary"),
    topicRule("Кулинария", "рецепт\\p{L}*", "ингредиент\\p{L}*", "кулинар\\p{L}*", "cooking recipe"),
)
private val hashtags = Regex("(?<![\\p{L}\\p{N}_])#([\\p{L}\\p{N}_]{2,48})")
private val organizationWhitespace = Regex("[\\s\\u00a0]+")

private fun organizationText(text: String, limit: Int): String = linkPattern.replace(text.take(limit), " ")
    .lineSequence().filterNot { it.trimStart().startsWith("content://") || it.trimStart().startsWith("file://") }
    .joinToString(" ").lowercase(Locale.ROOT).replace('_', ' ').replace(organizationWhitespace, " ")

internal fun organizeLink(
    url: String,
    title: String = "",
    description: String = "",
    section: String = "",
    sourceTags: List<String> = emptyList(),
    articleText: String = "",
    sharedCaption: String = "",
): LinkOrganization {
    val uri = runCatching { URI(url) }.getOrNull()
    val path = uri?.path.orEmpty().lowercase(Locale.ROOT)
    val host = uri?.host.orEmpty().lowercase(Locale.ROOT).removePrefix("www.")
    val instagram = sourceName(url) == "Instagram"
    val route = instagramPostIdentity(url)?.first
    val tags = mutableListOf<String>()
    if (instagram) {
        tags += "Instagram"
        tags += if (route == "reel" || route == "reels") "Reels" else "Публикация"
    }
    val captions = listOf(description, sharedCaption).filter(String::isNotBlank).distinct()
    val evidence = listOf(
        organizationText(title, 350) to 8,
        organizationText(section, 120) to 8,
        organizationText(sourceTags.take(24).joinToString(" "), 500) to 6,
        organizationText(captions.joinToString("\n"), 2000) to 5,
        organizationText(articleText, 2500) to 2,
    )
    val seen = evidence.joinToString(" ") { it.first }
    val scored = topicRules.map { (name, signals) ->
        val textScore = signals.sumOf { signal ->
            evidence.firstOrNull { (text, _) -> signal.containsMatchIn(text) }?.second ?: 0
        }
        val pathScore = when (name) {
            "Нейросети" -> if (!instagram && signals.any { it.containsMatchIn(path) }) 4 else 0
            "Автомобили" -> if (host in setOf("autopanorama.ru", "5koleso.ru")) 5 else 0
            "Кино" -> if (host == "lifehacker.ru" && "trejler" in path) 4 else 0
            "Технологии" -> if (host == "ixbt.com" && path.startsWith("/live/flashlight/")) 5 else 0
            else -> 0
        }
        name to (textScore + pathScore)
    }.sortedByDescending { it.second }
    val (candidate, score) = scored.first()
    val topic = candidate.takeIf { score >= 4 && score - scored[1].second >= 2 }
    val semantic = mutableListOf<String>()
    when {
        topic == "Нейросети" -> {
            if ("deepseek" in seen || "deepseek" in path) semantic += "DeepSeek"
            if ("chatgpt" in seen || "chatgpt" in path) semantic += "ChatGPT"
        }
        topic == "Недвижимость" && "новостройк" in seen -> semantic += "Новостройки"
        topic == "Автомобили" && (path.startsWith("/test-drives/") || path.startsWith("/tests/") ||
            "тест-драйв" in seen) -> semantic += "Тест-драйв"
        topic == "Кино" && ("трейлер" in seen || "trejler" in path) -> semantic += "Трейлер"
        topic == "Технологии" && ruleEvidenceForFlashlight(seen, path) -> semantic += "Фонари"
        topic == "Политика" && ("мадуро" in seen || "международн" in seen) -> semantic += "Международные отношения"
        topic == "Бизнес" && "ниш" in seen -> semantic += "Бизнес-ниши"
    }
    tags += semantic
    tags += sourceTags
    if (section.isNotBlank()) tags += section
    for (caption in captions + articleText.take(2500)) {
        tags += hashtags.findAll(linkPattern.replace(caption.take(2500), " ")).take(16).map { it.groupValues[1] }.toList()
    }
    if (tags.isEmpty() && host.isNotBlank()) tags += host
    return LinkOrganization(topic, cleanTags(tags).take(16), if (topic == null) 0 else score, semantic)
}

internal fun importLocalTagSuggestions(
    url: String,
    title: String,
    description: String,
    sharedCaption: String,
    catalog: List<String> = emptyList(),
    additionalEvidence: List<String> = emptyList(),
): List<String> {
    val supportingText = additionalEvidence.take(6).joinToString("\n") { it.take(500) }
    val evidence = listOf(title, description, sharedCaption, supportingText).joinToString("\n")
    fun words(value: String) = value.lowercase(Locale.ROOT).replace(importTagSeparators, " ").trim()
    val wordList = " ${words(evidence.take(12_000))} "
    val relevant = cleanTags(catalog).asSequence().filter(::isImportSemanticTag).filter { label ->
        val phrase = words(label)
        phrase.length >= 2 && " $phrase " in wordList
    }.take(5).toList()
    val semantic = organizeLink(url, title, description, articleText = supportingText, sharedCaption = sharedCaption).semanticTags
    return cleanTags(relevant + semantic).filter(::isImportSemanticTag).take(5)
}

private val importTagSeparators = Regex("[^\\p{L}\\p{N}]+")

private fun ruleEvidenceForFlashlight(text: String, path: String): Boolean =
    "фонар" in text || "flashlight" in text || "/flashlight/" in path

internal fun LinkOrganization.importTopic(catalog: Collection<String>): String? {
    val candidate = topic?.takeIf { confidence >= 6 } ?: return null
    catalog.firstOrNull { it.equals(candidate, ignoreCase = true) }?.let { return it }
    val preset = when (candidate) {
        "Нейросети" -> TopicCoverPreset.Prompts
        "Разработка", "Технологии" -> TopicCoverPreset.AI
        else -> topicCoverFor(candidate)
    } ?: return null
    return catalog.firstOrNull { it == preset.label } ?: catalog.firstOrNull { topicCoverFor(it) == preset }
}

internal fun JSONObject.applyAutomaticOrganization(organization: LinkOrganization) {
    val importTopicCatalog = optJSONArray("recoveryImportTopicCatalog")?.strings()
    val proposed = if (importTopicCatalog == null) organization.topic else organization.importTopic(importTopicCatalog)
    val previousConfidence = optInt("recoveryAutoTopicConfidence")
    val strongEnough = organization.confidence > previousConfidence ||
        organization.confidence == previousConfidence && proposed == text("recoveryAutoTopic")
    if (proposed != null && strongEnough && !optBoolean("recoveryTopicEdited")) {
        put("recoveryAutoTopic", proposed)
        put("recoveryAutoTopicConfidence", organization.confidence)
    }
}
