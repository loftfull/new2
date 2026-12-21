package com.inspira.app.recovery

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.util.concurrent.TimeUnit

private val activeVideoPlayers = MutableStateFlow(0)
private val enrichmentSlot = Semaphore(1)

internal fun instagramPlaybackActivity(active: Boolean) {
    activeVideoPlayers.update { count -> (count + if (active) 1 else -1).coerceAtLeast(0) }
}

internal suspend fun waitForInstagramPlaybackIdle() {
    activeVideoPlayers.first { it == 0 }
}

internal fun scheduleInstagramEnrichment(context: Context, store: LibraryStore, id: String, revision: Long) {
    val entry = store.find(id) ?: return
    if (entry.importRevision != revision || entry.state !in setOf("READY", "PARTIAL") ||
        entry.content.isEmpty() || entry.json.optBoolean("recoveryTopicEdited") || entry.hasReaderBodyOverride ||
        store.instagramTopics().isEmpty()) return
    val job = OneTimeWorkRequestBuilder<InstagramEnrichmentWorker>()
        .setInputData(workDataOf("id" to id, "revision" to revision, "libraryProject" to store.projectId))
        .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
        .setBackoffCriteria(androidx.work.BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
        .build()
    try {
        WorkManager.getInstance(context).enqueueUniqueWork(
            "instagram-enrichment-${store.projectId}-$id-$revision", ExistingWorkPolicy.KEEP, job)
    } catch (error: IllegalStateException) {
        android.util.Log.w("InstagramEnrichment", "Optional analysis could not be scheduled", error)
    }
}

class InstagramEnrichmentWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val id = inputData.getString("id") ?: return@withContext Result.failure()
        val revision = inputData.getLong("revision", -1)
        val project = inputData.getString("libraryProject").orEmpty()
        if (!validLibraryProjectId(project)) return@withContext Result.failure()
        val store = LibraryStore.get(applicationContext, project)
        try {
            withTimeout(90_000L) { enrich(store, id, revision) }
            Result.success()
        } catch (_: TimeoutCancellationException) {
            Result.retry()
        }
    }

    private suspend fun enrich(store: LibraryStore, id: String, revision: Long) {
        enrichmentSlot.withPermit {
            waitForInstagramPlaybackIdle()
            val entry = store.find(id) ?: return@withPermit
            if (entry.importRevision != revision || entry.state !in setOf("READY", "PARTIAL") ||
                entry.json.optBoolean("recoveryTopicEdited") || entry.hasReaderBodyOverride) return@withPermit
            val files = entry.content.mapNotNull { asset ->
                store.localFile(asset)?.takeIf { it.isFile && it.length() > 0 }?.let { it to asset }
            }
            if (files.isEmpty()) return@withPermit
            val text = instagramLocalText(applicationContext, files)
            store.refineInstagramTopic(id, revision, listOf(entry.description, entry.sharedCaption), text,
                complete = entry.state == "READY",
                media = files.mapTo(hashSetOf()) { (_, asset) -> asset.text("id") to asset.text("sha256") })
            waitForInstagramPlaybackIdle()
            refineInstagramFromLocalSpeech(applicationContext, store, id, revision)
        }
    }
}
