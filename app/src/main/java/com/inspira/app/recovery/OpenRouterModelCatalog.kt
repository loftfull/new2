package com.inspira.app.recovery

import android.content.Context
import android.content.SharedPreferences
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.await
import java.math.BigDecimal
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal data class OpenRouterModel(
    val id: String, val name: String, val contextLength: Int?, val supportsOutputLimit: Boolean = false,
    val supportsImages: Boolean = false,
    val maxCompletionTokens: Int? = null,
    val structuredOutput: Boolean? = null,
)

internal data class OpenRouterCatalog(val models: List<OpenRouterModel>, val updatedAt: Long) {
    val modelIds: List<String> get() = listOf(RecoveryAiProvider.OpenRouter.model) + models.map(OpenRouterModel::id)
    fun isFresh(now: Long): Boolean = updatedAt > 0 && updatedAt <= now && now - updatedAt < CatalogRefreshIntervalMs
}

private const val CatalogRefreshIntervalMs = 24L * 60 * 60 * 1000
private const val CatalogWorkName = "openrouter-public-model-catalog"
private val catalogRefreshLock = Mutex()

internal fun parseOpenRouterFreeModels(response: JSONObject): List<OpenRouterModel> {
    val entries = response.optJSONArray("data") ?: error("Каталог моделей недоступен")
    val models = entries.objects().mapNotNull { item ->
        val id = item.optString("id")
        if (item.withdrawnModel() || !id.endsWith(":free") || RecoveryAiConfig(RecoveryAiProvider.OpenRouter, id).error != null) return@mapNotNull null
        val price = item.optJSONObject("pricing") ?: return@mapNotNull null
        if (!price.has("prompt") || !price.has("completion") ||
            price.keys().asSequence().any { price.optString(it).toBigDecimalOrNull()?.compareTo(BigDecimal.ZERO) != 0 }) {
            return@mapNotNull null
        }
        val architecture = item.optJSONObject("architecture") ?: return@mapNotNull null
        if (!architecture.hasTextModality("input_modalities") || !architecture.hasTextModality("output_modalities")) {
            return@mapNotNull null
        }
        OpenRouterModel(id, item.optString("name").trim().take(100).ifBlank { id },
            listOfNotNull(item.positiveLimit("context_length"),
                item.optJSONObject("top_provider")?.positiveLimit("context_length")).minOrNull(), item.hasOption("supported_parameters", "max_tokens"),
            architecture.hasOption("input_modalities", "image"),
            item.optJSONObject("top_provider")?.positiveLimit("max_completion_tokens"),
            item.optJSONArray("supported_parameters")?.let { item.hasOption("supported_parameters", "structured_outputs") })
    }
    return models.distinctBy(OpenRouterModel::id).sortedBy(OpenRouterModel::id).take(100)
}

private fun JSONObject.hasTextModality(key: String): Boolean = hasOption(key, "text")

private fun JSONObject.hasOption(key: String, value: String): Boolean {
    val options = optJSONArray(key) ?: return false
    return (0 until options.length()).any { options.optString(it) == value }
}

internal class OpenRouterCatalogCache(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("openrouter_public_catalog", Context.MODE_PRIVATE)
    @Volatile private var lastParsed: Pair<String, OpenRouterCatalog>? = null

    fun automatic(): Boolean = prefs.getBoolean("automatic", false)

    fun observe(onChange: () -> Unit): AutoCloseable {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "catalog" || key == "automatic") onChange()
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        return AutoCloseable { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    suspend fun setAutomatic(enabled: Boolean) = withContext(Dispatchers.IO + NonCancellable) {
        val manager = WorkManager.getInstance(app)
        val before = automatic()
        check(prefs.edit().putBoolean("automatic", enabled).commit()) { "Не удалось сохранить расписание" }
        try {
            if (enabled) {
                manager.enqueueUniquePeriodicWork(CatalogWorkName, ExistingPeriodicWorkPolicy.KEEP,
                    PeriodicWorkRequestBuilder<OpenRouterCatalogWorker>(24, TimeUnit.HOURS)
                        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                        .build()).await()
            } else manager.cancelUniqueWork(CatalogWorkName).await()
        } catch (failure: Exception) {
            prefs.edit().putBoolean("automatic", before).apply()
            throw failure
        }
    }

    suspend fun refresh(force: Boolean, fetch: suspend () -> OpenRouterCatalog): OpenRouterCatalog =
        withContext(Dispatchers.IO) {
            catalogRefreshLock.withLock {
                val current = read()
                if (!force && current?.isFresh(System.currentTimeMillis()) == true) current
                else {
                    val settings = RecoveryAiSettings(app)
                    settings.rules().verifyCloud(RecoveryAiProvider.OpenRouter)
                    fetch().also {
                        settings.rules().verifyCloud(RecoveryAiProvider.OpenRouter)
                        save(it)
                    }
                }
            }
        }

    fun read(): OpenRouterCatalog? = runCatching {
        val raw = prefs.getString("catalog", null) ?: return null
        lastParsed?.let { if (it.first == raw) return it.second }
        val snapshot = JSONObject(raw)
        val models = snapshot.getJSONArray("models").objects().map {
            OpenRouterModel(it.getString("id"), it.getString("name"), it.optInt("context").takeIf { size -> size > 0 },
                it.optBoolean("supportsOutputLimit"), it.optBoolean("supportsImages"),
                it.positiveLimit("completionLimit"), it.opt("structuredOutput") as? Boolean)
        }
        OpenRouterCatalog(models, snapshot.getLong("updatedAt")).also { lastParsed = raw to it }
    }.getOrNull()

    fun save(catalog: OpenRouterCatalog) {
        val rows = JSONArray(catalog.models.map { model ->
            JSONObject().put("id", model.id).put("name", model.name).put("context", model.contextLength)
                .put("supportsOutputLimit", model.supportsOutputLimit).put("supportsImages", model.supportsImages)
                .put("completionLimit", model.maxCompletionTokens).put("structuredOutput", model.structuredOutput)
        })
        val snapshot = JSONObject().put("updatedAt", catalog.updatedAt).put("models", rows)
        check(prefs.edit().putString("catalog", snapshot.toString()).commit()) { "Не удалось сохранить каталог моделей" }
    }
}

class OpenRouterCatalogWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val cache = OpenRouterCatalogCache(applicationContext)
        if (!cache.automatic() || !RecoveryAiSettings(applicationContext).rules().allowsCloud) return Result.success()
        return try {
            cache.refresh(force = false) { RecoveryAiClient(applicationContext).openRouterFreeCatalog() }
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (runAttemptCount < 2) Result.retry() else Result.failure()
        }
    }
}
