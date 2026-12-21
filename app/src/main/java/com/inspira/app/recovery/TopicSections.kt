package com.inspira.app.recovery

import java.util.Locale
import org.json.JSONObject

private const val SECTION_FIELD = "recoveryTopicSection"

internal const val UnassignedSection = ""

internal data class TopicSection(val name: String, val count: Int)

internal fun cleanTopicSectionName(name: String): String =
    name.trim().replace(Regex("\\s+"), " ").take(80)

internal fun topicSectionKey(name: String) = cleanTopicSectionName(name).lowercase(Locale.ROOT)

internal val LibraryEntry.topicSection: String?
    get() = json.optJSONObject(SECTION_FIELD)?.takeIf { it.text("topic") == topic }
        ?.text("name")?.let(::cleanTopicSectionName)?.takeIf(String::isNotBlank)

internal fun applyTopicSection(record: JSONObject, topic: String?, sectionName: String?, manual: Boolean = true) {
    val name = sectionName?.let(::cleanTopicSectionName)
    if (topic.isNullOrBlank() || topic == "Без темы" || name.isNullOrBlank()) {
        record.remove(SECTION_FIELD)
    } else {
        if (manual) record.put("topic", topic).put("recoveryTopicEdited", true)
        record.put(SECTION_FIELD, JSONObject().put("topic", topic).put("name", name))
    }
}

internal fun topicSections(entries: List<LibraryEntry>, topic: String): List<TopicSection> =
    entries.asSequence().filter { !it.collectionOnly && it.topic == topic }
        .mapNotNull { it.topicSection }
        .groupBy(::topicSectionKey).values.map { TopicSection(it.first(), it.size) }
        .sortedBy { topicSectionKey(it.name) }

internal fun matchesTopicSection(entry: LibraryEntry, section: String?): Boolean =
    when (section) {
        null -> true
        UnassignedSection -> entry.topicSection == null
        else -> entry.topicSection?.let(::topicSectionKey) == topicSectionKey(section)
    }
