package com.inspira.app.recovery

import android.content.Context
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.PasswordVisualTransformation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class SocialImportProvider(val label: String, val docs: String, val credentialLabel: String) {
    VK("VK", "https://dev.vk.ru/ru/method/wall.getById", "Ключ доступа VK API"),
    MAX("MAX", "https://dev.max.ru/docs-api/methods/GET/messages/-messageId-/", "Токен бота MAX"),
}

internal class SocialImportConnections(context: Context, private val projectId: String) {
    private val prefs = context.applicationContext.getSharedPreferences("recovery_social_import_v1_$projectId", Context.MODE_PRIVATE)
    private fun binding(provider: SocialImportProvider) = "social-import-v1|$projectId|${provider.name}"

    fun has(provider: SocialImportProvider) = prefs.contains(provider.name)

    fun read(provider: SocialImportProvider): String? =
        prefs.getString(provider.name, null)?.let { openRecoveryCredential(binding(provider), it) }

    fun save(provider: SocialImportProvider, value: String?) {
        val edit = prefs.edit()
        if (value == null) edit.remove(provider.name)
        else {
            require(value.isNotEmpty() && validAiCredential(value)) { "Проверьте ключ доступа" }
            edit.putString(provider.name, sealRecoveryCredential(binding(provider), value))
        }
        check(edit.commit()) { "Не удалось сохранить подключение" }
    }
}

@Composable
internal fun SocialImportConnectionSettings(projectId: String, provider: SocialImportProvider) {
    val context = LocalContext.current
    val links = LocalUriHandler.current
    val connections = remember(context, projectId) { SocialImportConnections(context, projectId) }
    val scope = rememberCoroutineScope()
    var connected by remember(connections, provider) { mutableStateOf(connections.has(provider)) }
    var token by remember(connections, provider) { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }
    fun save(value: String?) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { connections.save(provider, value) }
                connected = value != null
                token = ""
                notice = if (connected) "Ключ сохранён. Откройте ссылку и выберите «Повторить загрузку»." else "Ключ удалён."
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                notice = "Не удалось изменить ключ доступа."
            } finally {
                busy = false
            }
        }
    }
    Text(when (provider) {
        SocialImportProvider.VK -> "Ключ приложения или пользователя VK API используется для чтения доступных записей стены."
        SocialImportProvider.MAX -> "Токен работает только для сообщений, доступных вашему боту. Личные сообщения можно открыть в MAX и передать приложению через «Поделиться»."
    }, style = HubType.Body)
    TextButton(onClick = {
        runCatching { links.openUri(provider.docs) }.onFailure { notice = "Не удалось открыть документацию." }
    }) { Text("Документация ${provider.label}") }
    if (connected) Text("Ключ сохранён в этом профиле.", style = HubType.Metadata)
    OutlinedTextField(token, { token = it.take(AiCredentialLimit) }, Modifier.fillMaxWidth(), singleLine = true,
        enabled = !busy, label = { Text(provider.credentialLabel) }, visualTransformation = PasswordVisualTransformation())
    TextButton(onClick = { save(token.trim()) }, enabled = !busy && token.isNotBlank() && validAiCredential(token.trim())) {
        Text("Сохранить ключ")
    }
    if (connected) TextButton(onClick = { save(null) }, enabled = !busy) { Text("Удалить ключ") }
    if (notice.isNotBlank()) Text(notice, style = HubType.Body)
}
