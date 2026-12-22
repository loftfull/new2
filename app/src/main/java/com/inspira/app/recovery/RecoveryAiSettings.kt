package com.inspira.app.recovery

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.ByteBuffer
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val AiKeyAlias = "recovery_ai_credentials_v1"
private const val AiCipher = "AES/GCM/NoPadding"
private const val AiIvSize = 12
private const val AiTagSize = 128
internal const val AiCredentialLimit = 4096

internal fun RecoveryAiConfig.credentialBinding(): String? {
    val destination = endpoint ?: return null
    return "${provider.name}|$destination"
}

internal fun validAiCredential(value: String): Boolean = value.length <= AiCredentialLimit && value.all { it in '!'..'~' }

internal enum class AiConnectionCheckStatus(val label: String) {
    Verified("Текстовый запрос проверен"), Limited("Лимит запросов"), Unavailable("Временно недоступно"),
    Authorization("Ошибка авторизации"), Rejected("Проверка отклонена"), Inconclusive("Проверка не завершилась"),
    AccessDenied("Доступ отклонён"), MissingModel("Модель или адрес недоступны"), PaymentRequired("Требуется оплата");

    companion object {
        fun forFailure(status: Int?) = when (status) {
            401 -> Authorization
            403 -> AccessDenied
            402 -> PaymentRequired
            404 -> MissingModel
            429 -> Limited
            in 500..599 -> Unavailable
            null -> Inconclusive
            else -> Rejected
        }
    }
}

internal data class AiConnectionCheck(val status: AiConnectionCheckStatus, val checkedAt: Long)

internal val RecoveryAiConfig.canPinModel get() = provider != RecoveryAiProvider.OpenRouter || model != provider.model

private val aiConnectionLock = Any()

/** Metadata and encrypted credentials stay in an app-private preference outside library exports. */
internal class RecoveryAiSettings(context: Context) {
    private val catalog = OpenRouterCatalogCache(context)
    private val accounts by lazy { ProviderModelCatalog(context.applicationContext) }
    private val prefs = context.applicationContext.getSharedPreferences("recovery_ai_chat_v1", Context.MODE_PRIVATE)

    fun config(): RecoveryAiConfig {
        val provider = RecoveryAiProvider.entries.firstOrNull { it.name == prefs.getString("active", null) }
            ?: RecoveryAiProvider.GigaChat
        return config(provider)
    }

    fun config(provider: RecoveryAiProvider): RecoveryAiConfig = RecoveryAiConfig(
        provider,
        prefs.getString("model_${provider.name}", null) ?: provider.model,
        if (provider == RecoveryAiProvider.Custom) prefs.getString("custom_endpoint", "").orEmpty() else "",
    )

    fun hasCredential(config: RecoveryAiConfig): Boolean {
        val binding = config.credentialBinding() ?: return false
        return prefs.getString("binding_${config.provider.name}", null) == binding &&
            prefs.contains("secret_${config.provider.name}")
    }

    fun connectionRevision(): String = prefs.getString("connection_revision", "").orEmpty()

    fun autoOpenRouter(): Boolean = prefs.getBoolean("auto_openrouter_text", false)
    private fun routePolicyRevision(): String = prefs.getString("route_policy_revision", "").orEmpty()

    fun rules(): AiExecutionRules = AiExecutionRules(
        mode = AiExecutionMode.entries.find { it.name == prefs.getString("execution_mode", null) }
            ?: AiExecutionMode.Automatic,
        cloudAllowed = prefs.getBoolean("cloud_processing", true),
        zeroCost = prefs.getBoolean("zero_cost", false),
        reserveAllowed = prefs.getBoolean("approved_reserve", true),
        chooseAcrossConnections = prefs.getBoolean("choose_across_connections", false),
        paidDaily = prefs.getInt("paid_daily", 0),
        paidMonthly = prefs.getInt("paid_monthly", 0),
    )

    // Count attempts, even on ambiguous network failures. A preflight never spends a slot.
    fun checkBudget(provider: RecoveryAiProvider, reserve: Boolean = false,
        today: java.time.LocalDate = java.time.LocalDate.now(java.time.ZoneOffset.UTC),
    ) = synchronized(aiConnectionLock) {
        val policy = rules()
        policy.verifyCloud(provider)
        if (provider != RecoveryAiProvider.OpenAi && provider != RecoveryAiProvider.DeepSeek) return@synchronized
        if (!policy.paidEnabled) throw RecoveryAiServiceException("Платные запросы выключены. Укажите оба лимита в настройках AI → Правила.")
        val date = today.toEpochDay()
        val last = prefs.getLong("paid_date", date)
        if (last > date) throw RecoveryAiServiceException("Проверьте дату устройства. Лимит запросов не обновлён.")
        val dayUsed = if (last == date) prefs.getInt("paid_day_used", 0) else 0
        val monthUsed = if (java.time.LocalDate.ofEpochDay(last).withDayOfMonth(1) == today.withDayOfMonth(1))
            prefs.getInt("paid_month_used", 0) else 0
        if (dayUsed >= policy.paidDaily || monthUsed >= policy.paidMonthly) {
            throw RecoveryAiServiceException("Лимит запросов исчерпан. Сегодня $dayUsed из ${policy.paidDaily}, за месяц $monthUsed из ${policy.paidMonthly} (UTC).")
        }
        if (reserve && !prefs.edit().putLong("paid_date", date).putInt("paid_day_used", dayUsed + 1)
                .putInt("paid_month_used", monthUsed + 1).commit()) {
            throw RecoveryAiServiceException("Не удалось записать расход. Запрос остановлен.")
        }
    }

    fun modelPinned(provider: RecoveryAiProvider): Boolean =
        prefs.getBoolean("pinned_${provider.name}", false) && config(provider).canPinModel
    fun catalogRevision(provider: RecoveryAiProvider): String = prefs.getString("catalog_revision_${provider.name}", "").orEmpty()

    private fun recentOpenRouterLatency(catalog: OpenRouterCatalog?, now: Long): Map<String, Long> =
        catalog?.models.orEmpty().mapNotNull { model ->
            val measured = prefs.getLong("latency_ms_${model.id}", 0)
            val checked = prefs.getLong("latency_at_${model.id}", 0)
            if (measured > 0 && checked in 1..now && now - checked < 86_400_000L) model.id to measured else null
        }.toMap()

    fun recordRouteSuccess(route: AiModelRoute, usedModel: String, latency: Long) = synchronized(aiConnectionLock) {
        if (!route.automatic || latency <= 0) return@synchronized
        verifyRoute(route)
        val previous = prefs.getLong("latency_ms_$usedModel", latency)
        prefs.edit().putLong("latency_ms_$usedModel", (previous + latency) / 2)
            .putLong("latency_at_$usedModel", System.currentTimeMillis()).apply()
    }

    private fun verifyAccountModel(target: RecoveryAiConfig, image: Boolean = false, payload: String? = null) {
        if (target.provider == RecoveryAiProvider.OpenRouter) return
        val snapshot = accounts.read(target.provider) ?: return
        if (!snapshot.isFresh(System.currentTimeMillis())) return
        val model = snapshot.models.firstOrNull { it.id == target.model }
        if (model == null && snapshot.models.size < AccountModelLimit) {
            throw RecoveryAiServiceException("В каталоге подключения нет модели ${target.model}. Обновите каталог или выберите другую модель.")
        }
        if (model == null) return
        if ((model.input.isNotEmpty() && ("text" !in model.input || image && "image" !in model.input)) ||
            (model.output.isNotEmpty() && "text" !in model.output)) {
            throw RecoveryAiServiceException("Модель не поддерживает формат запроса. Выберите другую модель.")
        }
        if (payload != null) {
            val body = JSONObject(payload)
            val output = body.optInt("max_tokens", body.optInt("max_completion_tokens"))
            if (model.maxCompletionTokens?.let { output > it } == true ||
                model.contextWindow?.let { output.toLong() + payload.toByteArray().size > it } == true) {
                throw RecoveryAiServiceException("Запрос превышает лимит модели. Сократите текст или выберите другую модель.")
            }
        }
    }

    private fun useAutomaticSelection(policy: AiExecutionRules, across: Boolean, image: Boolean): Boolean =
        across || image || autoOpenRouter() || policy.mode != AiExecutionMode.Automatic || policy.zeroCost

    fun routeBlocker(config: RecoveryAiConfig, image: Boolean, allowAcrossConnections: Boolean,
        requireZeroPrice: Boolean = false): String? {
        val policy = rules().forRequest(requireZeroPrice)
        val across = allowAcrossConnections && policy.chooseAcrossConnections && !modelPinned(config.provider)
        val target = if (across) config(RecoveryAiProvider.OpenRouter) else config
        return try {
            policy.verifyCloud(target.provider)
            checkBudget(target.provider)
            if (target.error != null) return target.error
            verifyAccountModel(target, image)
            if (target.provider != RecoveryAiProvider.Custom && !hasCredential(target)) {
                return "Добавьте ключ ${target.provider.label} в настройках AI."
            }
            if (image && !target.supportsChatVision) return "Выберите подключение с поддержкой изображений."
            val auto = useAutomaticSelection(policy, across, image)
            if (target.provider == RecoveryAiProvider.OpenRouter && (auto || target.model != target.provider.model)) {
                val snapshot = catalog.read()
                if (snapshot?.isFresh(System.currentTimeMillis()) != true) return "Обновите каталог бесплатных моделей в настройках AI."
                val pinned = modelPinned(target.provider) || !auto
                val compatible = snapshot.models.any { model ->
                    model.fits(if (image) AiCenterVisionContext else 1L, image, if (image) AiCenterReplyTokens else 0) && (!pinned || target.model == model.id)
                }
                if (!compatible) return "В каталоге нет подходящей бесплатной модели. Проверьте настройки AI."
            }
            null
        } catch (failure: RecoveryAiServiceException) {
            failure.message
        }
    }

    fun prepareRoute(config: RecoveryAiConfig, textPayload: JSONObject?, imageContext: Long? = null,
        allowAcrossConnections: Boolean = false, qualityScores: Map<String, Int> = emptyMap(),
        requireZeroPrice: Boolean = false): AiModelRoute {
        val revision = connectionRevision()
        verifyConnection(config, revision)
        val policy = routePolicyRevision()
        val rules = rules().forRequest(requireZeroPrice)
        val pinned = modelPinned(config.provider)
        val across = allowAcrossConnections && rules.chooseAcrossConnections && !pinned
        val openRouter = config(RecoveryAiProvider.OpenRouter)
        if (across && config.provider != RecoveryAiProvider.OpenRouter) {
            rules.verifyCloud(openRouter.provider)
            if (!hasCredential(openRouter) || openRouter.error != null) {
                throw RecoveryAiServiceException("Для автовыбора между подключениями сохраните ключ OpenRouter Free или измените правила AI.")
            }
            val snapshot = catalog.read()
            val now = System.currentTimeMillis()
            val compatiblePayload = textPayload?.let { JSONObject(it.toString()).apply {
                val output = optInt("max_tokens", optInt("max_completion_tokens"))
                remove("max_completion_tokens")
                remove("thinking")
                put("model", openRouter.model).put("max_tokens", output)
            } }
            val route = planAiModelRoute(openRouter, revision, true, snapshot, now, compatiblePayload, policy, rules,
                pinned = modelPinned(openRouter.provider), observedLatency = recentOpenRouterLatency(snapshot, now), imageContext = imageContext, benchmarkQuality = qualityScores)
            return route.copy(base = config, selectedConnection = openRouter,
                selectedConnectionRevision = catalogRevision(openRouter.provider)).also(::verifyRoute)
        }
        val auto = useAutomaticSelection(rules, across, imageContext != null)
        val useCatalog = config.provider == RecoveryAiProvider.OpenRouter && (auto || config.model != config.provider.model)
        val snapshot = if (useCatalog) catalog.read() else null
        val now = System.currentTimeMillis()
        return planAiModelRoute(config, revision, useCatalog, snapshot, now, textPayload, policy, rules, pinned || !auto,
            observedLatency = recentOpenRouterLatency(snapshot, now),
            imageContext = imageContext, benchmarkQuality = qualityScores,
        ).also(::verifyRoute).also { checkBudget(it.primary.provider) }
    }

    fun verifyConnection(base: RecoveryAiConfig, revision: String) {
        if (revision != connectionRevision() || base != config()) {
            throw RecoveryAiServiceException("Настройки AI изменились. Подтвердите запрос заново.")
        }
    }

    fun verifyRoute(route: AiModelRoute) {
        verifyConnection(route.base, route.revision)
        route.verifyRecipients()
        val selected = route.selectedConnection
        if (selected != null && (!rules().chooseAcrossConnections || modelPinned(route.base.provider) ||
                selected != config(selected.provider) || route.selectedConnectionRevision != catalogRevision(selected.provider) ||
                !hasCredential(selected) || selected.provider != RecoveryAiProvider.OpenRouter || !route.automatic ||
                route.primary.provider != selected.provider || route.primary.endpoint != selected.endpoint ||
                (route.reserve != null && (route.reserve.provider != selected.provider || route.reserve.endpoint != selected.endpoint)))) {
            throw RecoveryAiServiceException("Подключение для автовыбора изменилось. Подтвердите запрос заново.")
        }
        val policy = rules().forRequest(route.enforceZeroPrice)
        policy.verifyCloud(route.primary.provider)
        route.reserve?.let { policy.verifyCloud(it.provider) }
        verifyAccountModel(route.primary, route.requiresImage, route.frozenText)
        if (route.policyRevision != null && route.policyRevision != routePolicyRevision()) {
            throw RecoveryAiServiceException("Автовыбор модели изменился. Подтвердите запрос заново.")
        }
        if (route.automatic && !route.matchesCatalog(catalog.read(), System.currentTimeMillis())) {
            throw RecoveryAiServiceException("Каталог моделей изменился. Подтвердите запрос заново.")
        }
    }

    suspend fun credentialForRoute(route: AiModelRoute, target: RecoveryAiConfig = route.primary): String = withContext(Dispatchers.IO) {
        verifyRoute(route)
        check(target == route.primary || target == route.reserve)
        val owner = route.selectedConnection ?: route.base
        check(target.credentialBinding() == owner.credentialBinding())
        val access = try { credential(owner) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { throw RecoveryAiServiceException("Ключ на устройстве недоступен. Сохраните его заново.") }
        verifyRoute(route)
        if (access.isBlank() && owner.provider != RecoveryAiProvider.Custom) {
            throw RecoveryAiServiceException("Добавьте ключ в настройках провайдера.")
        }
        access
    }

    fun lastCheck(provider: RecoveryAiProvider): AiConnectionCheck? {
        val status = prefs.getString("check_status_${provider.name}", null) ?: return null
        val time = prefs.getLong("check_time_${provider.name}", 0)
        return AiConnectionCheckStatus.entries.find { it.name == status }?.takeIf { time > 0 }
            ?.let { AiConnectionCheck(it, time) }
    }

    fun recordCheck(route: AiModelRoute, status: AiConnectionCheckStatus) = synchronized(aiConnectionLock) {
        verifyConnection(route.base, route.revision)
        val name = route.base.provider.name
        check(prefs.edit().putString("check_status_$name", status.name)
            .putLong("check_time_$name", System.currentTimeMillis()).commit())
    }

    fun save(
        config: RecoveryAiConfig, replacement: String, clearCredential: Boolean, autoText: Boolean? = null,
        executionRules: AiExecutionRules? = null, pinned: Boolean? = null, makeActive: Boolean = true,
    ) = synchronized(aiConnectionLock) {
        require(config.error == null && validAiCredential(replacement))
        val provider = config.provider
        val binding = requireNotNull(config.credentialBinding())
        val secretName = "secret_${provider.name}"
        val bindingName = "binding_${provider.name}"
        val editor = prefs.edit().putString("model_${provider.name}", config.model)
        if (makeActive) editor.putString("active", provider.name)
        val rulesChanged = executionRules != null && executionRules != rules()
        val policyChanged = rulesChanged ||
            pinned != null && pinned != modelPinned(provider) || autoText != null && autoText != autoOpenRouter()
        if (policyChanged) editor.putString("route_policy_revision", java.util.UUID.randomUUID().toString())
        if (autoText != null) {
            editor.putBoolean("auto_openrouter_text", autoText)
        }
        executionRules?.let {
            editor.putString("execution_mode", it.mode.name).putBoolean("cloud_processing", it.cloudAllowed)
                .putBoolean("zero_cost", it.zeroCost).putBoolean("approved_reserve", it.reserveAllowed)
                .putBoolean("choose_across_connections", it.chooseAcrossConnections)
                .putInt("paid_daily", it.paidDaily)
                .putInt("paid_monthly", it.paidMonthly)
        }
        if (!config.canPinModel) editor.putBoolean("pinned_${provider.name}", false)
        else pinned?.let { editor.putBoolean("pinned_${provider.name}", it) }
        val active = this.config()
        if (rulesChanged ||
            makeActive && config != active ||
            provider == active.provider && (config != active || clearCredential || replacement.isNotEmpty())) {
            editor.putString("connection_revision", java.util.UUID.randomUUID().toString())
        }
        if (config != this.config(provider) || clearCredential || replacement.isNotEmpty()) {
            editor.remove("check_status_${provider.name}").remove("check_time_${provider.name}")
        }
        if (config.credentialBinding() != this.config(provider).credentialBinding() || clearCredential || replacement.isNotEmpty()) {
            editor.putString("catalog_revision_${provider.name}", java.util.UUID.randomUUID().toString())
        }
        if (provider == RecoveryAiProvider.Custom) editor.putString("custom_endpoint", config.endpoint.toString())
        when {
            replacement.isNotEmpty() ->
                editor.putString(secretName, sealRecoveryCredential(binding, replacement)).putString(bindingName, binding)
            clearCredential || !hasCredential(config) -> editor.remove(secretName).remove(bindingName)
        }
        check(editor.commit()) { "Не удалось сохранить настройки AI" }
    }

    fun credential(config: RecoveryAiConfig): String {
        if (!hasCredential(config)) return ""
        val binding = requireNotNull(config.credentialBinding())
        val encoded = prefs.getString("secret_${config.provider.name}", null) ?: return ""
        return openRecoveryCredential(binding, encoded)
    }
}

internal fun sealRecoveryCredential(binding: String, value: String): String {
    val cipher = Cipher.getInstance(AiCipher).apply {
        init(Cipher.ENCRYPT_MODE, recoveryKey(create = true))
        updateAAD(binding.toByteArray())
    }
    check(cipher.iv.size == AiIvSize)
    return Base64.encodeToString(cipher.iv + cipher.doFinal(value.toByteArray()), Base64.NO_WRAP)
}

internal fun openRecoveryCredential(binding: String, encoded: String): String {
    val packed = ByteBuffer.wrap(Base64.decode(encoded, Base64.DEFAULT))
    val iv = ByteArray(AiIvSize).also { packed.get(it) }
    val ciphertext = ByteArray(packed.remaining()).also { packed.get(it) }
    val cipher = Cipher.getInstance(AiCipher).apply {
        init(Cipher.DECRYPT_MODE, recoveryKey(create = false), GCMParameterSpec(AiTagSize, iv))
        updateAAD(binding.toByteArray())
    }
    return cipher.doFinal(ciphertext).decodeToString()
}

private fun recoveryKey(create: Boolean): SecretKey = synchronized(AiKeyAlias) {
    val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    (store.getKey(AiKeyAlias, null) as? SecretKey)?.let { return@synchronized it }
    check(create)
    KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
        init(KeyGenParameterSpec.Builder(AiKeyAlias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build())
    }.generateKey()
}
