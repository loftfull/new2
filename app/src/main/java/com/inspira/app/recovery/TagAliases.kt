package com.inspira.app.recovery

import org.json.JSONObject

internal class TagAliases(val rules: Map<String, String> = emptyMap()) {
    private val families = rules.entries.groupBy({ tagKey(it.value) }, { it.key })
    fun canonical(tag: String): String = rules[tagKey(tag)] ?: tag

    fun display(tags: List<String>): List<String> = cleanTags(tags.map(::canonical))

    fun searchable(tags: List<String>): List<String> {
        if (rules.isEmpty() || tags.isEmpty()) return tags
        val keys = tags.mapTo(hashSetOf()) { tagKey(canonical(it)) }
        return cleanTags(tags + display(tags) + keys.flatMap { families[it].orEmpty() })
    }

    fun matches(tag: String, query: String): Boolean {
        val key = tagKey(tag)
        return key.contains(query) || families[key].orEmpty().any { it.contains(query) }
    }

    fun keysForSearchWord(word: String): Set<String> {
        val prefix = tagKey(word)
        return families.entries.asSequence().filter { (key, aliases) ->
            (aliases.asSequence() + key).any { tag -> librarySearchTerms(tag).any { tagKey(it).startsWith(prefix) } }
        }.map { it.key }.toSet()
    }

    fun merge(aliases: List<String>, target: String): TagAliases {
        val label = cleanTags(listOf(target)).singleOrNull().orEmpty()
        require(label.isNotBlank() && label.length <= 80) { "Введите название тега до 80 символов" }
        val key = tagKey(label)
        val chosen = aliases.mapTo(hashSetOf(), ::tagKey)
        val from = (aliases + label).mapTo(hashSetOf()) { tagKey(canonical(it)) }
        val updated = rules.toMutableMap()
        for ((alias, current) in rules) {
            if (tagKey(current) in from || alias in chosen || tagKey(current) == key) updated[alias] = label
        }
        for (alias in chosen + from) if (alias != key) updated[alias] = label
        updated.remove(key)
        return TagAliases(updated)
    }

    fun unmerge(target: String): TagAliases = TagAliases(rules.filterValues { tagKey(it) != tagKey(target) })

    fun toJson() = JSONObject(rules)

    companion object {
        fun decode(value: String?): TagAliases = runCatching {
            fromJson(JSONObject(value.orEmpty()))
        }.getOrElse { TagAliases() }

        fun fromJson(value: Any?): TagAliases {
            require(value is JSONObject && value.length() <= 20_000) { "Неверный список объединений тегов" }
            val rules = value.keys().asSequence().associateWith { alias ->
                val target = value.opt(alias)
                require(alias.isNotBlank() && tagKey(alias) == alias &&
                    target is String && target.isNotBlank() && target.length <= 80 &&
                    cleanTags(listOf(target)).singleOrNull() == target && tagKey(target) != alias
                ) { "Неверное объединение тегов" }
                target
            }
            require(rules.values.none { tagKey(it) in rules }) { "В объединениях тегов есть цепочка или цикл" }
            return TagAliases(rules)
        }
    }
}

internal data class TagCatalogPreferences(val added: Set<String> = emptySet(), val hidden: Set<String> = emptySet()) {
    fun ownTags(assigned: List<String>, aliases: TagAliases): List<String> {
        val hiddenKeys = hidden.mapTo(hashSetOf()) { tagKey(aliases.canonical(it)) }
        return alphabeticalTags(aliases.display(assigned + added).filterNot { tagKey(it) in hiddenKeys })
    }
}

internal fun catalogTagsByOrigin(
    entries: List<LibraryEntry>, aliases: TagAliases, hiddenLegacy: Set<String> = emptySet(),
): Pair<List<String>, List<String>> {
    val manual = alphabeticalTags(aliases.display(entries.flatMap(LibraryEntry::manualTags)))
    val manualKeys = manual.mapTo(hashSetOf(), ::tagKey)
    val automatic = alphabeticalTags(aliases.display(entries.flatMap(LibraryEntry::automaticTags)))
        .filterNot { tagKey(it) in manualKeys || tagKey(it) in hiddenLegacy }
    return manual to automatic
}

/** A reversible filter only. Neither the stored hashtags nor search/collection rules are rewritten. */
internal fun serviceTagKeys(entries: List<LibraryEntry>): Set<String> = buildSet {
    addAll(listOf("instagram", "reels", "публикация", "fyp", "viral", "foryou", "foryoupage",
        "рекомендации", "втоп", "вреки", "ad", "ads", "promo", "реклама", "продвижение"))
    entries.asSequence().map(LibraryEntry::sourceLabel).filter { '.' in it }.forEach { add(tagKey(it)) }
}

internal fun tagUsageCounts(entries: List<LibraryEntry>, aliases: TagAliases): Map<String, Int> =
    entries.asSequence().flatMap { aliases.display(it.tags).asSequence() }.groupingBy(::tagKey).eachCount()

internal fun legacyTagCleanupCandidates(
    entries: List<LibraryEntry>, aliases: TagAliases, hiddenLegacy: Set<String>,
): List<String> {
    val serviceKeys = serviceTagKeys(entries)
    return catalogTagsByOrigin(entries, aliases, hiddenLegacy).second.filter { tag ->
        tagKey(tag) in serviceKeys || !isImportSemanticTag(tag)
    }
}

internal fun suggestedTagMerges(tags: List<String>): List<Pair<String, List<String>>> {
    val present = cleanTags(tags).associateBy(::tagKey)
    return listOf(
        "Искусственный интеллект" to setOf("ai", "ии", "искусственный интеллект"),
        "Промпты" to setOf("промпты", "промпт", "промт", "промты", "prompt", "prompts"),
        "Вайбкодинг" to setOf("вайбкодинг", "vibecoding", "vibe coding", "вайб-кодинг"),
        "UI/UX" to setOf("ui/ux", "ux/ui", "ui ux", "ux ui"),
    ).mapNotNull { (target, variants) ->
        val found = variants.mapNotNull(present::get)
        if (found.size >= 2) target to found else null
    }
}
