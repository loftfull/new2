package com.inspira.app.recovery

internal data class AiHistoryRecommendation(val entry: LibraryEntry, val reason: String)

internal fun historyRecommendation(entries: List<LibraryEntry>, history: List<AiChatHistoryEntry>, aliases: TagAliases,
    hiddenTags: Set<String>, now: Long = System.currentTimeMillis(),
): AiHistoryRecommendation? {
    val byId = entries.associateBy(LibraryEntry::id)
    val explored = linkedMapOf<String, Int>()
    history.flatMap(AiChatHistoryEntry::turns).withIndex().forEach { (position, turn) ->
        val age = now - turn.completedAt
        val weight = when {
            turn.completedAt == 0L && position < 12 -> 1
            turn.completedAt <= 0 || age !in 0L..30L * 86_400_000L -> 0
            age <= 7L * 86_400_000L -> 3
            else -> 1
        }
        if (weight > 0) turn.references.asSequence().filter { reference ->
            val item = byId[reference.id] ?: return@filter false
            resolveAiCenterReferenceTarget(reference.reference(), listOf(item))?.materialId == item.id
        }.map(AiCenterSource::id).distinct().forEach { id ->
            explored[id] = (explored[id] ?: 0) + weight
        }
    }
    val focus = explored.entries.maxWithOrNull(compareBy<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
        ?.key?.let(byId::get) ?: return null
    val related = RelatedMaterials(entries, aliases, hiddenTags).forEntry(focus)
        .firstOrNull { it.entry.id !in explored && it.entry.hasResearchEvidence() }
    val choice = related?.entry ?: focus.takeIf(LibraryEntry::hasResearchEvidence) ?: return null
    val reason = if (related != null) {
        related.commonTag?.let { "Из ваших диалогов · тег «$it»" } ?: "Из ваших диалогов · тема «${focus.topic}»"
    } else "Продолжить работу с материалом из истории"
    return AiHistoryRecommendation(choice, reason)
}
