package com.inspira.app.recovery

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Read model for a single catalog snapshot. Never retained across an edit or a profile switch. */
internal class MaterialIntelligence(private val entry: LibraryEntry) {
    data class Scan(val asset: JSONObject, val revision: JSONObject) {
        val text get() = revision.mediaOcrText()
        val document by lazy { structureAiDocument(text) }
    }

    val scans: List<Scan> by lazy {
        if ((entry.json.optJSONObject("recoveryMediaOcr")?.length() ?: 0) == 0) emptyList()
        else entry.visualAttachments.mapNotNull { asset ->
            entry.activeMediaOcr(asset)?.takeIf { it.mediaOcrText().isNotBlank() }?.let { Scan(asset, it) }
        }
    }
    val pages by lazy { entry.researchPdfPages().toList() }
    val speech by lazy { entry.searchableVideoText() }
    val pictures by lazy { galleryAssets(entry, null).filter {
        it.text("mimeType").startsWith("image/") && it.text("role") !in setOf("COVER", "POSTER", "ICON")
    } }

    fun preferredPicture(id: String?): JSONObject? {
        if (id != null) return pictures.firstOrNull { it.text("id") == id }
        return pictures.firstOrNull { entry.researchScanText(it) != null } ?: pictures.firstOrNull()
    }

    // Background consent covers excerpts from the original only, never user changes or a second provider.
    fun importExcerpts(): List<String> = entry.content.asSequence().mapNotNull { asset ->
        if (asset.has("recoveryRenderedVariantId")) return@mapNotNull null
        entry.activeMediaOcr(asset)?.takeUnless { it.has("region") || it.has("cloudJobId") }
            ?.text("text")?.takeIf { it.isNotBlank() && !railTicketFields(it) &&
                detectMaterialAiSubject(it, false) !in setOf(MaterialAiSubject.Medicine, MaterialAiSubject.Document) }
    }.take(2).toList()
}

internal fun LibraryEntry.exactAiImage(id: String, digest: String): JSONObject? =
    visualAttachments.singleOrNull {
        id.isNotBlank() && digest.isNotBlank() && it.text("id") == id && it.text("sha256") == digest &&
            it.text("mimeType").startsWith("image/")
    }

internal data class OcrOperation(val kind: AiJobKind, val task: AiCenterTask, val destination: String,
    val parameter: String, val sources: List<List<String>>, val resume: String)

internal fun AiJobInput.ocrOperation(): OcrOperation? {
    if (kind == AiJobKind.Cloud) {
        if (task != AiCenterTask.Text || references.singleOrNull()?.text("kind") != "Изображение") return null
    } else if (kind != AiJobKind.PhotoOcr && kind != AiJobKind.CarouselOcr) return null
    if (references.isEmpty()) return null
    val sources = references.map { ref ->
        listOf("materialId", "attachmentId", "sha256").map { ref.text(it).ifBlank { return null } } +
            listOf(ref.text("kind"), ref.text("inputHash"), ref.optInt("mediaPosition", -1).toString())
    }
    return OcrOperation(kind, task, destination, parameter, sources, resumeData)
}

internal fun JSONObject.restoredRecognition(source: AiCenterSource): AiCenterResult {
    val scan = MediaOcrResult(mediaOcrText(), text("model"), text("engine"),
        grid = ocrGrid()?.takeUnless { has("editedText") })
    return photoOcrResult(AiCenterTask.Text, source, scan)
}

internal fun cloudTranscription(response: String): String {
    val raw = response.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
    val parsed = runCatching { JSONObject(raw) }.getOrNull()
    val text = parsed?.opt("text") as? String
    require(text != null && parsed.length() == 1 && text.length <= 100_000 && '\u0000' !in text) {
        "Не удалось проверить ответ распознавания. Попробуйте распознать на устройстве."
    }
    return text.trim().takeUnless { it.replace("[неразборчиво]", "", ignoreCase = true).isBlank() }.orEmpty()
}

/** Only the dedicated transcription operation may publish OCR. A summary or a chat response never can. */
internal fun LibraryStore.commitCloudScan(job: String, input: AiJobInput, result: AiCenterResult, model: String): String {
    val ref = input.references.single()
    val source = result.sources.single()
    check(result.task == AiCenterTask.Text && source.kind == "Изображение" && source.id == ref.text("materialId") &&
        source.attachmentId == ref.text("attachmentId") && source.sha256 == ref.text("sha256"))
    val asset = checkNotNull(find(source.id)?.exactAiImage(source.attachmentId, source.sha256)) {
        "Изображение изменилось или недоступно"
    }
    check(result.text.isNotBlank())
    saveMediaOcr(source.id, asset, result.text, model = model, engine = result.engine, cloudJobId = job)
    return source.id
}

/** Old journal rows are user-reviewed evidence only. Never overwrite an active scan. */
internal fun AiJobRecord.recoverableScan(entry: LibraryEntry?): JSONObject? {
    if (entry == null || state != AiJobState.Done || input.task != AiCenterTask.Text || input.kind != AiJobKind.Cloud ||
        result == null || result.task != AiCenterTask.Text || result.text.isBlank() || result.text == "Текст не найден") return null
    val ref = input.references.singleOrNull() ?: return null
    val source = result.sources.singleOrNull() ?: return null
    if (source.kind != "Изображение" || ref.text("kind") != source.kind ||
        source.id != entry.id || ref.text("materialId") != source.id ||
        ref.text("attachmentId") != source.attachmentId || ref.text("sha256") != source.sha256) return null
    return entry.exactAiImage(source.attachmentId, source.sha256)?.takeIf { entry.activeMediaOcr(it) == null }
}

internal suspend fun LibraryStore.confirmJournalScan(job: AiJobRecord) = withContext(Dispatchers.IO) {
    val output = checkNotNull(job.result)
    val id = output.sources.single().id
    val asset = checkNotNull(job.recoverableScan(find(id)))
    val file = checkNotNull(localFile(asset))
    check(file.length() > 0 && hash(file) == asset.text("sha256"))
    synchronized(this@confirmJournalScan) {
        checkNotNull(job.recoverableScan(find(id)))
        commitCloudScan(job.id, job.input, output, job.executionInfo?.model.orEmpty())
    }
}
