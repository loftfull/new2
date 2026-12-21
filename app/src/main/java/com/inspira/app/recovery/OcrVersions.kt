package com.inspira.app.recovery

import org.json.JSONObject
import java.util.UUID

internal const val OCR_VERSIONS_KEY = "recoveryMediaOcrVersions"

internal fun JSONObject.sameOcrVersion(other: JSONObject, includeEdits: Boolean = true): Boolean =
    listOf("text", "model", "engine", "region").all { field -> opt(field)?.toString() == other.opt(field)?.toString() } &&
        (!includeEdits || text("editedText") == other.text("editedText"))

internal fun JSONObject.ocrRevision(): String = text("scanId").ifBlank {
    UUID.nameUUIDFromBytes(toString().toByteArray(Charsets.UTF_8)).toString()
}

internal fun LibraryEntry.ocrVersions(asset: JSONObject): List<JSONObject> {
    val attachmentId = asset.text("id")
    val sha = asset.text("sha256")
    val active = json.optJSONObject("recoveryMediaOcr")?.optJSONObject(attachmentId)
        ?.takeIf { it.text("sha256") == sha }
    val archived = json.optJSONObject(OCR_VERSIONS_KEY)?.optJSONArray("$attachmentId:$sha")?.objects().orEmpty()
    return listOfNotNull(active) + archived.filter { it.text("sha256") == sha && it.ocrRevision() != active?.ocrRevision() }
}
