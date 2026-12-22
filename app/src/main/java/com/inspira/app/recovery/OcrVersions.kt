package com.inspira.app.recovery

import org.json.JSONObject
import java.util.UUID

internal const val OCR_VERSIONS_KEY = "recoveryMediaOcrVersions"

internal fun JSONObject.sameOcrVersion(other: JSONObject, includeEdits: Boolean = true): Boolean =
    listOf("text", "model", "engine", "region", "grid").all { field -> opt(field)?.toString() == other.opt(field)?.toString() } &&
        (!includeEdits || text("editedText") == other.text("editedText"))

internal fun JSONObject.ocrRevision(): String = text("scanId").ifBlank {
    UUID.nameUUIDFromBytes(toString().toByteArray(Charsets.UTF_8)).toString()
}

internal fun LibraryEntry.ocrVersions(asset: JSONObject): List<JSONObject> {
    val attachmentId = asset.text("id")
    val sha = asset.text("sha256")
    val active = activeMediaOcr(asset)
    val archived = json.optJSONObject(OCR_VERSIONS_KEY)?.optJSONArray("$attachmentId:$sha")?.objects().orEmpty()
    return listOfNotNull(active) + archived.filter { it.text("sha256") == sha && it.ocrRevision() != active?.ocrRevision() }
}

internal fun LibraryEntry.activeMediaOcr(asset: JSONObject): JSONObject? =
    json.optJSONObject("recoveryMediaOcr")?.optJSONObject(asset.text("id"))
        ?.takeIf { it.text("sha256").isNotBlank() && it.text("sha256") == asset.text("sha256") }

internal fun JSONObject.mediaOcrText(): String = text("editedText").ifBlank { text("text") }

internal fun JSONObject.ocrGrid(): List<List<String>>? {
    val rows = optJSONArray("grid") ?: return null
    if (rows.length() !in 3..60) return null
    val width = rows.optJSONArray(0)?.length()?.takeIf { it in 2..8 } ?: return null
    return (0 until rows.length()).map { index ->
        val row = rows.optJSONArray(index)?.takeIf { it.length() == width } ?: return null
        (0 until width).map { column -> (row.opt(column) as? String)?.take(120) ?: return null }
    }
}
