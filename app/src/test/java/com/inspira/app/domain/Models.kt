package com.inspira.app.domain

@JvmInline
value class MaterialId(val value: String)

@JvmInline
value class TopicId(val value: String)

data class Topic(
    val id: TopicId,
    val name: String,
    val count: Int,
    val iconKey: String,
    val isHighlighted: Boolean = false,
)

data class Tag(val value: String)

data class SourceProvenance(
    val materialId: MaterialId,
    val locator: String,
)

data class SavedMaterial(
    val id: MaterialId,
    val title: String,
    val tags: List<Tag>,
    val kind: MaterialKind,
    val authorComment: String? = null,
    val isCarousel: Boolean = false,
)

enum class MaterialKind { IMAGE, VIDEO }

data class KnowledgeFragment(
    val id: String,
    val title: String,
    val content: String,
    val provenance: SourceProvenance,
)
