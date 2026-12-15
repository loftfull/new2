package com.inspira.app.data

import com.inspira.app.domain.MaterialKind
import com.inspira.app.domain.SavedMaterial

enum class SavedLibraryFilter(val labelRu: String) {
    ALL("Все"),
    PHOTO("Фото"),
    VIDEO("Видео"),
    CAROUSEL("Карусели"),
    WITH_COMMENTS("С комментариями");

    companion object {
        fun fromLabel(label: String): SavedLibraryFilter =
            entries.firstOrNull { it.labelRu == label } ?: ALL
    }
}

enum class SavedLibrarySort(val labelRu: String) {
    NEWEST_FIRST("Сначала новое"),
    OLDEST_FIRST("Сначала старое");

    fun toggled(): SavedLibrarySort = when (this) {
        NEWEST_FIRST -> OLDEST_FIRST
        OLDEST_FIRST -> NEWEST_FIRST
    }
}

enum class SavedLibraryView(val labelRu: String) {
    GRID("Сетка"),
    LIST("Список");

    fun toggled(): SavedLibraryView = when (this) {
        GRID -> LIST
        LIST -> GRID
    }
}

fun savedLibraryColumns(view: SavedLibraryView): Int = when (view) {
    SavedLibraryView.GRID -> 2
    SavedLibraryView.LIST -> 1
}

/** Deterministic Phase-1 filtering over the local Saved fixture library. */
fun filterSavedLibrary(
    materials: List<SavedMaterial>,
    filter: SavedLibraryFilter,
): List<SavedMaterial> = when (filter) {
    SavedLibraryFilter.ALL -> materials
    SavedLibraryFilter.PHOTO -> materials.filter {
        it.kind == MaterialKind.IMAGE && !it.isCarousel
    }
    SavedLibraryFilter.VIDEO -> materials.filter { it.kind == MaterialKind.VIDEO }
    SavedLibraryFilter.CAROUSEL -> materials.filter { it.isCarousel }
    SavedLibraryFilter.WITH_COMMENTS -> materials.filter {
        !it.authorComment.isNullOrBlank()
    }
}

/**
 * The accepted Saved fixture list is authored newest-first. Phase 1 has no
 * persisted timestamps, so oldest-first is the exact inverse of that canonical
 * deterministic order rather than inferred or fabricated date metadata.
 */
fun sortSavedLibrary(
    materials: List<SavedMaterial>,
    sort: SavedLibrarySort,
): List<SavedMaterial> = when (sort) {
    SavedLibrarySort.NEWEST_FIRST -> materials
    SavedLibrarySort.OLDEST_FIRST -> materials.reversed()
}
