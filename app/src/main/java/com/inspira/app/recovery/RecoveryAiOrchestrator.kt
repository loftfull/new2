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
        val key = settings.credentialForRoute(route)
        val answer = executeAiModelRoute(route, ::verify, payload) { target, body ->
            // Checked again in the transport after OAuth/body preparation and immediately before enqueue.
            if (send != null) send(target, key, body) else client.send(target, key, body, ::verify)
        }
        currentCoroutineContext().ensureActive()
        verify()
        return answer
    }
}
