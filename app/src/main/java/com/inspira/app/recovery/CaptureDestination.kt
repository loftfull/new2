package com.inspira.app.recovery

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

internal enum class CaptureDestination(val label: String) {
    Library("Библиотека"), Collections("Коллекции"), Notes("Заметки"),
}

internal const val CaptureOutsideLibraryKey = "recoveryCaptureOutsideLibrary"
internal const val NoteMaterialsKey = "recoveryNoteMaterials"

internal data class CaptureNoteDraft(val body: String = "", val folder: String = "", val pinned: Boolean = false) {
    fun encode(): JSONObject = JSONObject().put("body", body).put("folder", folder).put("pinned", pinned)
}

internal data class CapturePlacement(val inLibrary: Boolean = true, val inNotes: Boolean = false,
    val noteId: String? = null, val newNote: CaptureNoteDraft? = null) {
    fun encode(): JSONObject = JSONObject().put("library", inLibrary).put("notes", inNotes).put("noteId", noteId)
        .put("newNote", newNote?.encode())

    companion object {
        fun decode(raw: JSONObject?): CapturePlacement = CapturePlacement(
            inLibrary = raw?.optBoolean("library", true) ?: true,
            inNotes = raw?.optBoolean("notes") ?: false,
            noteId = raw?.text("noteId")?.takeIf(String::isNotBlank),
            newNote = raw?.optJSONObject("newNote")?.let {
                CaptureNoteDraft(it.text("body"), it.text("folder"), it.optBoolean("pinned"))
            },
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

internal data class CaptureRecommendation(
    val destination: CaptureDestination,
    val reason: String,
    val topic: String? = null,
    val section: String? = null,
    val collectionId: String? = null,
    val noteId: String? = null,
)

private fun captureCue(expression: String): Regex =
    Regex("(?<![\\p{L}\\p{N}])(?:$expression)(?![\\p{L}\\p{N}])")

private val instructional = captureCue(
    "урок\\p{L}*|обучени\\p{L}*|пошагов\\p{L}*|руководств\\p{L}*|гайд\\p{L}*|инструкци\\p{L}*|" +
        "рецепт\\p{L}*|объясня\\p{L}*|как (?:сделать|снять|приготовить|настроить)|" +
        "tutorials?|how to|recipes?|ingredients|step by step|tips? (?:to|for)|" +
        "home exercises?|exercises? (?:for|you should)|case study|learn how|travel guide|itinerary"
)
private val documentName = captureCue(
    "скан\\p{L}*|договор\\p{L}*|контракт\\p{L}*|акт|счет|квитанци\\p{L}*|agreement|contract|invoice|receipt"
)
private val personalNote = captureCue(
    "моя заметка|заметка (?:себе|для себя)|личная заметка|мой чек лист|мой конспект|" +
        "напомнить себе|мои задачи|для моего проекта|personal note|note to self|my checklist|remind me"
)
private val leisure = captureCue(
    "юмор\\p{L}*|комеди\\p{L}*|мем(?:ы|чик|ов)?|танц(?:ы|евальн\\p{L}*|уют)|пранк\\p{L}*|" +
        "(?:funny|dance) (?:clip|video|challenge)|красивые пейзажи|funny moments|" +
        "photos? of the year|travel inspiration|cinematic (?:shots|video)|" +
        "behind the scenes|music video|live performance|stand up comedy"
)
private val promotion = captureCue("giveaway|розыгрыш\\p{L}*|розыгрыш призов|win (?:our|a)|промокод\\p{L}*")
private val starterCollectionCues = mapOf(
    "Юмор" to captureCue("юмор\\p{L}*|мем(?:ы|чик|ов)?|пранк\\p{L}*|funny (?:clip|video|moments)|stand up comedy"),
    "Музыка и танцы" to captureCue("танц(?:ы|евальн\\p{L}*|уют)|dance (?:clip|video|challenge)|music video|live performance"),
    "Вдохновение" to captureCue("подборка идей|идеи для вдохновения|mood board|visual inspiration"),
    "Путешествия" to captureCue("travel inspiration|красивые пейзажи|виды из путешествия"),
)
private val captureNoise = Regex("""https?://\S+|(?<!\w)[@#][\p{L}\p{N}_.-]+""")
private val captureSeparators = Regex("[^\\p{L}\\p{N}]+")
private val captureStopWords = setOf("мой", "моя", "мои", "для", "the", "and", "my", "new", "все", "общее")

private fun captureWords(text: String): List<String> = text.lowercase(Locale.ROOT).replace('ё', 'е')
    .split(captureSeparators).filter { it.isNotEmpty() }

private fun <T> matchingCaptureTarget(text: String, candidates: List<T>, name: (T) -> String): T? {
    val words = captureWords(text).filterNot(captureStopWords::contains)
    if (words.isEmpty()) return null
    val ranked = candidates.mapNotNull { candidate ->
        val label = captureWords(name(candidate)).filterNot(captureStopWords::contains)
        if (label.isEmpty() || (label.size == 1 && label.single().length < 4)) return@mapNotNull null
        val exact = words.windowed(label.size).any { it == label }
        if (!exact) return@mapNotNull null
        candidate to label.sumOf(String::length)
    }.sortedByDescending { it.second }
    val first = ranked.firstOrNull() ?: return null
    return first.first.takeIf { ranked.getOrNull(1)?.second != first.second }
}

/** Routes from verified preview text and the user's local catalog. Public captions never select a personal note. */
internal fun suggestCaptureDestination(
    evidence: String,
    files: List<ImportFile>,
    userText: String = "",
    topic: String? = null,
    sections: List<String> = emptyList(),
    collections: List<LibraryCollection> = emptyList(),
    notes: List<LibraryEntry> = emptyList(),
): CaptureRecommendation? {
    val text = captureWords(captureNoise.replace(evidence.take(4000), " ")).joinToString(" ")
    val privateText = captureWords(captureNoise.replace(userText.take(4000), " ")).joinToString(" ")
    val namedDocument = files.any { file ->
        file.readable && (file.mime.startsWith("application/") || file.mime.startsWith("text/") || file.mime.startsWith("image/")) &&
            documentName.containsMatchIn(captureWords(file.name).joinToString(" "))
    }
    if (namedDocument || personalNote.containsMatchIn(privateText)) {
        val note = matchingCaptureTarget(privateText, notes, LibraryEntry::title)
        return CaptureRecommendation(CaptureDestination.Notes,
            if (namedDocument) "Похоже на личный документ" else "Похоже на личную запись", noteId = note?.id)
    }
    val section = matchingCaptureTarget(text, sections) { it }
    if (!promotion.containsMatchIn(text) && instructional.containsMatchIn(text)) {
        return CaptureRecommendation(CaptureDestination.Library, "Похоже на инструкцию или учебный материал",
            topic = topic, section = section)
    }
    val manual = collections.filter { it.settings.rule == null }
    val cueMatches = manual.filter { candidate ->
        starterCollectionCues.entries.any { (name, cue) -> candidate.name.equals(name, ignoreCase = true) && cue.containsMatchIn(text) }
    }
    val exactCollection = matchingCaptureTarget(text, manual, LibraryCollection::name)
    val collection = when {
        exactCollection != null && starterCollectionCues.keys.none { it.equals(exactCollection.name, true) } -> exactCollection
        cueMatches.size > 1 -> null
        else -> exactCollection ?: cueMatches.singleOrNull()
    }
    if (!promotion.containsMatchIn(text) && (leisure.containsMatchIn(text) || collection != null)) {
        return CaptureRecommendation(CaptureDestination.Collections,
            if (collection == null) "Похоже на материал для подборки" else "Подходит к коллекции «${collection.name}»",
            collectionId = collection?.id)
    }
    if (topic != null && !promotion.containsMatchIn(text)) {
        return CaptureRecommendation(CaptureDestination.Library, "Тема определена по содержанию",
            topic = topic, section = section)
    }
    return null
}
