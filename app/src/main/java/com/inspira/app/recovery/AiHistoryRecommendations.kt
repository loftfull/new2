package com.inspira.app.recovery

internal data class AiHistoryRecommendation(val entry: LibraryEntry, val reason: String)

internal fun aiChatQualityScores(history: List<AiChatHistoryEntry>, images: Boolean, action: MaterialAiAction?,
    now: Long = System.currentTimeMillis(),
): Map<String, Int> = history.asSequence().flatMap { it.turns.asSequence() }
    .filter { turn ->
        turn.provider == RecoveryAiProvider.OpenRouter && turn.requestedModel != null && turn.helpful != null &&
            (turn.photoTitle != null) == images && turn.action == action &&
            now - turn.completedAt in 0L..30L * 86_400_000L
    }
    .distinctBy(RecoveryAiTurn::id).groupBy { checkNotNull(it.requestedModel) }
    .filterValues { it.size >= 3 }
    .mapValues { (_, ratings) -> 100 * ratings.count { it.helpful == true } / ratings.size }

internal fun historyRecommendation(entries: List<LibraryEntry>, history: List<AiChatHistoryEntry>, aliases: TagAliases,
    hiddenTags: Set<String>, now: Long = System.currentTimeMillis(), dismissed: Set<String> = emptySet(),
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
    val matches = RelatedMaterials(entries, aliases, hiddenTags)
    val semantic by lazy { SemanticEvidence(entries.filterNot { it.collectionOnly }) }
    var resume: LibraryEntry? = null
    for ((id, _) in explored.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenByDescending { it.key })) {
        val focus = byId.getValue(id)
        val related = matches.forEntry(focus, 12)
            .firstOrNull { it.entry.id !in explored && it.entry.id !in dismissed && it.entry.hasResearchEvidence() }
        if (related != null) {
            val reason = related.commonTag?.let { "Из ваших диалогов · тег «$it»" } ?: "Из ваших диалогов · тема «${focus.topic}»"
            return AiHistoryRecommendation(related.entry, reason)
        }
        val similar = semantic.neighbors(id).firstOrNull { it.id !in explored && it.id !in dismissed }
        if (similar != null) return AiHistoryRecommendation(byId.getValue(similar.id),
            "По содержанию диалога · " + similar.explanation())
        if (resume == null && id !in dismissed && focus.hasResearchEvidence()) resume = focus
    }
    return resume?.let { AiHistoryRecommendation(it, "Продолжить работу с материалом из истории") }
}
