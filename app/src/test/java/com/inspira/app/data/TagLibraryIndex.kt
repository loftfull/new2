package com.inspira.app.data

import com.inspira.app.domain.SavedMaterial
import java.util.Locale

data class TagSummary(
    val tag: String,
    val materialCount: Int,
)

/** Deterministic tag index over all accepted Phase-1 fixture surfaces. */
object TagLibraryIndex {
    private val variants: List<SavedMaterial> =
        ReferenceFixtureRepository.savedLibrary + ReferenceFixtureRepository.saved

    private val materialIdsInCanonicalOrder: List<String> =
        variants.map { it.id.value }.distinct()

    fun materialsFor(tag: String): List<SavedMaterial> {
        val normalized = normalizeTag(tag)
        if (normalized.isBlank()) return emptyList()

        return materialIdsInCanonicalOrder.mapNotNull { materialId ->
            variants.firstOrNull { material ->
                material.id.value == materialId &&
                    material.tags.any { normalizeTag(it.value) == normalized }
            }
        }
    }

    fun summaries(): List<TagSummary> {
        val idsByTag = linkedMapOf<String, LinkedHashSet<String>>()
        variants.forEach { material ->
            material.tags.forEach { tag ->
                val normalized = normalizeTag(tag.value)
                if (normalized.isNotBlank()) {
                    idsByTag.getOrPut(normalized) { linkedSetOf() }.add(material.id.value)
                }
            }
        }

        return idsByTag
            .map { (tag, ids) -> TagSummary(tag = "#$tag", materialCount = ids.size) }
            .sortedWith(compareByDescending<TagSummary> { it.materialCount }.thenBy { it.tag })
    }

    fun searchSummaries(query: String): List<TagSummary> {
        val normalizedQuery = normalizeTag(query)
        val all = summaries()
        if (normalizedQuery.isBlank()) return all

        return all.filter { summary ->
            normalizeTag(summary.tag).contains(normalizedQuery)
        }
    }

    private fun normalizeTag(value: String): String =
        value.trim().removePrefix("#").lowercase(Locale.ROOT)
}
