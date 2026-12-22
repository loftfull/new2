package com.inspira.app.recovery

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit

internal const val ImportAiStateKey = "recoveryImportAi"
private const val BackgroundAiKey = "recoveryBackgroundImportAi"

internal data class ImportAiApproval(
    val config: RecoveryAiConfig,
    val connectionRevision: String,
    val topics: List<String>,
    val collections: List<Pair<String, String>>,
    val tags: List<String>,
    val id: String = UUID.randomUUID().toString(),
    val revision: Long = 0L,
    val includeMediaText: Boolean = false,
) {
    fun encode() = JSONObject().put("id", id).put("revision", revision).put("provider", config.provider.name).put("model", config.model)
        .put("endpoint", config.customUrl).put("connectionRevision", connectionRevision)
        .put("topics", JSONArray(topics)).put("tags", JSONArray(tags)).put("includeMediaText", includeMediaText)
        .put("collections", JSONArray(collections.map { (key, name) -> JSONArray(listOf(key, name)) }))

    companion object {
        fun decode(value: JSONObject): ImportAiApproval = ImportAiApproval(
            RecoveryAiConfig(RecoveryAiProvider.valueOf(value.getString("provider")), value.getString("model"), value.text("endpoint")),
            value.text("connectionRevision"), value.getJSONArray("topics").strings(),
            value.getJSONArray("collections").let { items ->
                (0 until items.length()).map { items.getJSONArray(it).let { item -> item.getString(0) to item.getString(1) } }
            }, value.getJSONArray("tags").strings(), value.getString("id"), value.optLong("revision"),
            value.optBoolean("includeMediaText"),
        )
    }
}

internal fun JSONObject.storeBackgroundAi(approval: ImportAiApproval) {
    put(BackgroundAiKey, approval.copy(revision = optLong("recoveryImportRevision")).encode())
    put(ImportAiStateKey, ImportAiState.QUEUED.name)
}

internal fun stripImportAiApproval(record: JSONObject) {
    // Suggestions may reference destination IDs from a different library after ZIP restore.
    record.optJSONObject("recoveryImportAiSuggestion")?.put("collections", JSONArray())
    if (record.remove(BackgroundAiKey) != null ||
        record.text(ImportAiStateKey) in setOf(ImportAiState.QUEUED.name, ImportAiState.ANALYZING.name)) {
        record.remove(ImportAiStateKey)
    }
}

internal fun revokeImportAiApproval(record: JSONObject) {
    if (record.remove(BackgroundAiKey) != null) record.put(ImportAiStateKey, ImportAiState.FAILED.name)
}

internal val LibraryEntry.importAiApproval: ImportAiApproval?
    get() = json.optJSONObject(BackgroundAiKey)?.let { runCatching { ImportAiApproval.decode(it) }.getOrNull() }

internal val LibraryEntry.importAiState: ImportAiState?
    get() = ImportAiState.entries.firstOrNull { it.name == json.text(ImportAiStateKey) }

internal fun LibraryEntry.importAiExcerpt(includeMediaText: Boolean = false): String {
    val document = web
    val title = document?.text("title").orEmpty().takeUnless { it in setOf("Instagram", "YouTube") }.orEmpty()
    val publicDescription = document?.text("description").orEmpty()
        .ifBlank { json.optJSONObject("publication")?.text("caption").orEmpty() }
    val mediaText = if (includeMediaText) {
        MaterialIntelligence(this).importExcerpts().map { it.take(230) } +
            (boundTopicSpeech() + listOfNotNull(availableVideoTranscript(null)?.evidenceExcerpt()))
                .filterNot(::sensitiveMediaExcerpt).take(2).map { it.take(230) }
    } else emptyList()
    return (listOf(title.take(140), publicDescription.take(800), document?.text("readableText").orEmpty().take(500)) + mediaText)
        .filter(String::isNotBlank).distinct().joinToString("\n")
        .replace(Regex("""https?://\S+""", RegexOption.IGNORE_CASE), "")
        .trim().take(2_400)
}

internal fun LibraryStore.claimBackgroundAi(id: String, approval: String): LibraryEntry? = synchronized(this) {
    val entry = find(id)?.takeIf { candidate ->
        val consent = candidate.importAiApproval
        candidate.importAiState == ImportAiState.QUEUED && consent?.id == approval &&
            consent.revision == candidate.importRevision && candidate.state != "CANCELLED"
    } ?: return@synchronized null
    edit(id) { it.put(ImportAiStateKey, ImportAiState.ANALYZING.name) }
    entry
}

internal fun LibraryStore.finishBackgroundAi(id: String, approval: String, state: ImportAiState,
    result: ImportSuggestion? = null) = synchronized(this) {
    val entry = find(id)?.takeIf {
        val consent = it.importAiApproval
        consent?.id == approval && consent.revision == it.importRevision &&
            it.importAiState in setOf(ImportAiState.QUEUED, ImportAiState.ANALYZING)
    } ?: return@synchronized
    edit(id) { record ->
        if (result != null) {
            record.put("recoveryImportAiSuggestion", JSONObject().put("title", result.title).put("topic", result.topic)
                .put("collections", JSONArray(result.collections)).put("tags", JSONArray(result.tags))
                .put("destination", result.destination?.name))
            record.put("recoveryImportAiSuggestedTopic", result.topic)
            record.put("recoveryImportAiSuggestedTagCount", result.tags.size)
            record.put("recoveryImportAiModel", entry.importAiApproval?.config?.model)
        }
        record.put(ImportAiStateKey, state.name)
        record.remove(BackgroundAiKey)
    }
}

internal val LibraryEntry.backgroundAiSuggestion: ImportSuggestion?
    get() = json.optJSONObject("recoveryImportAiSuggestion")?.let { result ->
        ImportSuggestion(result.text("title").takeIf(String::isNotBlank), result.text("topic").takeIf(String::isNotBlank),
            result.optJSONArray("collections")?.strings().orEmpty().toSet(), result.optJSONArray("tags")?.strings().orEmpty(),
            CaptureDestination.entries.firstOrNull { it.name == result.text("destination") })
    }

internal fun LibraryStore.acceptBackgroundAi(
    id: String,
    shown: ImportSuggestion,
    chosenCollections: Set<String>,
    chosenTags: List<String> = emptyList(),
) {
    val selectedKeys = chosenTags.mapTo(hashSetOf(), ::tagKey)
    val confirmed = shown.tags.filter { tagKey(it) in selectedKeys && isImportSemanticTag(it) }
    applyPendingImportOrganization(id, shown, chosenCollections.intersect(shown.collections)) { entry, record ->
        if (!entry.hasReaderBodyOverride) {
            if (shown.title != null && record.text("recoveryTitleOrigin") in setOf("fallback", "")) {
                record.put("title", shown.title).put("recoveryTitleOrigin", "import-ai")
            }
            if (shown.topic != null && !record.optBoolean("recoveryTopicEdited") && !entry.savedInNotes && !entry.collectionOnly &&
                record.text("topic") in setOf("", "Без темы") && shown.topic in instagramTopics()) {
                record.put("topic", shown.topic).put("recoveryTopicEdited", true)
            }
        }
        if (confirmed.isNotEmpty()) record.put("tags", JSONArray(cleanTags(entry.manualTags + confirmed)))
        record.remove("recoveryImportAiSuggestion")
    }
}

internal fun scheduleBackgroundImportAi(context: Context, projectId: String, entry: LibraryEntry) {
    val approval = entry.importAiApproval ?: return
    val work = OneTimeWorkRequestBuilder<ImportBackgroundAiWorker>()
        .setInputData(workDataOf("project" to projectId, "material" to entry.id, "approval" to approval.id))
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        .setBackoffCriteria(BackoffPolicy.LINEAR, 30L, TimeUnit.SECONDS).build()
    WorkManager.getInstance(context).enqueueUniqueWork(backgroundAiWorkName(projectId, entry.id, approval.id), ExistingWorkPolicy.KEEP, work)
}

private fun backgroundAiWorkName(projectId: String, id: String, approval: String) =
    "import-ai-$projectId-$id-$approval"

internal fun cancelBackgroundImportAi(context: Context, projectId: String, entry: LibraryEntry) {
    entry.importAiApproval?.let { approval ->
        runCatching { WorkManager.getInstance(context).cancelUniqueWork(backgroundAiWorkName(projectId, entry.id, approval.id)) }
    }
}

internal fun LibraryStore.cancelMaterialImportAi(context: Context, id: String) = synchronized(this) {
    val entry = find(id)?.takeIf { it.importAiApproval != null } ?: return@synchronized
    edit(id, ::revokeImportAiApproval)
    cancelBackgroundImportAi(context, projectId, entry)
}

internal fun restoreBackgroundImportAi(context: Context, store: LibraryStore) {
    store.backgroundAiCandidates().forEach {
        runCatching { scheduleBackgroundImportAi(context, store.projectId, it) }
    }
}

class ImportBackgroundAiWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val project = inputData.getString("project").orEmpty()
        val id = inputData.getString("material") ?: return@withContext Result.failure()
        val approvalId = inputData.getString("approval") ?: return@withContext Result.failure()
        if (!validLibraryProjectId(project)) return@withContext Result.failure()
        val store = LibraryStore.get(applicationContext, project)
        val entry = store.find(id) ?: return@withContext Result.success()
        val approval = entry.importAiApproval?.takeIf { it.id == approvalId } ?: return@withContext Result.success()
        if (entry.importAiState == ImportAiState.ANALYZING) {
            // The previous process may already have delivered the request to the provider.
            store.finishBackgroundAi(id, approvalId, ImportAiState.FAILED)
            return@withContext Result.failure()
        }
        if (entry.needsImport && runAttemptCount < 12) return@withContext Result.retry()
        if (entry.needsImport || entry.state == "CANCELLED") {
            store.finishBackgroundAi(id, approvalId, ImportAiState.UNAVAILABLE)
            return@withContext Result.success()
        }
        val settings = RecoveryAiSettings(applicationContext)
        val config = approval.config
        if (config.error != null || settings.connectionRevision() != approval.connectionRevision) {
            store.finishBackgroundAi(id, approvalId, ImportAiState.UNAVAILABLE)
            return@withContext Result.success()
        }
        try {
            val reference = aiCenterSource(entry, "Публикация", "")
            val request = AiJobInput(AiCenterTask.Summary, AiJobKind.Import, listOf(reference.reference()),
                destination = config.provider.label, resumeData = approvalId)
            store.aiJobs.execute(request) {
                val claimed = checkNotNull(store.claimBackgroundAi(id, approvalId)) { "Разрешение на анализ отозвано" }
                val source = claimed.importAiExcerpt(approval.includeMediaText)
                if (source.length < 16 || !settings.hasCredential(config) && config.provider != RecoveryAiProvider.Custom) {
                    store.finishBackgroundAi(id, approvalId, ImportAiState.UNAVAILABLE)
                    AiJobOutcome(AiCenterResult(AiCenterTask.Summary, "", emptyList(), ""), partial = true)
                } else {
                    val destinations = approval.collections.map { (key, name) -> LibraryCollection(key, name, 0) }
                    val route = AiModelRoute(config, approval.connectionRevision)
                    val response = RecoveryAiOrchestrator(settings, RecoveryAiClient(applicationContext)).execute(route, { target ->
                        importAiPayload(target, source, approval.topics, destinations, approval.tags)
                    }, verifyOwner = {
                        val live = store.find(id)
                        check(live != null && live.importAiApproval == approval && live.importRevision == approval.revision &&
                            live.importAiState == ImportAiState.ANALYZING && live.state != "CANCELLED" &&
                            live.importAiExcerpt(approval.includeMediaText) == source) { "Источник изменён или разрешение отозвано" }
                    })
                    val parsed = parseImportSuggestion(response.text, approval.topics, destinations)
                    val result = parsed.copy(title = parsed.title?.let { title ->
                        importPreviewTitle(title, "", source, "").takeIf(String::isNotBlank)
                    })
                    store.finishBackgroundAi(id, approvalId,
                        if (result.topic != null) ImportAiState.COMPLETED else ImportAiState.REVIEW_REQUIRED, result)
                    AiJobOutcome(AiCenterResult(AiCenterTask.Summary, "", emptyList(), ""),
                        partial = result.topic == null, executionInfo = route.jobExecutionInfo(response))
                }
            }
            Result.success()
        } catch (cancelled: CancellationException) {
            withContext(kotlinx.coroutines.NonCancellable) {
                if (store.find(id)?.importAiState == ImportAiState.ANALYZING) {
                    store.finishBackgroundAi(id, approvalId, ImportAiState.FAILED)
                }
            }
            throw cancelled
        } catch (_: Exception) {
            store.finishBackgroundAi(id, approvalId, ImportAiState.FAILED)
            Result.failure()
        }
    }
}

internal fun importAiResultLabel(entry: LibraryEntry): String? = when (entry.importAiState) {
    ImportAiState.QUEUED -> "AI ожидает данные публикации"
    ImportAiState.ANALYZING -> "AI анализирует доступный текст"
    ImportAiState.COMPLETED -> {
        val topic = entry.json.text("recoveryImportAiSuggestedTopic")
        val tags = entry.json.optInt("recoveryImportAiSuggestedTagCount")
        if (topic.isBlank()) "AI-анализ завершён" else "AI предложил тему «$topic» · Теги: $tags"
    }
    ImportAiState.REVIEW_REQUIRED -> if ((entry.backgroundAiSuggestion?.tags?.size ?: 0) > 0) {
        "AI предложил теги · ${entry.backgroundAiSuggestion?.tags?.size}"
    } else entry.backgroundAiSuggestion?.destination?.let { "Направление · " + it.label }
        ?: "AI не смог уверенно определить тему"
    ImportAiState.UNAVAILABLE -> "Автоанализ при импорте недоступен"
    ImportAiState.FAILED -> "AI-анализ прерван. Можно открыть AI-центр и запустить новый анализ."
    ImportAiState.MANUALLY_CORRECTED -> "Параметры заданы вручную"
    else -> null
}
