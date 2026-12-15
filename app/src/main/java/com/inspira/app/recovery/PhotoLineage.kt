package com.inspira.app.recovery

import org.json.JSONObject

/** Accepts only unambiguous image links with a matching parent digest. */
internal class PhotoLineage(attachments: List<JSONObject>) {
    private val byId = attachments.groupBy { it.text("id") }
    private val roots = mutableMapOf<String, JSONObject?>()

    fun asset(id: String): JSONObject? = byId[id]?.singleOrNull()?.takeIf {
        id.isNotBlank() && it.text("sha256").isNotBlank() && it.text("mimeType").startsWith("image/")
    }

    private fun parent(asset: JSONObject): JSONObject? = asset(asset.text("sourceAttachmentId"))
        ?.takeIf { it.text("sha256") == asset.text("sourceSha256") }

    fun descendsFrom(id: String, ancestor: JSONObject): Boolean {
        val seen = hashSetOf<String>()
        var current = asset(id)
        while (current != null && seen.add(current.text("id"))) {
            if (current.text("id") == ancestor.text("id")) return current.text("sha256") == ancestor.text("sha256")
            if (current.text("role") != "EDITED") return false
            current = parent(current)
        }
        return false
    }

    fun root(id: String): JSONObject? {
        val seen = linkedSetOf<String>()
        var key = id
        var original: JSONObject? = null
        while (key !in seen) {
            if (key in roots) {
                original = roots[key]
                break
            }
            seen += key
            val current = asset(key) ?: break
            if (current.text("role") != "EDITED") {
                original = current
                break
            }
            key = parent(current)?.text("id") ?: break
        }
        seen.forEach { roots[it] = original }
        return original
    }
}

internal data class PhotoVersions(val original: JSONObject, val activeId: String, val versions: List<JSONObject>)

internal fun photoVersions(entry: LibraryEntry, attachmentId: String): PhotoVersions? {
    val attachments = entry.attachments
    val lineage = PhotoLineage(attachments)
    val selected = lineage.asset(attachmentId) ?: return null
    val original = entry.imageReplacementSource(selected) ?: lineage.root(attachmentId) ?: return null
    if (entry.hidesMedia(original)) return null
    val rootId = original.text("id")
    val variants = attachments.asReversed().filter {
        val id = it.text("id")
        id != rootId && it.text("role") == "EDITED" && !entry.hidesMedia(it) &&
            (lineage.root(id)?.text("id") == rootId || (original.text("role") == "EDITED" && lineage.descendsFrom(id, original)))
    }
    return PhotoVersions(original, entry.renderAttachment(original).text("recoveryRenderedVariantId").ifBlank { rootId },
        listOf(original) + variants)
}
