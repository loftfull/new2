package com.inspira.app.recovery

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.await
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal data class ProviderModel(
    val id: String,
    val name: String,
    val contextWindow: Int? = null,
    val input: Set<String> = emptySet(),
    val output: Set<String> = emptySet(),
    val zeroPrice: Boolean = false,
    val structuredOutput: Boolean? = null,
    val streaming: Boolean? = null,
    val maxCompletionTokens: Int? = null,
)

internal data class ProviderModelSnapshot(val models: List<ProviderModel>, val updatedAt: Long) {
    fun isFresh(now: Long) = updatedAt in 1..now && now - updatedAt < 24 * 60 * 60 * 1000L
}

internal const val AccountModelLimit = 1000

// Only consume explicit provider metadata. Missing capability or cost is unknown.
internal fun JSONObject.withdrawnModel(): Boolean =
    opt("available") == false || opt("deprecated") == true ||
        listOf("status", "lifecycle_status").any {
            optString(it).lowercase() in setOf("deprecated", "retired", "disabled", "deleted", "unavailable", "offline")
        }

internal fun JSONObject.positiveLimit(key: String): Int? =
    opt(key)?.toString()?.toIntOrNull()?.takeIf { it > 0 }

private fun JSONObject.modalities(key: String): Set<String> =
    optJSONArray(key)?.strings().orEmpty().filter { it.length in 1..32 }.map { it.lowercase() }.toSet()

private fun JSONObject.modelDetails(id: String, name: String): ProviderModel {
    val architecture = optJSONObject("architecture") ?: this
    return ProviderModel(id, name, positiveLimit("context_length") ?: positiveLimit("context_window"),
        architecture.modalities("input_modalities"), architecture.modalities("output_modalities"),
        structuredOutput = opt("supports_structured_outputs") as? Boolean,
        streaming = opt("supports_streaming") as? Boolean,
        maxCompletionTokens = positiveLimit("max_completion_tokens"))
}

private fun ProviderModel.snapshotJson() = JSONObject().put("id", id).put("name", name)
    .put("context_length", contextWindow).put("input_modalities", JSONArray(input.toList()))
    .put("output_modalities", JSONArray(output.toList())).put("supports_structured_outputs", structuredOutput)
    .put("supports_streaming", streaming).put("max_completion_tokens", maxCompletionTokens)

internal fun parseAccountModels(response: JSONObject): List<ProviderModel> {
    val rows = response.optJSONArray("data") ?: throw RecoveryAiServiceException("Сервис не вернул список моделей.")
    return rows.objects().mapNotNull { item ->
        val id = item.opt("id") as? String ?: return@mapNotNull null
        if (!validRecoveryAiModelId(id) || item.withdrawnModel()) return@mapNotNull null
        val displayName = (item.opt("name") as? String).orEmpty().trim().take(120).ifBlank { id }
        // Catalog membership does not establish generation access, modalities or price.
        item.modelDetails(id, displayName)
    }.distinctBy(ProviderModel::id).sortedBy(ProviderModel::id).take(AccountModelLimit)
}

private val modelCatalogLock = Mutex()

internal class ProviderModelCatalog(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("recovery_ai_provider_catalog", Context.MODE_PRIVATE)
    private val settings = RecoveryAiSettings(app)
    private data class Parsed(val raw: String, val revision: String, val snapshot: ProviderModelSnapshot)
    @Volatile private var lastParsed: Parsed? = null

    fun automatic() = prefs.getBoolean("automatic", false)

    suspend fun setAutomatic(enabled: Boolean) = withContext(Dispatchers.IO + NonCancellable) {
        val before = automatic()
        check(prefs.edit().putBoolean("automatic", enabled).commit())
        try {
            val manager = WorkManager.getInstance(app)
            if (enabled) {
                val request = PeriodicWorkRequestBuilder<ProviderCatalogWorker>(24, TimeUnit.HOURS)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
                manager.enqueueUniquePeriodicWork("recovery-ai-account-catalog", ExistingPeriodicWorkPolicy.KEEP, request).await()
            } else manager.cancelUniqueWork("recovery-ai-account-catalog").await()
        } catch (failure: Exception) {
            prefs.edit().putBoolean("automatic", before).apply()
            throw failure
        }
    }

    fun read(provider: RecoveryAiProvider): ProviderModelSnapshot? {
        val revision = settings.catalogRevision(provider)
        val raw = prefs.getString(provider.name, null) ?: return null
        lastParsed?.let { if (it.raw == raw && it.revision == revision) return it.snapshot }
        return runCatching {
            val snapshot = JSONObject(raw)
            if (snapshot.getString("revision") != revision) return null
            val items = snapshot.getJSONArray("models").objects().map {
                it.modelDetails(it.getString("id"), it.getString("name"))
            }
            ProviderModelSnapshot(items, snapshot.getLong("updatedAt")).also { lastParsed = Parsed(raw, revision, it) }
        }.getOrNull()
    }

    suspend fun refresh(
        provider: RecoveryAiProvider, force: Boolean,
        fetch: suspend (RecoveryAiConfig, String, () -> Unit) -> List<ProviderModel> =
            { config, key, verify -> RecoveryAiClient(app).accountModels(config, key, verify) },
    ): ProviderModelSnapshot = withContext(Dispatchers.IO) {
        require(provider != RecoveryAiProvider.OpenRouter)
        modelCatalogLock.withLock {
            if (!settings.rules().allowsCloud) throw RecoveryAiServiceException("Облачная обработка выключена.")
            val saved = read(provider)
            if (!force && saved?.isFresh(System.currentTimeMillis()) == true) return@withLock saved
            val revision = settings.catalogRevision(provider)
            val config = settings.config(provider)
            val credential = settings.credential(config)
            if (credential.isEmpty() && provider != RecoveryAiProvider.Custom) {
                throw RecoveryAiServiceException("Сначала сохраните ключ подключения.")
            }
            fun verify() {
                if (!settings.rules().allowsCloud || settings.catalogRevision(provider) != revision) {
                    throw RecoveryAiServiceException("Подключение изменилось. Повторите обновление.")
                }
            }
            val models = fetch(config, credential, ::verify)
            verify()
            val updatedAt = System.currentTimeMillis()
            val rows = JSONArray(models.map(ProviderModel::snapshotJson))
            val value = JSONObject().put("revision", revision).put("updatedAt", updatedAt).put("models", rows)
            check(prefs.edit().putString(provider.name, value.toString()).commit())
            ProviderModelSnapshot(models, updatedAt)
        }
    }
}

class ProviderCatalogWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val catalog = ProviderModelCatalog(applicationContext)
        val settings = RecoveryAiSettings(applicationContext)
        if (!catalog.automatic() || !settings.rules().allowsCloud) return Result.success()
        var temporaryFailure = false
        for (provider in RecoveryAiProvider.entries) {
            if (provider == RecoveryAiProvider.OpenRouter) continue
            if (!catalog.automatic() || !settings.rules().allowsCloud) break
            val config = settings.config(provider)
            if (config.endpoint == null || provider != RecoveryAiProvider.Custom && !settings.hasCredential(config)) continue
            try {
                catalog.refresh(provider, force = false)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: RecoveryAiServiceException) {
                if (failure.status == null || failure.status == 429 || failure.status in 500..599) temporaryFailure = true
            } catch (_: Exception) {
                // Unsupported metadata or inaccessible account leaves the existing snapshot intact.
            }
        }
        return if (temporaryFailure && runAttemptCount < 2) Result.retry() else Result.success()
    }
}
