package com.inspira.app.recovery

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

internal data class ImportFileDraft(
    val uris: List<String>,
    val ownedGrants: Set<String>,
    val name: String,
    val text: String,
    val topic: String?,
    val section: String?,
    val tags: List<String>,
    val collections: Set<String>,
    val edits: ImportEdits,
    val generalCollection: Boolean = false,
) {
    fun encode() = JSONObject().put("uris", JSONArray(uris)).put("grants", JSONArray(ownedGrants))
        .put("name", name).put("text", text).put("topic", topic).put("section", section)
        .put("tags", JSONArray(tags)).put("collections", JSONArray(collections))
        .put("placement", edits.capturePlacement.encode())
        .put("generalCollection", generalCollection)
        .put("edits", JSONObject().apply { edits.apply(this) })

    companion object {
        fun decode(value: JSONObject): ImportFileDraft {
            val edits = value.getJSONObject("edits")
            return ImportFileDraft(value.getJSONArray("uris").strings(), value.getJSONArray("grants").strings().toSet(),
                value.text("name"), value.text("text"), value.text("topic").takeIf(String::isNotBlank),
                value.text("section").takeIf(String::isNotBlank), value.getJSONArray("tags").strings(),
                value.getJSONArray("collections").strings().toSet(), ImportEdits(
                    title = edits.text("title"), note = edits.text("note"), tagsEdited = edits.optBoolean("recoveryTagsEdited"),
                    classification = ImportAiState.entries.firstOrNull { it.name == edits.text("recoveryImportAi") }
                        ?: ImportAiState.NOT_STARTED,
                    semanticTagsOnly = edits.optBoolean("recoveryImportSemanticTagsOnly"),
                    modelTitle = edits.text("recoveryTitleOrigin") == "import-ai",
                    titleEdited = edits.text("recoveryTitleOrigin") == "user",
                    knownTopics = edits.optJSONArray("recoveryImportTopicCatalog")?.strings()?.toSet(),
                    capturePlacement = CapturePlacement.decode(value.optJSONObject("placement")),
                ), value.optBoolean("generalCollection"))
        }
    }
}

internal enum class ImportFileState(val label: String) {
    QUEUED("В очереди"), COPYING("Сохраняются файлы"), READY("Сохранено"), FAILED("Не удалось сохранить"),
    DUPLICATE("Материал уже сохранён"), CANCELLED("Отменено"),
}

internal data class ImportFileJob(
    val id: String = UUID.randomUUID().toString(),
    val draft: ImportFileDraft,
    val state: ImportFileState = ImportFileState.QUEUED,
    val revision: Long = 0L,
    val materialId: String? = null,
    val error: String? = null,
    val copied: Int = 0,
    val createdAt: Long = 0L,
) {
    val pending get() = state == ImportFileState.QUEUED || state == ImportFileState.COPYING
}

private fun fileWorkName(projectId: String, id: String, revision: Long) =
    "local-import-${projectId.ifBlank { "home" }}-$id-$revision"

internal fun scheduleFileImport(context: Context, projectId: String, job: ImportFileJob) {
    val work = OneTimeWorkRequestBuilder<LocalImportWorker>()
        .setInputData(workDataOf("profile" to projectId, "id" to job.id, "revision" to job.revision))
        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30L, TimeUnit.SECONDS).build()
    WorkManager.getInstance(context).enqueueUniqueWork(fileWorkName(projectId, job.id, job.revision), ExistingWorkPolicy.KEEP, work)
}

internal fun cancelFileImport(context: Context, projectId: String, job: ImportFileJob) {
    WorkManager.getInstance(context).cancelUniqueWork(fileWorkName(projectId, job.id, job.revision))
}

private val fileGrantLock = Any()

internal fun queueFileImport(store: LibraryStore, draft: ImportFileDraft): ImportFileJob = synchronized(fileGrantLock) {
    store.putFileJob(draft)
}

internal fun releaseCompletedFileGrants(context: Context, store: LibraryStore, job: ImportFileJob) = synchronized(fileGrantLock) {
    // Failed jobs remain retryable, so their persistable read permissions are retained.
    if (job.state !in setOf(ImportFileState.READY, ImportFileState.DUPLICATE, ImportFileState.CANCELLED)) return@synchronized
    val stores = (LibraryProjectSettings(context).list().map { LibraryStore.get(context, it.id) } + store).distinct()
    for (raw in job.draft.ownedGrants) {
        // Transfer ownership to another queued use of the same document before releasing a grant.
        if (stores.any { it.takeOwnershipOfFileGrant(raw) }) continue
        runCatching {
            context.contentResolver.releasePersistableUriPermission(Uri.parse(raw), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
    store.forgetCompletedFileGrants(job.id, job.revision)
}

class LocalImportWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val profile = inputData.getString("profile").orEmpty()
        val id = inputData.getString("id") ?: return@withContext Result.failure()
        val revision = inputData.getLong("revision", -1)
        if (!validLibraryProjectId(profile) || revision < 0) return@withContext Result.failure()
        val store = LibraryStore.get(applicationContext, profile)
        val job = store.claimFileJob(id, revision) ?: return@withContext Result.success()
        val jobFolder = store.fileImportScratch(id, revision).apply { mkdirs() }
        try {
            val execution = coroutineContext
            val assets = readSharedAttachments(applicationContext, store, job.draft.uris.map(Uri::parse),
                stagingDirectory = jobFolder, checkActive = { execution.ensureActive() },
                fileCopied = { store.updateFileJobProgress(id, revision, it) })
            execution.ensureActive()
            val saved = store.finishFileJob(job.id, job.revision, assets)
            if (saved != null) releaseCompletedFileGrants(applicationContext, store, saved)
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (io: IOException) {
            if (runAttemptCount < 2 && store.requeueFileJob(id, revision)) Result.retry() else {
                store.failFileJob(id, revision, "Не удалось прочитать или записать файл")
                Result.failure()
            }
        } catch (_: SecurityException) {
            store.failFileJob(id, revision, "Android отозвал доступ. Выберите файлы заново.")
            Result.failure()
        } catch (invalid: IllegalArgumentException) {
            store.failFileJob(id, revision, invalid.message ?: "Файл повреждён или не поддерживается")
            Result.failure()
        } catch (_: Exception) {
            store.failFileJob(id, revision, "Сохранение файлов прервалось")
            Result.failure()
        } finally {
            if (store.getFileJob(id)?.let { it.revision != revision || !it.pending } == true) jobFolder.deleteRecursively()
        }
    }
}

internal fun recoverFileImports(context: Context, profiles: List<LibraryProject>) {
    for (profile in profiles) {
        val store = LibraryStore.get(context, profile.id)
        store.refreshFileJobs().forEach { job ->
            if (job.pending) runCatching { scheduleFileImport(context, profile.id, job) }
            else if (job.draft.ownedGrants.isNotEmpty()) releaseCompletedFileGrants(context, store, job)
        }
        restoreBackgroundImportAi(context, store)
    }
}
