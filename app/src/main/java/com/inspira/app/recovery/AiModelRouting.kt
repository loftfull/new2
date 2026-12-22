package com.inspira.app.recovery

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import org.json.JSONObject

internal data class AiModelRoute(
    val base: RecoveryAiConfig,
    val revision: String,
    val primary: RecoveryAiConfig = base,
    val reserve: RecoveryAiConfig? = null,
    val minimumContext: Long? = null,
    val frozenText: String? = null,
    val policyRevision: String? = null,
    val enforceZeroPrice: Boolean = false,
    val requiresImage: Boolean = false,
    val selectedConnection: RecoveryAiConfig? = null,
    val selectedConnectionRevision: String? = null,
    val outputTokens: Int = 0,
) {
    val automatic: Boolean get() = minimumContext != null

    fun matchesCatalog(catalog: OpenRouterCatalog?, now: Long): Boolean {
        val required = minimumContext ?: return true
        if (catalog?.isFresh(now) != true) return false
        return listOfNotNull(primary.model, reserve?.model).all { id ->
            catalog.models.any { it.id == id && it.fits(required, requiresImage, outputTokens) }
        }
    }
}

internal fun OpenRouterModel.fits(context: Long, image: Boolean, output: Int = 0) =
    (maxCompletionTokens == null || maxCompletionTokens >= output) && supportsOutputLimit && (!image || supportsImages) && id.endsWith(":free") &&
    RecoveryAiConfig(RecoveryAiProvider.OpenRouter, id).error == null && (contextLength ?: 0) >= context

internal fun planAiModelRoute(
    base: RecoveryAiConfig, revision: String, autoOpenRouter: Boolean,
    catalog: OpenRouterCatalog?, now: Long, textPayload: JSONObject?, policyRevision: String? = null,
    rules: AiExecutionRules = AiExecutionRules(), pinned: Boolean = false,
    observedLatency: Map<String, Long> = emptyMap(),
    imageContext: Long? = null,
    benchmarkQuality: Map<String, Int> = emptyMap(),
): AiModelRoute {
    rules.verifyCloud(base.provider)
    val frozenText = textPayload?.toString()
    if (!autoOpenRouter || base.provider != RecoveryAiProvider.OpenRouter || textPayload == null && imageContext == null) {
        return AiModelRoute(base, revision, frozenText = frozenText, policyRevision = policyRevision,
            enforceZeroPrice = rules.requiresFree,
            requiresImage = base.provider != RecoveryAiProvider.OpenRouter && textPayload == null)
    }
    if (catalog?.isFresh(now) != true) {
        throw RecoveryAiServiceException("Обновите каталог бесплатных моделей в настройках AI.")
    }
    val context = imageContext ?: checkNotNull(textPayload).getInt("max_tokens").let { output ->
        require(output > 0)
        checkNotNull(frozenText).toByteArray(Charsets.UTF_8).size + output.toLong() + 1024
    }
    val output = textPayload?.getInt("max_tokens") ?: AiCenterReplyTokens
    val eligible = catalog.models.filter { it.fits(context, imageContext != null, output) && (!pinned || it.id == base.model) }.distinctBy { it.id }
    val models = when (rules.mode) {
        AiExecutionMode.Quality -> eligible.sortedWith(compareByDescending<OpenRouterModel> { benchmarkQuality[it.id] ?: -1 }
            .thenBy { it.contextLength }.thenBy { it.id })
        AiExecutionMode.Fast -> eligible.sortedWith(compareBy<OpenRouterModel> {
            observedLatency[it.id] ?: Long.MAX_VALUE
        }.thenBy { it.contextLength }.thenBy { it.id })
        // Unknown quality is neutral. One latency sample can break a tie but cannot offset poor feedback.
        else -> eligible.sortedWith(compareByDescending<OpenRouterModel> { model ->
            val quality = benchmarkQuality[model.id]?.coerceIn(0, 100) ?: 50
            val latency = observedLatency[model.id]?.takeIf { it > 0 }?.coerceAtMost(30_000) ?: 5_000L
            quality * 1_000L - latency / 2
        }.thenBy { it.contextLength }.thenBy { it.id })
    }
    val primary = models.firstOrNull()
        ?: throw RecoveryAiServiceException(if (imageContext != null) "В каталоге нет подходящей бесплатной модели для изображения. Проверьте закрепление модели или обновите каталог."
            else "В каталоге нет подходящей бесплатной модели. Обновите каталог или сократите запрос.")
    val reserve = models.getOrNull(1).takeIf { rules.reserveAllowed && !pinned }
    return AiModelRoute(base, revision, base.copy(model = primary.id), reserve?.let { base.copy(model = it.id) },
        context, frozenText, policyRevision, enforceZeroPrice = true, requiresImage = imageContext != null, outputTokens = output)
}

/** Bind both possible sends to the approved recipient before credentials or a network request. */
internal fun AiModelRoute.verifyRecipients() {
    val owner = selectedConnection ?: base
    if (owner.error != null || primary.error != null || primary.provider != owner.provider ||
        primary.endpoint != owner.endpoint || (!automatic && (primary != owner || reserve != null)) ||
        ((automatic || enforceZeroPrice) && primary.provider != RecoveryAiProvider.OpenRouter) ||
        (reserve != null && (reserve.error != null || reserve.provider != primary.provider ||
            reserve.endpoint != primary.endpoint || reserve.model == primary.model))) {
        throw RecoveryAiServiceException("Получатель или модель изменились. Подтвердите запрос заново.")
    }
}

internal data class AiRoutedAnswer(val text: String, val requestedModel: String)

internal suspend fun executeAiModelRoute(
    route: AiModelRoute, verify: () -> Unit, payload: (RecoveryAiConfig) -> JSONObject,
    pause: suspend (Long) -> Unit = { delay(it) },
    send: suspend (RecoveryAiConfig, JSONObject) -> String,
): AiRoutedAnswer {
    route.verifyRecipients()
    suspend fun attempt(config: RecoveryAiConfig): AiRoutedAnswer {
        currentCoroutineContext().ensureActive()
        val body = route.frozenText?.let(::JSONObject) ?: payload(config)
        if (route.automatic || route.enforceZeroPrice || config.provider == RecoveryAiProvider.OpenRouter) {
            body.put("model", config.model)
            body.putOpenRouterZeroPrice()
        }
        if (body.optString("model") != config.model || body.has("models") || body.has("plugins") ||
            body.has("tools") || body.has("web_search_options") || body.optBoolean("stream")) {
            throw RecoveryAiServiceException("Параметры запроса не соответствуют подтверждённой операции.")
        }
        verify()
        return AiRoutedAnswer(send(config, body), config.model)
    }
    return try { attempt(route.primary) }
    catch (failure: RecoveryAiServiceException) {
        val reserve = route.reserve
        if (!route.automatic || reserve == null) throw failure
        val minimumWait = when (failure.status) {
            404 -> 0L
            429 -> 1000L
            // A response without a retry hint can originate from a proxy after delivery.
            500, 502, 503 -> if (failure.retryAfterMs != null) 1000L else throw failure
            else -> throw failure
        }
        val wait = maxOf(minimumWait, failure.retryAfterMs ?: 0L)
        if (wait > 10_000L) throw failure
        if (wait > 0) pause(wait)
        attempt(reserve)
    }
}

internal fun JSONObject.putOpenRouterZeroPrice(): JSONObject =
    put("provider", JSONObject().put("allow_fallbacks", false).put("require_parameters", true)
        .put("max_price", JSONObject().put("prompt", 0).put("completion", 0).put("request", 0)))
