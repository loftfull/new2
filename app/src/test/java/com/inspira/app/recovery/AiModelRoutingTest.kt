package com.inspira.app.recovery

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AiModelRoutingTest {
    private val now = 1770000000000L
    private val config = RecoveryAiConfig(RecoveryAiProvider.OpenRouter, "openrouter/free")
    private val first = OpenRouterModel("a/small:free", "Small", 8192, true)
    private val second = OpenRouterModel("b/large:free", "Large", 32768, true)
    private val cache = OpenRouterCatalog(listOf(second, first), now)
    private val payload = aiConnectionProbe(config)

    @Test fun `automatically selects smallest eligible context and freezes distinct reserve`() {
        val route = planAiModelRoute(config, "rev", true, cache, now, payload)
        assertEquals(first.id, route.primary.model)
        assertEquals(second.id, route.reserve?.model)
        val longer = payload.put("example", "я".repeat(5000))
        val longRoute = planAiModelRoute(config, "rev", true, cache, now, longer)
        assertEquals(second.id, longRoute.primary.model)
        assertNull(longRoute.reserve)
    }

    @Test fun `manual mode and other providers keep their exact model including vision`() {
        val direct = planAiModelRoute(config, "rev", false, null, now, payload)
        assertEquals(config, direct.primary)
        assertFalse(direct.automatic)
        val vision = RecoveryAiConfig(RecoveryAiProvider.OpenAi, RecoveryAiProvider.OpenAi.model)
        assertEquals(vision, planAiModelRoute(vision, "rev", true, null, now, null).primary)
        assertEquals(config, planAiModelRoute(config, "rev", true, null, now, null).primary)
    }

    @Test fun `stale or incompatible catalog never falls back to manual`() {
        listOf(null, cache.copy(updatedAt = now - 86_400_000), cache.copy(models = listOf(
            first.copy(supportsOutputLimit = false), second.copy(contextLength = null),
            first.copy(id = "a/small"),
        ))).forEach { listing ->
            assertThrows(RecoveryAiServiceException::class.java) {
                planAiModelRoute(config, "rev", true, listing, now, payload)
            }
        }
    }

    @Test fun `not found retries the approved reserve with zero price caps and no gateway retries`() = runBlocking {
        val route = planAiModelRoute(config, "rev", true, cache, now, payload)
        val tried = mutableListOf<String>()
        var guards = 0
        val result = executeAiModelRoute(route, { guards++ }, ::aiConnectionProbe) { model, body ->
            tried += model.model
            assertEquals(model.model, body.getString("model"))
            val provider = body.getJSONObject("provider")
            assertFalse(provider.getBoolean("allow_fallbacks"))
            assertTrue(provider.getBoolean("require_parameters"))
            val prices = provider.getJSONObject("max_price")
            listOf("prompt", "completion", "request").forEach { assertEquals(0, prices.getInt(it)) }
            assertFalse(body.has("models"))
            if (tried.size == 1) throw RecoveryAiServiceException("missing", 404)
            "OK"
        }
        assertEquals(listOf(first.id, second.id), tried)
        assertEquals(2, guards)
        assertEquals(second.id, result.requestedModel)
        assertEquals("OK", result.text)
    }

    @Test fun `ambiguous errors and cancellation never resend and reserve is rechecked`() = runBlocking {
        val route = planAiModelRoute(config, "rev", true, cache, now, payload)
        val failures = listOf(CancellationException(), java.net.SocketTimeoutException(),
            *listOf(400, 401, 402, 403, 500, 502, 503).map { RecoveryAiServiceException("stop", it) }.toTypedArray(),
            RecoveryAiServiceException("malformed"))
        for (failure in failures) {
            var calls = 0
            val raised = runCatching {
                executeAiModelRoute(route, {}, ::aiConnectionProbe) { _, _ -> calls++; throw failure }
            }.exceptionOrNull()
            assertSame(failure, raised)
            assertEquals(1, calls)
        }
        var calls = 0
        val raised = runCatching {
            executeAiModelRoute(route, { check(calls == 0) { "changed connection" } }, ::aiConnectionProbe) { _, _ ->
                calls++
                throw RecoveryAiServiceException("missing", 404)
            }
        }.exceptionOrNull()
        assertEquals("changed connection", raised?.message)
        assertEquals(1, calls)
    }

    @Test fun `free reserve honors bounded retry hints for throttled or unavailable model`() = runBlocking {
        val route = planAiModelRoute(config, "rev", true, cache, now, payload)
        for (status in listOf(429, 503)) {
            val tries = mutableListOf<String>()
            val waits = mutableListOf<Long>()
            val reply = executeAiModelRoute(route, {}, ::aiConnectionProbe, pause = { waits += it }) { target, _ ->
                tries += target.model
                if (tries.size == 1) throw RecoveryAiServiceException("retry", status, 2400)
                "OK"
            }
            assertEquals(listOf(2400L), waits)
            assertEquals(listOf(first.id, second.id), tries)
            assertEquals(second.id, reply.requestedModel)
        }
        val late = RecoveryAiServiceException("retry later", 429, 30_000)
        var calls = 0
        val result = runCatching {
            executeAiModelRoute(route, {}, ::aiConnectionProbe, pause = { error("No short retry") }) { _, _ ->
                calls++
                throw late
            }
        }
        assertSame(late, result.exceptionOrNull())
        assertEquals(1, calls)
    }

    @Test fun `shared executor drops replies if the approved configuration has changed`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val settings = RecoveryAiSettings(app)
        val custom = RecoveryAiConfig(RecoveryAiProvider.Custom, "model", "https://example.org/v1/chat/completions")
        settings.save(custom, "", false)
        val route = settings.prepareRoute(custom, aiConnectionProbe(custom))
        val executor = RecoveryAiOrchestrator(settings, RecoveryAiClient(app))
        var sends = 0
        val result = runCatching {
            executor.execute(route, ::aiConnectionProbe, send = { target, key, body ->
                sends++
                assertEquals(custom, target)
                assertEquals("", key)
                assertEquals(custom.model, body.getString("model"))
                settings.save(custom.copy(model = "another-model"), "", false)
                "OK"
            })
        }
        assertTrue(result.exceptionOrNull() is RecoveryAiServiceException)
        assertEquals(1, sends)
    }

    @Test fun `toggling auto invalidates pending routing consent without changing connection revision`() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val settings = RecoveryAiSettings(app)
        settings.save(config, "", false)
        val revision = settings.connectionRevision()
        OpenRouterCatalogCache(app).save(cache.copy(updatedAt = System.currentTimeMillis()))
        val pending = settings.prepareRoute(config, payload)
        assertFalse(pending.automatic)
        settings.save(config, "", false, autoText = true)
        assertEquals(revision, settings.connectionRevision())
        assertThrows(RecoveryAiServiceException::class.java) { settings.verifyRoute(pending) }
        val next = settings.prepareRoute(config, payload)
        assertTrue(next.automatic)
        settings.verifyRoute(next)
        settings.save(config, "", false, autoText = false)
        assertEquals(revision, settings.connectionRevision())
        assertThrows(RecoveryAiServiceException::class.java) { settings.verifyRoute(next) }
        assertThrows(RecoveryAiServiceException::class.java) { settings.verifyRoute(pending) }
    }

    @Test fun `auto route requires approved models to remain eligible in the latest catalog`() {
        val route = planAiModelRoute(config, "rev", true, cache, now, payload)
        assertTrue(route.matchesCatalog(cache, now))
        assertFalse(route.matchesCatalog(cache.copy(models = listOf(first)), now))
        assertFalse(route.matchesCatalog(cache, now + 86_400_000))
        assertFalse(route.matchesCatalog(cache.copy(models = listOf(first, second.copy(contextLength = 100))), now))
    }

    @Test fun `connection checks survive switching providers and reject results from old configurations`() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val settings = RecoveryAiSettings(app)
        settings.save(config, "", false)
        val route = AiModelRoute(config, settings.connectionRevision())
        assertNull(settings.lastCheck(config.provider))
        settings.recordCheck(route, AiConnectionCheckStatus.forFailure(429))
        val limited = requireNotNull(RecoveryAiSettings(app).lastCheck(config.provider))
        assertEquals(AiConnectionCheckStatus.Limited, limited.status)
        assertTrue(limited.checkedAt > 0)
        settings.save(RecoveryAiConfig(), "", false)
        assertEquals(limited, settings.lastCheck(config.provider))
        assertThrows(RecoveryAiServiceException::class.java) {
            settings.recordCheck(route, AiConnectionCheckStatus.Verified)
        }
        settings.save(config, "", false)
        assertEquals(limited, settings.lastCheck(config.provider))
        settings.save(config.copy(model = first.id), "", false)
        assertNull(settings.lastCheck(config.provider))
        assertEquals(AiConnectionCheckStatus.Authorization, AiConnectionCheckStatus.forFailure(401))
        assertEquals(AiConnectionCheckStatus.Unavailable, AiConnectionCheckStatus.forFailure(503))
    }
}
