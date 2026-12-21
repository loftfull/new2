package com.inspira.app.recovery

import org.json.JSONObject
import org.json.JSONArray
import java.util.Locale

internal data class CollectionRule(
    val topic: String = "",
    val source: String = "",
    val format: String = "",
    val tag: String = "",
    val favoritesOnly: Boolean = false,
) {
    val hasCriteria get() = topic.isNotBlank() || source.isNotBlank() || format.isNotBlank() || tag.isNotBlank() || favoritesOnly

    fun matches(entry: LibraryEntry, aliases: TagAliases = TagAliases()): Boolean = !entry.collectionOnly &&
        (topic.isBlank() || entry.topic.equals(topic, ignoreCase = true)) &&
        (source.isBlank() || matchesCatalogSource(entry, source)) &&
        (format.isBlank() || entry.format == format) &&
        (tag.isBlank() || entry.tags.any { tagKey(aliases.canonical(it)) == tagKey(aliases.canonical(tag)) }) &&
        (!favoritesOnly || entry.favorite)

    fun summary(): String = listOfNotNull(
        topic.takeIf(String::isNotBlank), source.takeIf(String::isNotBlank)?.let(::catalogSourceLabel),
        format.takeIf(String::isNotBlank), tag.takeIf(String::isNotBlank)?.let { "#${it.trimStart('#')}" },
        "Избранное".takeIf { favoritesOnly },
    ).joinToString(" · ")

    fun toJson(): JSONObject = JSONObject().put("topic", topic).put("source", source).put("format", format)
        .put("tag", tag).put("favoritesOnly", favoritesOnly)

    companion object {
        fun parse(json: JSONObject): CollectionRule {
            require(listOf("topic", "source", "format", "tag").all { !json.has(it) || json.opt(it) is String } &&
                (!json.has("favoritesOnly") || json.opt("favoritesOnly") is Boolean)) { "Повреждено правило коллекции" }
            val source = json.text("source").trim().takeUnless { it == ALL_CATALOG_SOURCES }.orEmpty()
            return CollectionRule(json.text("topic").trim(), source, json.text("format").trim(),
                json.text("tag").trim().trimStart('#'), json.optBoolean("favoritesOnly")).also { value ->
                require(value.hasCriteria && listOf(value.topic, value.source, value.format, value.tag).all { it.length <= 255 }) {
                    "Укажите хотя бы одно допустимое правило"
                }
            }
        }
    }
}

internal data class CollectionSettings(
    val parentId: String? = null,
    val pinned: Boolean = false,
    val position: Long = 0,
    val rule: CollectionRule? = null,
    val materialOrder: List<String> = emptyList(),
) {
    fun encode(): String = if (this == CollectionSettings()) "" else JSONObject()
        .put("parentId", parentId).put("pinned", pinned).put("position", position).put("rule", rule?.toJson())
        .apply { if (materialOrder.isNotEmpty()) put("materialOrder", JSONArray(materialOrder)) }.toString()

    companion object {
        fun parse(value: String): CollectionSettings {
            if (value.isBlank()) return CollectionSettings()
            val json = JSONObject(value)
            require((json.isNull("parentId") || json.opt("parentId") is String) &&
                (!json.has("pinned") || json.opt("pinned") is Boolean) &&
                (!json.has("position") || json.opt("position") is Int || json.opt("position") is Long)) {
                "Повреждены настройки коллекции"
            }
            val parent = json.text("parentId").takeIf(String::isNotBlank)
            val position = json.optLong("position")
            require(position in 0..100_000_000L && (parent == null || parent.length <= 200)) { "Повреждены настройки коллекции" }
            val rule = if (json.has("rule") && !json.isNull("rule")) CollectionRule.parse(json.getJSONObject("rule")) else null
            val order = if (json.has("materialOrder")) json.getJSONArray("materialOrder").let { array ->
                require(rule == null && array.length() <= 10000) { "Повреждён порядок коллекции" }
                List(array.length()) { index ->
                    val id = array.get(index)
                    require(id is String && id.isNotBlank() && id.length <= 200) { "Повреждён порядок коллекции" }
                    id
                }.distinct()
            } else emptyList()
            return CollectionSettings(parent, json.optBoolean("pinned"), position, rule, order)
        }
    }
}

internal data class StarterCollection(val name: String, val color: TopicColor, val icon: String)

internal val starterCollections = listOf(
    StarterCollection("Юмор", TopicColor.Amber, "emoji"),
    StarterCollection("Музыка и танцы", TopicColor.Violet, "music"),
    StarterCollection("Вдохновение", TopicColor.Blue, "palette"),
    StarterCollection("Путешествия", TopicColor.Teal, "travel"),
)
internal const val StarterCollectionsReceipt = "starter-collections-v1"

internal fun manualCollectionOrder(entries: List<LibraryEntry>, order: List<String>): List<LibraryEntry> {
    val ranks = order.withIndex().associate { (index, id) -> id to index }
    return entries.sortedWith(compareBy<LibraryEntry> { ranks[it.id] ?: Int.MAX_VALUE }
        .thenByDescending(LibraryEntry::savedAt).thenBy(LibraryEntry::id))
}

internal val collectionOrder = compareByDescending<LibraryCollection> { it.settings.pinned }
    .thenBy { it.settings.position.takeIf { position -> position > 0 } ?: Long.MAX_VALUE }
    .thenBy { it.name.lowercase(Locale.ROOT) }.thenBy { it.id }

internal fun collectionPath(item: LibraryCollection, byId: Map<String, LibraryCollection>): String {
    val visited = mutableSetOf<String>()
    return generateSequence(item) { current -> byId[current.settings.parentId] }
        .takeWhile { visited.add(it.id) }.map { it.name }.toList().asReversed().joinToString(" / ")
}
