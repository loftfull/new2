package com.inspira.app.recovery

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlinx.coroutines.runBlocking

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OpenRouterModelCatalogTest {
    @Test fun privateModeBlocksPublicCatalogRefreshAndDiscardsInFlightResults() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val settings = RecoveryAiSettings(app)
        val cache = OpenRouterCatalogCache(app)
        val stale = OpenRouterCatalog(emptyList(), 1L)
        cache.save(stale)
        val config = RecoveryAiConfig(RecoveryAiProvider.OpenRouter)
        val privateRules = AiExecutionRules(mode = AiExecutionMode.Private)
        val revoked = runCatching { cache.refresh(true) {
            settings.save(config, "", false, executionRules = privateRules)
            stale.copy(updatedAt = 2L)
        } }
        assertTrue(revoked.exceptionOrNull() is RecoveryAiServiceException)
        for (force in listOf(true, false)) {
            val result = runCatching { cache.refresh(force) { error("Network must not be reached") } }
            assertTrue(result.exceptionOrNull() is RecoveryAiServiceException)
        }
        assertEquals(stale, cache.read())
    }

    @Test fun scheduledRefreshUsesFreshCacheAndFailuresPreservePreviousCatalog() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val cache = OpenRouterCatalogCache(app)
        val old = OpenRouterCatalog(listOf(OpenRouterModel("acme/first:free", "First", 4096)), System.currentTimeMillis())
        cache.save(old)
        assertEquals(old, cache.refresh(force = false) { error("Fresh cache should avoid the network") })
        val failure = runCatching { cache.refresh(force = true) { error("Offline") } }.exceptionOrNull()
        assertEquals("Offline", failure?.message)
        assertEquals(old, cache.read())
        val fresh = OpenRouterCatalog(emptyList(), old.updatedAt + 1)
        assertEquals(fresh, cache.refresh(force = true) { fresh })
        assertEquals(fresh, cache.read())
        assertTrue(old.isFresh(old.updatedAt))
        assertFalse(old.isFresh(old.updatedAt + 86_400_000))
        assertFalse(old.isFresh(old.updatedAt - 1))
    }

    @Test fun onlyCompatibleZeroPriceFreeModelsAreListed() {
        fun model(id: String) = JSONObject().put("id", id).put("name", "Model").put("context_length", 2048)
            .put("pricing", JSONObject().put("prompt", "0").put("completion", "0.00"))
            .put("architecture", JSONObject().put("input_modalities", JSONArray().put("text"))
                .put("output_modalities", JSONArray().put("text")))
        val data = JSONArray()
            .put(model("acme/model:free").put("supported_parameters", JSONArray().put("max_tokens")))
            .put(model("acme/model:free"))
            .put(model("~acme/fallback:free"))
            .put(model("acme/regular-model"))
            .put(model("acme/paid:free").apply { getJSONObject("pricing").put("completion", "0.00001") })
            .put(model("acme/unknown:free").apply { getJSONObject("pricing").remove("prompt") })
            .put(model("acme/fee:free").apply { getJSONObject("pricing").put("request", "0.00001") })
            .put(model("acme/image:free").apply { getJSONObject("architecture").put("input_modalities", JSONArray().put("image")) })
            .put(model("acme/bad model:free"))
        val result = parseOpenRouterFreeModels(JSONObject().put("data", data))
        assertEquals(listOf("acme/model:free", "~acme/fallback:free"), result.map(OpenRouterModel::id))
        assertTrue(result.all { it.name == "Model" && it.contextLength == 2048 })
        assertEquals(listOf(true, false), result.map(OpenRouterModel::supportsOutputLimit))
    }

    @Test fun cachedListIsIndependentOfTheActiveModelAndEmptyCatalogClearsOldEntries() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val settings = RecoveryAiSettings(app)
        val before = settings.config()
        val initial = OpenRouterCatalog(listOf(OpenRouterModel("acme/model:free", "Model", null, supportsOutputLimit = true)), 100L)
        val cache = OpenRouterCatalogCache(app)
        cache.save(initial)
        assertEquals(initial, OpenRouterCatalogCache(app).read())
        val empty = parseOpenRouterFreeModels(JSONObject().put("data", JSONArray()))
        cache.save(OpenRouterCatalog(empty, 200L))
        assertEquals(listOf("openrouter/free"), cache.read()?.modelIds)
        assertEquals(before, settings.config())
        assertThrows(IllegalStateException::class.java) { parseOpenRouterFreeModels(JSONObject()) }
    }
}
