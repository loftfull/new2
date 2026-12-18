package com.inspira.app.recovery

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

private const val DownloadHistoryField = "recoveryDownloadHistory"
private const val DownloadHistoryLimit = 8
internal const val RecentDownloadEventsLimit = 300

internal enum class DownloadOutcome(val label: String) {
    Ready("Сохранено"),
    Partial("Сохранено частично"),
    Failed("Ошибка загрузки"),
    Cancelled("Отменено"),
}

internal data class DownloadContents(val images: Int, val videos: Int, val files: Int, val text: Boolean)

internal data class DownloadEvent(
    val id: String,
    val at: Long,
    val revision: Long,
    val outcome: DownloadOutcome,
    val contents: DownloadContents,
) {
    fun json(): JSONObject = JSONObject().put("id", id).put("at", at).put("revision", revision)
        .put("outcome", outcome.name).put("images", contents.images).put("videos", contents.videos)
        .put("files", contents.files).put("text", contents.text)
}

internal data class DownloadHistoryRow(val entry: LibraryEntry, val event: DownloadEvent)

private fun downloadOutcome(state: ImportState?): DownloadOutcome? = when (state) {
    ImportState.Ready -> DownloadOutcome.Ready
    ImportState.Partial -> DownloadOutcome.Partial
    ImportState.Error, ImportState.Failed -> DownloadOutcome.Failed
    ImportState.Cancelled -> DownloadOutcome.Cancelled
    else -> null
}

private val DownloadEventId = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
private val DownloadEventOrder = compareByDescending<DownloadEvent> { it.at }.thenByDescending { it.revision }

private fun storedDownloadEvents(record: JSONObject): List<DownloadEvent> = record.optJSONArray(DownloadHistoryField)
    ?.objects().orEmpty().mapNotNull { row ->
        val id = row.text("id")
        val at = row.optLong("at", -1)
        val revision = row.optLong("revision", -1)
        val outcome = DownloadOutcome.entries.find { it.name == row.text("outcome") }
        if (!DownloadEventId.matches(id) || at !in 1..253_402_300_799_999L || revision < 0 || outcome == null) null
        else DownloadEvent(id, at, revision, outcome, DownloadContents(
            row.optInt("images").coerceIn(0, 1000), row.optInt("videos").coerceIn(0, 1000),
            row.optInt("files").coerceIn(0, 1000), row.optBoolean("text"),
        ))
    }.distinctBy(DownloadEvent::id).sortedWith(DownloadEventOrder).take(DownloadHistoryLimit)

private fun JSONObject.putDownloadEvents(events: List<DownloadEvent>) {
    if (events.isEmpty()) remove(DownloadHistoryField)
    else put(DownloadHistoryField, JSONArray(events.map { it.json() }))
}

/** Retain only structured event evidence. Raw URLs, provider responses and exception text cannot enter the journal. */
internal fun sanitizeDownloadHistory(record: JSONObject) {
    record.putDownloadEvents(storedDownloadEvents(record))
}

/** Existing events win conflicts while distinct archived outcomes are merged without replacing the material. */
internal fun mergeDownloadHistory(target: JSONObject, incoming: JSONObject): Boolean {
    val current = storedDownloadEvents(target)
    val combined = (current + storedDownloadEvents(incoming)).distinctBy(DownloadEvent::id)
        .sortedWith(DownloadEventOrder).take(DownloadHistoryLimit)
    if (combined == current) return false
    target.putDownloadEvents(combined)
    return true
}

internal fun recordDownloadOutcome(previous: LibraryEntry, record: JSONObject, store: LibraryStore) {
    val entry = LibraryEntry(record)
    val outcome = downloadOutcome(entry.importState) ?: return
    if (entry.url.isBlank() || entry.collectionOnly || (previous.importState == entry.importState && previous.importRevision == entry.importRevision)) return
    val existing = storedDownloadEvents(record)
    val event = DownloadEvent(UUID.randomUUID().toString(), System.currentTimeMillis(), entry.importRevision, outcome,
        entry.downloadContents(store))
    val last = existing.firstOrNull { it.revision == event.revision }
    // A worker can publish a partial result and then retry at the same revision.
    if (last?.outcome == event.outcome && last.contents == event.contents) return
    record.putDownloadEvents((listOf(event) + existing).sortedWith(DownloadEventOrder).take(DownloadHistoryLimit))
}

internal fun downloadHistoryRows(entries: List<LibraryEntry>, store: LibraryStore): List<DownloadHistoryRow> = entries.asSequence()
    .filter { it.url.isNotBlank() && !it.collectionOnly }
    .flatMap { entry ->
        val stored = storedDownloadEvents(entry.json)
        if (stored.isNotEmpty()) stored.asSequence().map { DownloadHistoryRow(entry, it) }
        else downloadOutcome(entry.importState)?.let { outcome ->
            val fetched = entry.web?.optLong("fetchedAt") ?: 0
            sequenceOf(DownloadHistoryRow(entry, DownloadEvent("legacy", maxOf(entry.savedAt, fetched),
                entry.importRevision, outcome, entry.downloadContents(store))))
        } ?: emptySequence()
    }.sortedWith(compareBy<DownloadHistoryRow, DownloadEvent>(DownloadEventOrder) { it.event }.thenBy { it.entry.id })
    .take(RecentDownloadEventsLimit).toList()

private fun LibraryEntry.downloadContents(store: LibraryStore): DownloadContents {
    val available = visualAttachments.filter { asset ->
        asset.text("role") in setOf("CONTENT", "ORIGINAL", "") && store.historyFileAvailable(asset)
    }.distinctBy { it.text("sha256") }
    val images = available.count { it.text("mimeType").startsWith("image/") }
    val videos = available.count { it.text("mimeType").startsWith("video/") }
    return DownloadContents(images, videos, available.size - images - videos,
        readerBody.isNotBlank() || readerBlocks.any { it.readerBlockText().isNotBlank() })
}

internal fun downloadOpenableMedia(entry: LibraryEntry, store: LibraryStore): JSONObject? {
    val assets = galleryAssets(entry, null)
    fun available(prefix: String) = assets.firstOrNull {
        it.text("id").isNotBlank() && it.text("role") in setOf("CONTENT", "ORIGINAL", "") &&
            it.text("mimeType").startsWith(prefix) && store.historyFileAvailable(it)
    }
    return available("video/") ?: available("image/")
}

private fun LibraryStore.historyFileAvailable(asset: JSONObject): Boolean =
    if (asset.text("mimeType").startsWith("video/")) usableVideoFile(asset) != null
    else localFile(asset)?.length()?.let { it > 0 } == true
