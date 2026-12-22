package com.inspira.app.recovery

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject

/** Shared execution for approved Chat Completions tasks. UI owners still define and show consent. */
internal class RecoveryAiOrchestrator(
    private val settings: RecoveryAiSettings,
    private val client: RecoveryAiClient,
) {
    suspend fun execute(
        route: AiModelRoute,
        payload: (RecoveryAiConfig) -> JSONObject,
        verifyOwner: () -> Unit = {},
        send: (suspend (RecoveryAiConfig, String, JSONObject) -> String)? = null,
    ): AiRoutedAnswer {
        fun verify() {
            settings.verifyRoute(route)
            verifyOwner()
        }
        verify()
        var elapsedMs = 0L
        val answer = executeAiModelRoute(route, ::verify, payload) { target, body ->
            val key = settings.credentialForRoute(route, target)
            verify()
            // Checked again in the transport after OAuth/body preparation and immediately before enqueue.
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                settings.checkBudget(target.provider, reserve = true)
            }
            verify()
            val started = android.os.SystemClock.elapsedRealtime()
            val reply = if (send != null) send(target, key, body) else client.send(target, key, body, ::verify)
            elapsedMs = android.os.SystemClock.elapsedRealtime() - started
            reply
        }
        currentCoroutineContext().ensureActive()
        verify()
        if (send == null) settings.recordRouteSuccess(route, answer.requestedModel, elapsedMs)
        return answer
    }
}
