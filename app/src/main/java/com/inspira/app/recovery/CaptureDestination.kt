package com.inspira.app.recovery

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

internal enum class CaptureDestination(val label: String) {
    Library("Библиотека"), Collections("Коллекции"), Notes("Заметки"),
}

internal const val CaptureOutsideLibraryKey = "recoveryCaptureOutsideLibrary"
internal const val NoteMaterialsKey = "recoveryNoteMaterials"

internal data class CapturePlacement(val inLibrary: Boolean = true, val inNotes: Boolean = false,
    val noteId: String? = null) {
    fun encode(): JSONObject = JSONObject().put("library", inLibrary).put("notes", inNotes).put("noteId", noteId)

    companion object {
        fun decode(raw: JSONObject?): CapturePlacement = CapturePlacement(
            inLibrary = raw?.optBoolean("library", true) ?: true,
            inNotes = raw?.optBoolean("notes") ?: false,
            noteId = raw?.text("noteId")?.takeIf(String::isNotBlank),
        )
    }
}

internal val LibraryEntry.captureOutsideLibrary get() = json.optBoolean(CaptureOutsideLibraryKey)
internal val LibraryEntry.noteMaterialIds: List<String>
    get() = if (savedInNotes && json.optBoolean("recoverySharedContent")) {
        json.optJSONArray(NoteMaterialsKey)?.strings().orEmpty().filter(String::isNotBlank).distinct()
    } else emptyList()

internal fun JSONObject.putNoteMaterials(ids: Collection<String>) {
    put(NoteMaterialsKey, JSONArray(ids.distinct()))
}

internal fun archivedNoteMaterialIds(entry: LibraryEntry, materialMap: Map<String, String>,
    localExists: (String) -> Boolean): List<String> = entry.noteMaterialIds.mapNotNull { oldId ->
    materialMap[oldId] ?: oldId.takeUnless(localExists)
}.distinct()

internal fun catalogCaptureEntries(all: List<LibraryEntry>, collections: List<LibraryCollection>, projectIds: Set<String>): List<LibraryEntry> {
    val retained = collections.asSequence().filter { it.settings.rule == null }
        .flatMap { it.visibleMembers.asSequence() }.toMutableSet()
    all.asSequence().flatMap { it.noteMaterialIds.asSequence() }.forEach(retained::add)
    return all.filterNot { it.collectionOnly || it.savedInNotes || it.id in projectIds ||
        (it.captureOutsideLibrary && it.id in retained) }
}

internal data class CaptureRecommendation(val destination: CaptureDestination, val reason: String)

private val instructional = Regex("(?:урок|обучени|пошагов|руководств|гайды?\\b|tutorial|how to|рецепт|инструкци|объясня)")
private val documentName = Regex("(?<![\\p{L}\\p{N}])(?:скан\\p{L}*|договор\\p{L}*|контракт\\p{L}*|акт|сч[её]т|квитанци\\p{L}*|agreement|contract|invoice|receipt)(?![\\p{L}\\p{N}])")
private val leisure = Regex("(?:юмор|комеди|мем(?:ы|чик|ов)?\\b|танц(?:ы|евальн|уют)|пранк|(?:funny|dance) (?:clip|video|challenge)|красивые пейзажи)")

internal fun suggestCaptureDestination(evidence: String, files: List<ImportFile>): CaptureRecommendation? {
    val text = evidence.lowercase(Locale.ROOT)
    if (files.any { it.readable && documentName.containsMatchIn(it.name.lowercase(Locale.ROOT)) }) {
        return CaptureRecommendation(CaptureDestination.Notes, "Похоже на личный документ")
    }
    if (instructional.containsMatchIn(text)) return CaptureRecommendation(CaptureDestination.Library, "Похоже на обучающий материал")
    if (leisure.containsMatchIn(text)) return CaptureRecommendation(CaptureDestination.Collections, "Похоже на развлекательный материал")
    return null
}
