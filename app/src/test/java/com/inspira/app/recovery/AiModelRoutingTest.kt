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

    @Test fun automaticRankingUsesMeasuredSignalsOnlyAfterEligibility() {
        fun select(quality: Map<String, Int>, latency: Map<String, Long>) =
            planAiModelRoute(config, "rev", true, cache, now, payload, benchmarkQuality = quality, observedLatency = latency)
        assertEquals(second.id, select(mapOf(first.id to 10, second.id to 90), mapOf(first.id to 100)).primary.model)
        assertEquals(second.id, select(emptyMap(), mapOf(first.id to 6500, second.id to 280)).primary.model)
        assertEquals(first.id, select(emptyMap(), emptyMap()).primary.model)
    }

    @Test fun automaticAliasCannotBePinnedAndRecognitionRoutesAreDistinct() {
        val settings = RecoveryAiSettings(ApplicationProvider.getApplicationContext<Context>())
        settings.save(config, "", false, pinned = true)
        assertFalse(settings.modelPinned(config.provider))
        val route = AiModelRoute(config, "first", primary = config.copy(model = first.id))
        assertNotEquals(route.ocrFingerprint(), route.copy(primary = config.copy(model = second.id)).ocrFingerprint())
        assertNotEquals(route.ocrFingerprint(), route.copy(revision = "second").ocrFingerprint())
        assertNotEquals(route.ocrFingerprint(), route.copy(enforceZeroPrice = true).ocrFingerprint())
    }

    @Test fun paidQuotaIsSharedPersistentAndCannotBeResetBySwitchingConnectionOrRollingBackClock() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val settings = RecoveryAiSettings(app)
        val paid = RecoveryAiConfig(RecoveryAiProvider.OpenAi)
        val day = java.time.LocalDate.of(2026, 5, 1)
        settings.save(paid, "", false)
        assertTrue(settings.routeBlocker(paid, false, false).orEmpty().contains("лимита"))
        assertThrows(RecoveryAiServiceException::class.java) { settings.prepareRoute(paid, aiConnectionProbe(paid)) }
        settings.save(paid, "", false, executionRules = AiExecutionRules(paidDaily = 1, paidMonthly = 2))
        repeat(2) { settings.checkBudget(paid.provider, today = day) }
        settings.checkBudget(paid.provider, true, day)
        val again = RecoveryAiSettings(app)
        assertThrows(RecoveryAiServiceException::class.java) { again.checkBudget(RecoveryAiProvider.DeepSeek, true, day) }
        assertThrows(RecoveryAiServiceException::class.java) { again.checkBudget(paid.provider, true, day.minusDays(1)) }
        again.checkBudget(RecoveryAiProvider.DeepSeek, true, day.plusDays(1))
        assertThrows(RecoveryAiServiceException::class.java) { again.checkBudget(paid.provider, true, day.plusDays(2)) }
        again.checkBudget(RecoveryAiProvider.OpenRouter, true, day.plusDays(2))
        again.checkBudget(paid.provider, true, day.plusMonths(1))
    }

    @Test fun materialBudgetIsCheckedBeforeConsentAgainstTheActualRecipient() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val settings = RecoveryAiSettings(app)
        val paid = RecoveryAiConfig(RecoveryAiProvider.OpenAi, "gpt-6.2-sol")
        settings.save(paid, "", false)
        val request = aiConnectionProbe(paid)
        val message = settings.routeBlocker(paid, false, true, requireZeroPrice = true)
        assertTrue(message.orEmpty().contains("нулевую цену"))
        assertEquals(message, assertThrows(RecoveryAiServiceException::class.java) {
            settings.prepareRoute(paid, request, allowAcrossConnections = true, requireZeroPrice = true)
        }.message)
        assertThrows(RecoveryAiServiceException::class.java) {
            settings.verifyRoute(AiModelRoute(paid, settings.connectionRevision(), enforceZeroPrice = true))
        }
        val custom = RecoveryAiConfig(RecoveryAiProvider.Custom, "m1", "https://example.org/v1/chat/completions")
        settings.save(custom, "", false)
        assertNull(settings.routeBlocker(custom, false, true))
        assertNotNull(settings.routeBlocker(custom, false, true, requireZeroPrice = true))
        settings.save(config, "", false)
        assertThrows(RecoveryAiServiceException::class.java) {
            settings.prepareRoute(config, payload, requireZeroPrice = true)
        }
        OpenRouterCatalogCache(app).save(cache.copy(updatedAt = System.currentTimeMillis()))
        val route = settings.prepareRoute(config, payload, requireZeroPrice = true)
        assertTrue(route.enforceZeroPrice)
        assertEquals(first.id, route.primary.model)
    }

    @Test fun explicitFreeModelRequiresCurrentCompatibleListingAndCannotSilentlySwitch() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val settings = RecoveryAiSettings(app)
        val model = config.copy(model = second.id)
        val catalog = OpenRouterCatalogCache(app)
        for (pinned in listOf(false, true)) {
            settings.save(model, "", false, pinned = pinned)
            catalog.save(cache.copy(updatedAt = System.currentTimeMillis() - 86_400_000))
            assertThrows(RecoveryAiServiceException::class.java) { settings.prepareRoute(model, payload) }
            catalog.save(cache.copy(updatedAt = System.currentTimeMillis()))
            val route = settings.prepareRoute(model, payload)
            assertEquals(second.id, route.primary.model)
            assertNull(route.reserve)
            catalog.save(cache.copy(models = listOf(first, second.copy(supportsOutputLimit = false)), updatedAt = System.currentTimeMillis()))
            assertThrows(RecoveryAiServiceException::class.java) { settings.verifyRoute(route) }
            assertThrows(RecoveryAiServiceException::class.java) { settings.prepareRoute(model, payload) }
        }
    }

    @Test fun modelRemovedFromCurrentAccountRevokesPendingConsent() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val settings = RecoveryAiSettings(app)
        val custom = RecoveryAiConfig(RecoveryAiProvider.Custom, "m1", "https://example.org/v1/chat/completions")
        settings.save(custom, "", false)
        val models = ProviderModelCatalog(app)
        models.refresh(custom.provider, true) { _, _, _ -> listOf(ProviderModel("m1", "Listed")) }
        val route = settings.prepareRoute(custom, aiConnectionProbe(custom))
        assertNull(settings.lastCheck(custom.provider))
        models.refresh(custom.provider, true) { _, _, _ -> listOf(ProviderModel("m2", "Replacement")) }
        assertNotNull(settings.routeBlocker(custom, false, false))
        assertThrows(RecoveryAiServiceException::class.java) { settings.verifyRoute(route) }
        assertThrows(RecoveryAiServiceException::class.java) { settings.prepareRoute(custom, aiConnectionProbe(custom)) }
        assertNull(settings.lastCheck(custom.provider))
    }

    @Test fun optionalCrossConnectionRouteFreezesReceiverAndRevokesWhenItsConnectionChanges() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val settings = RecoveryAiSettings(app)
        val active = RecoveryAiConfig(RecoveryAiProvider.OpenAi)
        settings.save(active, "", false, executionRules = AiExecutionRules(chooseAcrossConnections = true, paidDaily = 1, paidMonthly = 1))
        settings.save(config, "", false, makeActive = false)
        val prefs = app.getSharedPreferences("recovery_ai_chat_v1", Context.MODE_PRIVATE)
        check(prefs.edit().putString("binding_OpenRouter", config.credentialBinding())
            .putString("secret_OpenRouter", "route-test-no-decrypt").commit())
        val snapshot = cache.copy(updatedAt = System.currentTimeMillis())
        OpenRouterCatalogCache(app).save(snapshot)
        assertNull(settings.routeBlocker(active, image = false, allowAcrossConnections = true))
        assertTrue(settings.routeBlocker(active, image = true, allowAcrossConnections = true).orEmpty().contains("нет подходящей"))
        OpenRouterCatalogCache(app).save(snapshot.copy(models = listOf(first.copy(supportsImages = true), second)))
        assertNotNull(settings.routeBlocker(active, image = true, allowAcrossConnections = true))
        OpenRouterCatalogCache(app).save(snapshot.copy(models = listOf(first, second.copy(supportsImages = true))))
        assertNull(settings.routeBlocker(active, image = true, allowAcrossConnections = true))
        val request = aiConnectionProbe(active)
        val route = settings.prepareRoute(active, request, allowAcrossConnections = true)
        assertEquals(active, route.base)
        assertEquals(config, route.selectedConnection)
        assertEquals(first.id, route.primary.model)
        assertTrue(route.enforceZeroPrice)
        assertTrue(request.has("max_completion_tokens"))
        assertFalse(JSONObject(checkNotNull(route.frozenText)).has("max_completion_tokens"))
        assertEquals(64, JSONObject(checkNotNull(route.frozenText)).getInt("max_tokens"))
        assertEquals(active, settings.prepareRoute(active, request).primary)
        settings.save(config, "", true, makeActive = false)
        assertThrows(RecoveryAiServiceException::class.java) { settings.verifyRoute(route) }
        assertThrows(RecoveryAiServiceException::class.java) { settings.prepareRoute(active, request, allowAcrossConnections = true) }
    }

    @Test fun imageRouteOnlyAllowsFreeModelsWithVerifiedVisionAndRechecksModality() {
        val vision = second.copy(supportsImages = true)
        val listing = cache.copy(models = listOf(first, vision))
        val route = planAiModelRoute(config, "rev", true, listing, now, null, imageContext = 4096)
        assertEquals(vision.id, route.primary.model)
        assertNull(route.reserve)
        assertTrue(route.requiresImage && route.enforceZeroPrice && route.matchesCatalog(listing, now))
        assertFalse(route.matchesCatalog(cache, now))
        assertThrows(RecoveryAiServiceException::class.java) {
            planAiModelRoute(config, "rev", true, cache, now, null, imageContext = 4096)
        }
    }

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
        for (status in listOf(429, 500, 502, 503)) {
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

    @Test fun `free and confidential policies reject ineligible connections before sending`() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val settings = RecoveryAiSettings(app)
        val custom = RecoveryAiConfig(RecoveryAiProvider.Custom, "model", "https://example.org/v1/chat/completions")
        settings.save(custom, "", false)
        val pending = settings.prepareRoute(custom, aiConnectionProbe(custom))
        settings.save(custom, "", false, executionRules = AiExecutionRules(mode = AiExecutionMode.Free))
        assertThrows(RecoveryAiServiceException::class.java) { settings.verifyRoute(pending) }
        assertThrows(RecoveryAiServiceException::class.java) { settings.prepareRoute(custom, aiConnectionProbe(custom)) }
        settings.save(config, "", false, executionRules = AiExecutionRules(mode = AiExecutionMode.Private))
        assertThrows(RecoveryAiServiceException::class.java) { settings.prepareRoute(config, payload) }
    }

    @Test fun `inactive provider changes preserve approved active route`() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val settings = RecoveryAiSettings(app)
        settings.save(config, "", false)
        val pending = settings.prepareRoute(config, payload)
        val custom = RecoveryAiConfig(RecoveryAiProvider.Custom, "model", "https://example.org/v1/chat/completions")
        settings.save(custom, "", false, makeActive = false)
        assertEquals(config, settings.config())
        assertEquals(custom, settings.config(custom.provider))
        settings.verifyRoute(pending)
    }

    @Test fun `quality does not treat larger context as a quality score and honors measured ranking`() {
        val quality = AiExecutionRules(mode = AiExecutionMode.Quality, reserveAllowed = false)
        val route = planAiModelRoute(config, "rev", true, cache, now, payload, rules = quality)
        assertEquals(first.id, route.primary.model)
        val measured = planAiModelRoute(config, "rev", true, cache, now, payload, rules = quality,
            benchmarkQuality = mapOf(first.id to 30, second.id to 80))
        assertEquals(second.id, measured.primary.model)
        assertNull(route.reserve)
        val pin = config.copy(model = first.id)
        val pinned = planAiModelRoute(pin, "rev", true, cache, now, payload, rules = quality, pinned = true)
        assertEquals(first.id, pinned.primary.model)
        assertNull(pinned.reserve)
        val fast = planAiModelRoute(config, "rev", true, cache, now, payload,
            rules = AiExecutionRules(mode = AiExecutionMode.Fast),
            observedLatency = mapOf(first.id to 900, second.id to 600))
        assertEquals(second.id, fast.primary.model)
    }

    @Test fun `catalog entries do not imply checked modalities price or account generation`() {
        val rows = JSONObject("""{"data":[{"id":null},{"id":42},{"id":"first","name":"Model name"},{"id":"first"},{"id":"wrong id"},{"id":"second","pricing":{"prompt":"0"}}]}""")
        val models = parseAccountModels(rows)
        assertEquals(listOf("first", "second"), models.map(ProviderModel::id))
        assertEquals("Model name", models.first().name)
        assertTrue(models.all { it.input.isEmpty() && it.contextWindow == null && !it.zeroPrice })
    }

    @Test fun `account catalog caches successful reads and drops a snapshot if its connection changes`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val settings = RecoveryAiSettings(app)
        val provider = RecoveryAiProvider.Custom
        val custom = RecoveryAiConfig(provider, "m1", "https://example.org/v1/chat/completions")
        settings.save(custom, "", false)
        val models = ProviderModelCatalog(app)
        val first = models.refresh(provider, force = true) { connection, key, verify ->
            assertEquals(custom, connection)
            assertTrue(key.isEmpty())
            verify()
            listOf(ProviderModel("m1", "Model 1"))
        }
        assertEquals(first, models.refresh(provider, force = false) { _, _, _ -> error("Cached") })
        val error = runCatching {
            models.refresh(provider, force = true) { _, _, verify ->
                settings.save(custom.copy(customUrl = "https://other.example.org/v1/chat/completions"), "", false)
                verify()
                listOf(ProviderModel("stale", "Stale"))
            }
        }.exceptionOrNull()
        assertTrue(error is RecoveryAiServiceException)
        assertNull(models.read(provider))
    }

    @Test fun accountMetadataPersistsAndLimitsAreAppliedBeforeConsent() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val settings = RecoveryAiSettings(app)
        val custom = RecoveryAiConfig(RecoveryAiProvider.Custom, "m1", "https://example.org/v1/chat/completions")
        settings.save(custom, "", false)
        val parsed = parseAccountModels(JSONObject("""{"data":[
            {"id":"m1","input_modalities":["text"],"output_modalities":["text"],
             "context_window":4096,"max_completion_tokens":32,"supports_streaming":false,"supports_structured_outputs":true},
            {"id":"m2","status":"retired"},{"id":"m3","available":false}]}"""))
        assertEquals("m1", parsed.single().id)
        val snapshot = ProviderModelCatalog(app).refresh(custom.provider, true) { _, _, _ -> parsed }
        assertEquals(snapshot, ProviderModelCatalog(app).read(custom.provider))
        assertNotNull(settings.routeBlocker(custom, true, false))
        assertNull(settings.routeBlocker(custom, false, false))
        assertThrows(RecoveryAiServiceException::class.java) { settings.prepareRoute(custom, null) }
        assertThrows(RecoveryAiServiceException::class.java) { settings.prepareRoute(custom, aiConnectionProbe(custom)) }
        val body = aiConnectionProbe(custom).put("max_tokens", 32)
        settings.prepareRoute(custom, body)
        body.put("extra", "я".repeat(4_096))
        assertThrows(RecoveryAiServiceException::class.java) { settings.prepareRoute(custom, body) }
        Unit
    }

    @Test fun outputCapacityRevokesBothPrimaryAndReserve() {
        val approved = planAiModelRoute(config, "rev", true, cache, now, payload)
        for (id in listOf(first.id, second.id)) {
            val changed = cache.copy(models = cache.models.map { if (it.id == id) it.copy(maxCompletionTokens = 63) else it })
            assertFalse(approved.matchesCatalog(changed, now))
            val replacement = planAiModelRoute(config, "rev", true, changed, now, payload)
            assertNotEquals(id, replacement.primary.model)
            assertNull(replacement.reserve)
        }
    }

    @Test fun freeRouteRejectsUnexpectedRecipientOrGatewayExtensionBeforeAnyAttempt() = runBlocking {
        val approved = planAiModelRoute(config, "rev", true, cache, now, payload)
        val other = RecoveryAiConfig(RecoveryAiProvider.OpenAi)
        val changes = listOf(approved.copy(primary = other), approved.copy(reserve = other),
            approved.copy(frozenText = payload.put("plugins", org.json.JSONArray()).toString()))
        var sent = 0
        for (route in changes) {
            val failure = runCatching { executeAiModelRoute(route, {}, ::aiConnectionProbe) { _, _ -> sent++; "OK" } }
            assertTrue(failure.exceptionOrNull() is RecoveryAiServiceException)
        }
        assertEquals(0, sent)
    }
}
