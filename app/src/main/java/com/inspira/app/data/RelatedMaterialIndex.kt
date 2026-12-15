package com.inspira.app.data

import com.inspira.app.domain.SavedMaterial

/** Deterministic related-material selection over the accepted local library fixtures. */
object RelatedMaterialIndex {
    fun forMaterial(
        material: SavedMaterial,
        limit: Int = 2,
    ): List<SavedMaterial> {
        if (limit <= 0) return emptyList()

        val sourceTags = material.tags.map { it.value }.toSet()
        if (sourceTags.isEmpty()) return emptyList()

        data class Candidate(
            val material: SavedMaterial,
            val sharedTagCount: Int,
            val sourceIndex: Int,
        )

        return ReferenceFixtureRepository.savedLibrary
            .mapIndexedNotNull { index, candidate ->
                if (candidate.id == material.id || candidate.title == material.title) {
                    return@mapIndexedNotNull null
                }
                val shared = candidate.tags.count { it.value in sourceTags }
                if (shared == 0) null else Candidate(candidate, shared, index)
            }
            .sortedWith(
                compareByDescending<Candidate> { it.sharedTagCount }
                    .thenBy { it.sourceIndex },
            )
            .take(limit)
            .map { it.material }
    }
}
