package com.example.data.local

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import com.example.auth.AuthBlockStore
import com.example.data.model.SecretCredentials
import com.example.data.model.ShopeeDiscoverySettings
import com.example.data.model.ShopeeDiscoverySort
import com.example.data.model.WebhookProvider
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class LocalSecretsStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(
        "afiliabot_local_secrets",
        Context.MODE_PRIVATE
    )

    companion object {
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "afiliabot_secrets_aes_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val ENC_PREFIX = "enc_v1:"
        private const val GCM_IV_LENGTH = 12
        private const val GCM_TAG_BITS = 128
    }

    fun load(userId: String): SecretCredentials {
        return SecretCredentials(
            shopeeAppSecret = decryptOrFallback(prefs.getString("${userId}_shopee_secret", "").orEmpty()),
            shopeeAppSecret2 = decryptOrFallback(prefs.getString("${userId}_shopee_secret_2", "").orEmpty()),
            whatsappAccessToken = decryptOrFallback(prefs.getString("${userId}_whatsapp_token", "").orEmpty()),
            webhookProvider = prefs.getString("${userId}_webhook_provider", WebhookProvider.GREEN_API.name)
                ?: WebhookProvider.GREEN_API.name,
            webhookInstanceId = prefs.getString("${userId}_webhook_instance_id", "").orEmpty(),
            webhookAuthToken = decryptOrFallback(prefs.getString("${userId}_webhook_auth_token", "").orEmpty())
        )
    }

    fun save(userId: String, credentials: SecretCredentials, syncBackup: Boolean = true) {
        prefs.edit {
            putString("${userId}_shopee_secret", encryptValue(credentials.shopeeAppSecret.trim()))
            putString("${userId}_shopee_secret_2", encryptValue(credentials.shopeeAppSecret2.trim()))
            putString("${userId}_whatsapp_token", encryptValue(credentials.whatsappAccessToken.trim()))
            putString("${userId}_webhook_provider", credentials.webhookProvider.trim())
            putString("${userId}_webhook_instance_id", credentials.webhookInstanceId.trim())
            putString("${userId}_webhook_auth_token", encryptValue(credentials.webhookAuthToken.trim()))
        }
        if (syncBackup) {
            AuthBlockStore.saveSecretsAsync(appContext, userId, credentials)
        }
    }

    suspend fun restoreFromBackupIfNeeded(userId: String): SecretCredentials? {
        val current = load(userId)
        val restored = AuthBlockStore.restoreSecretsIfMissing(appContext, userId, current) ?: return null
        save(userId, restored, syncBackup = false)
        return restored
    }

    fun getLastAutoDispatchTimestamp(userId: String, accountSlot: Int = 1): Long {
        val key = if (accountSlot == 2) "${userId}_last_auto_dispatch_ms_2" else "${userId}_last_auto_dispatch_ms"
        return prefs.getLong(key, 0L)
    }

    fun setLastAutoDispatchTimestamp(userId: String, timestampMillis: Long, accountSlot: Int = 1) {
        val key = if (accountSlot == 2) "${userId}_last_auto_dispatch_ms_2" else "${userId}_last_auto_dispatch_ms"
        prefs.edit {
            putLong(key, timestampMillis)
        }
    }

    fun loadDiscoverySettings(userId: String): ShopeeDiscoverySettings {
        if (userId.isBlank()) return ShopeeDiscoverySettings()
        return ShopeeDiscoverySettings(
            enabled = prefs.getBoolean("${userId}_auto_discover_enabled", false),
            keyword = prefs.getString("${userId}_auto_discover_keyword", "").orEmpty(),
            keyword2 = prefs.getString("${userId}_auto_discover_keyword_2", "").orEmpty(),
            sortMode = ShopeeDiscoverySort.fromRaw(
                prefs.getString("${userId}_auto_discover_sort", ShopeeDiscoverySort.TOP_SALES.name)
            )
        )
    }

    fun saveDiscoverySettings(userId: String, settings: ShopeeDiscoverySettings) {
        if (userId.isBlank()) return
        prefs.edit {
            putBoolean("${userId}_auto_discover_enabled", settings.enabled)
            putString("${userId}_auto_discover_keyword", settings.keyword.trim().take(80))
            putString("${userId}_auto_discover_keyword_2", settings.keyword2.trim().take(80))
            putString("${userId}_auto_discover_sort", settings.sortMode.name)
        }
    }

    private fun getOrCreateKey(): SecretKey? {
        return try {
            val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
            val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
            if (existing != null) return existing

            val keyGenerator = KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_AES,
                KEYSTORE_PROVIDER
            )
            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            keyGenerator.init(spec)
            keyGenerator.generateKey()
        } catch (_: Exception) {
            null
        }
    }

    private fun encryptValue(plainText: String): String {
        if (plainText.isEmpty()) return ""
        val key = getOrCreateKey() ?: return ""
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            val cipherBytes = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
            val combined = ByteArray(iv.size + cipherBytes.size)
            System.arraycopy(iv, 0, combined, 0, iv.size)
            System.arraycopy(cipherBytes, 0, combined, iv.size, cipherBytes.size)
            ENC_PREFIX + Base64.encodeToString(combined, Base64.NO_WRAP)
        } catch (_: Exception) {
            ""
        }
    }

    private fun decryptOrFallback(storedValue: String): String {
        if (storedValue.isEmpty()) return ""
        if (!storedValue.startsWith(ENC_PREFIX)) {
            return storedValue
        }
        val key = getOrCreateKey() ?: return ""
        return try {
            val combined = Base64.decode(storedValue.removePrefix(ENC_PREFIX), Base64.NO_WRAP)
            if (combined.size <= GCM_IV_LENGTH) return ""
            val iv = combined.copyOfRange(0, GCM_IV_LENGTH)
            val cipherBytes = combined.copyOfRange(GCM_IV_LENGTH, combined.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
        } catch (_: Exception) {
            ""
        }
    }
}
