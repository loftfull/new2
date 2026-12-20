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

/** Metadata and encrypted credentials stay in an app-private preference outside library exports. */
internal class RecoveryAiSettings(context: Context) {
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

    fun save(config: RecoveryAiConfig, replacement: String, clearCredential: Boolean) {
        require(config.error == null && validAiCredential(replacement))
        val provider = config.provider
        val binding = requireNotNull(config.credentialBinding())
        val secretName = "secret_${provider.name}"
        val bindingName = "binding_${provider.name}"
        val editor = prefs.edit().putString("active", provider.name).putString("model_${provider.name}", config.model)
        if (config != this.config() || clearCredential || replacement.isNotEmpty()) {
            editor.putString("connection_revision", java.util.UUID.randomUUID().toString())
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
