package com.example.auth

import android.content.Context
import android.util.Log
import com.example.data.model.SecretCredentials
import com.example.data.model.WebhookProvider
import com.google.android.gms.auth.blockstore.Blockstore
import com.google.android.gms.auth.blockstore.DeleteBytesRequest
import com.google.android.gms.auth.blockstore.RetrieveBytesRequest
import com.google.android.gms.auth.blockstore.StoreBytesData
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

private const val TAG = "AuthBlockStore"

object AuthBlockStore {
    private const val BLOCKSTORE_KEY_ACCOUNT = "com.aistudio.afiliabot.saved_account_v1"
    private const val BLOCKSTORE_KEY_SECRETS = "com.aistudio.afiliabot.secrets_v1"
    private const val FIELD_REMEMBER = "rememberAccount"
    private const val FIELD_EMAIL = "email"
    private const val FIELD_NAME = "name"
    private const val FIELD_ACCOUNTS = "accounts"
    private const val FIELD_BG_MODE = "loginBgMode"
    private const val IO_TIMEOUT_MS = 6000L

    private val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun saveAsync(
        context: Context,
        name: String?,
        email: String?,
        loginBgMode: LoginBackgroundMode = AuthPreferences.getLoginBackgroundMode(context)
    ) {
        val appContext = context.applicationContext
        val accounts = AuthPreferences.getSavedAccounts(appContext)
        val cleanEmail = email.orEmpty().trim()
        val cleanName = name.orEmpty().trim()
        val effectiveAccounts = if (cleanEmail.isNotBlank()) {
            listOf(SavedGoogleAccount(name = cleanName, email = cleanEmail)) +
                accounts.filterNot { it.email.equals(cleanEmail, ignoreCase = true) }
        } else {
            accounts
        }
        if (effectiveAccounts.isEmpty()) return
        backgroundScope.launch {
            withContext(NonCancellable) {
                saveSavedAccounts(
                    context = appContext,
                    accounts = effectiveAccounts,
                    rememberAccount = true,
                    loginBgMode = loginBgMode
                )
            }
        }
    }

    fun saveAccountsAsync(
        context: Context,
        accounts: List<SavedGoogleAccount>,
        loginBgMode: LoginBackgroundMode = AuthPreferences.getLoginBackgroundMode(context)
    ) {
        val appContext = context.applicationContext
        backgroundScope.launch {
            withContext(NonCancellable) {
                saveSavedAccounts(
                    context = appContext,
                    accounts = accounts,
                    rememberAccount = accounts.isNotEmpty() && AuthPreferences.isRememberAccountEnabled(appContext),
                    loginBgMode = loginBgMode
                )
            }
        }
    }

    fun clearAsync(context: Context) {
        val appContext = context.applicationContext
        backgroundScope.launch {
            withContext(NonCancellable) {
                clearSavedAccount(appContext)
            }
        }
    }

    suspend fun saveSavedAccount(
        context: Context,
        name: String?,
        email: String?,
        rememberAccount: Boolean,
        loginBgMode: LoginBackgroundMode = AuthPreferences.getLoginBackgroundMode(context)
    ) {
        val cleanEmail = email.orEmpty().trim()
        val cleanName = name.orEmpty().trim()
        val accounts = if (cleanEmail.isBlank()) {
            emptyList()
        } else {
            listOf(SavedGoogleAccount(name = cleanName, email = cleanEmail)) +
                AuthPreferences.getSavedAccounts(context)
                    .filterNot { it.email.equals(cleanEmail, ignoreCase = true) }
        }
        saveSavedAccounts(
            context = context,
            accounts = accounts,
            rememberAccount = rememberAccount,
            loginBgMode = loginBgMode
        )
    }

    suspend fun saveSavedAccounts(
        context: Context,
        accounts: List<SavedGoogleAccount>,
        rememberAccount: Boolean,
        loginBgMode: LoginBackgroundMode? = null
    ): Unit = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val resolvedBgMode = loginBgMode ?: AuthPreferences.getLoginBackgroundMode(appContext)
        val cleanAccounts = accounts
            .mapNotNull { acc ->
                val cleanEmail = acc.email.trim()
                if (cleanEmail.isBlank()) null
                else SavedGoogleAccount(name = acc.name.trim(), email = cleanEmail)
            }
            .distinctBy { it.email.lowercase() }
            .take(10)

        if (!rememberAccount || cleanAccounts.isEmpty()) {
            clearSavedAccount(appContext)
            return@withContext
        }
        try {
            val primary = cleanAccounts.first()
            val accountsJson = JSONArray().apply {
                cleanAccounts.forEach { acc ->
                    put(
                        JSONObject().apply {
                            put(FIELD_NAME, acc.name)
                            put(FIELD_EMAIL, acc.email)
                        }
                    )
                }
            }
            val payload = JSONObject().apply {
                put(FIELD_REMEMBER, true)
                put(FIELD_EMAIL, primary.email)
                put(FIELD_NAME, primary.name)
                put(FIELD_BG_MODE, resolvedBgMode.name)
                put(FIELD_ACCOUNTS, accountsJson)
            }.toString().toByteArray(Charsets.UTF_8)

            val client = Blockstore.getClient(appContext)
            val isE2eeAvailable = withTimeoutOrNull(IO_TIMEOUT_MS) {
                runCatching { client.isEndToEndEncryptionAvailable().await() }.getOrDefault(false)
            } ?: false

            val data = StoreBytesData.Builder()
                .setKey(BLOCKSTORE_KEY_ACCOUNT)
                .setBytes(payload)
                .setShouldBackupToCloud(isE2eeAvailable)
                .build()

            withTimeoutOrNull(IO_TIMEOUT_MS) {
                client.storeBytes(data).await()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "BlockStore save skipped: ${e.javaClass.simpleName}")
        }
    }

    suspend fun restoreSavedAccountIfMissing(context: Context): SavedGoogleAccount? {
        return restoreSavedAccountsIfMissing(context).firstOrNull()
    }

    suspend fun restoreSavedAccountsIfMissing(context: Context): List<SavedGoogleAccount> =
        withContext(Dispatchers.IO) {
            val appContext = context.applicationContext
            if (AuthPreferences.hasExplicitRememberChoice(appContext) &&
                !AuthPreferences.isRememberAccountEnabled(appContext)
            ) {
                return@withContext emptyList()
            }

            val local = AuthPreferences.getSavedAccounts(appContext)
            if (local.isNotEmpty()) {
                return@withContext local
            }

            try {
                val client = Blockstore.getClient(appContext)
                val request = RetrieveBytesRequest.Builder()
                    .setKeys(listOf(BLOCKSTORE_KEY_ACCOUNT))
                    .build()

                val response = withTimeoutOrNull(IO_TIMEOUT_MS) {
                    client.retrieveBytes(request).await()
                } ?: return@withContext emptyList()

                val bytes = response.blockstoreDataMap[BLOCKSTORE_KEY_ACCOUNT]?.bytes ?: return@withContext emptyList()
                val json = JSONObject(String(bytes, Charsets.UTF_8))
                val remember = json.optBoolean(FIELD_REMEMBER, true)
                if (!remember) return@withContext emptyList()

                val restoredAccounts = mutableListOf<SavedGoogleAccount>()
                val array = json.optJSONArray(FIELD_ACCOUNTS)
                if (array != null) {
                    for (i in 0 until array.length()) {
                        val obj = array.optJSONObject(i) ?: continue
                        val email = obj.optString(FIELD_EMAIL, "").trim()
                        val name = obj.optString(FIELD_NAME, "").trim()
                        if (email.isNotBlank()) {
                            restoredAccounts.add(SavedGoogleAccount(name = name, email = email))
                        }
                    }
                }
                val legacyEmail = json.optString(FIELD_EMAIL, "").trim()
                val legacyName = json.optString(FIELD_NAME, "").trim()
                if (restoredAccounts.isEmpty() && legacyEmail.isNotBlank()) {
                    restoredAccounts.add(SavedGoogleAccount(name = legacyName, email = legacyEmail))
                }
                val unique = restoredAccounts.distinctBy { it.email.lowercase() }
                if (unique.isEmpty()) return@withContext emptyList()

                val bgModeRaw = json.optString(FIELD_BG_MODE, "")
                AuthPreferences.restoreFromExternal(
                    context = appContext,
                    accounts = unique,
                    bgModeName = bgModeRaw
                )
                unique
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "BlockStore restore skipped: ${e.javaClass.simpleName}")
                emptyList()
            }
        }

    suspend fun clearSavedAccount(context: Context) = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        try {
            val client = Blockstore.getClient(appContext)
            val request = DeleteBytesRequest.Builder()
                .setKeys(listOf(BLOCKSTORE_KEY_ACCOUNT))
                .build()
            withTimeoutOrNull(IO_TIMEOUT_MS) {
                client.deleteBytes(request).await()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "BlockStore clear skipped: ${e.javaClass.simpleName}")
        }
    }

    fun saveSecretsAsync(
        context: Context,
        userId: String,
        credentials: SecretCredentials
    ) {
        val appContext = context.applicationContext
        if (userId.isBlank()) return
        backgroundScope.launch {
            withContext(NonCancellable) {
                saveSecrets(appContext, userId, credentials)
            }
        }
    }

    suspend fun saveSecrets(
        context: Context,
        userId: String,
        credentials: SecretCredentials
    ) = withContext(Dispatchers.IO) {
        if (userId.isBlank()) return@withContext
        val appContext = context.applicationContext
        try {
            val client = Blockstore.getClient(appContext)
            val existingRoot = loadSecretsRootJson(client) ?: JSONObject()
            val userObj = JSONObject().apply {
                put("shopeeAppSecret", credentials.shopeeAppSecret.trim())
                put("shopeeAppSecret2", credentials.shopeeAppSecret2.trim())
                put("whatsappAccessToken", credentials.whatsappAccessToken.trim())
                put("webhookProvider", credentials.webhookProvider.trim())
                put("webhookInstanceId", credentials.webhookInstanceId.trim())
                put("webhookAuthToken", credentials.webhookAuthToken.trim())
            }
            existingRoot.put(userId, userObj)
            val payloadBytes = existingRoot.toString().toByteArray(Charsets.UTF_8)
            if (payloadBytes.size > 3800) {
                val trimmedRoot = JSONObject().apply { put(userId, userObj) }
                writeBlockstoreBytes(client, BLOCKSTORE_KEY_SECRETS, trimmedRoot.toString().toByteArray(Charsets.UTF_8))
            } else {
                writeBlockstoreBytes(client, BLOCKSTORE_KEY_SECRETS, payloadBytes)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "BlockStore secrets save skipped: ${e.javaClass.simpleName}")
        }
    }

    suspend fun restoreSecretsIfMissing(
        context: Context,
        userId: String,
        currentLocal: SecretCredentials
    ): SecretCredentials? = withContext(Dispatchers.IO) {
        if (userId.isBlank()) return@withContext null
        val hasAllLocal = currentLocal.shopeeAppSecret.isNotBlank() &&
            currentLocal.shopeeAppSecret2.isNotBlank() &&
            currentLocal.whatsappAccessToken.isNotBlank() &&
            currentLocal.webhookInstanceId.isNotBlank() &&
            currentLocal.webhookAuthToken.isNotBlank()
        if (hasAllLocal) return@withContext null

        try {
            val client = Blockstore.getClient(context.applicationContext)
            val root = loadSecretsRootJson(client) ?: return@withContext null
            val userObj = root.optJSONObject(userId) ?: return@withContext null
            val backup = SecretCredentials(
                shopeeAppSecret = userObj.optString("shopeeAppSecret", "").trim(),
                shopeeAppSecret2 = userObj.optString("shopeeAppSecret2", "").trim(),
                whatsappAccessToken = userObj.optString("whatsappAccessToken", "").trim(),
                webhookProvider = userObj.optString("webhookProvider", WebhookProvider.GREEN_API.name)
                    .ifBlank { WebhookProvider.GREEN_API.name },
                webhookInstanceId = userObj.optString("webhookInstanceId", "").trim(),
                webhookAuthToken = userObj.optString("webhookAuthToken", "").trim()
            )
            val merged = SecretCredentials(
                shopeeAppSecret = currentLocal.shopeeAppSecret.ifBlank { backup.shopeeAppSecret },
                shopeeAppSecret2 = currentLocal.shopeeAppSecret2.ifBlank { backup.shopeeAppSecret2 },
                whatsappAccessToken = currentLocal.whatsappAccessToken.ifBlank { backup.whatsappAccessToken },
                webhookProvider = if (currentLocal.webhookInstanceId.isBlank() &&
                    currentLocal.webhookAuthToken.isBlank() &&
                    backup.webhookProvider.isNotBlank()
                ) {
                    backup.webhookProvider
                } else {
                    currentLocal.webhookProvider
                },
                webhookInstanceId = currentLocal.webhookInstanceId.ifBlank { backup.webhookInstanceId },
                webhookAuthToken = currentLocal.webhookAuthToken.ifBlank { backup.webhookAuthToken }
            )
            if (merged != currentLocal) merged else null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "BlockStore secrets restore skipped: ${e.javaClass.simpleName}")
            null
        }
    }

    private suspend fun loadSecretsRootJson(client: com.google.android.gms.auth.blockstore.BlockstoreClient): JSONObject? {
        val request = RetrieveBytesRequest.Builder()
            .setKeys(listOf(BLOCKSTORE_KEY_SECRETS))
            .build()
        val response = withTimeoutOrNull(IO_TIMEOUT_MS) {
            client.retrieveBytes(request).await()
        } ?: return null
        val bytes = response.blockstoreDataMap[BLOCKSTORE_KEY_SECRETS]?.bytes ?: return null
        return runCatching { JSONObject(String(bytes, Charsets.UTF_8)) }.getOrNull()
    }

    private suspend fun writeBlockstoreBytes(
        client: com.google.android.gms.auth.blockstore.BlockstoreClient,
        key: String,
        bytes: ByteArray
    ) {
        val isE2eeAvailable = withTimeoutOrNull(IO_TIMEOUT_MS) {
            runCatching { client.isEndToEndEncryptionAvailable().await() }.getOrDefault(false)
        } ?: false
        val data = StoreBytesData.Builder()
            .setKey(key)
            .setBytes(bytes)
            .setShouldBackupToCloud(isE2eeAvailable)
            .build()
        withTimeoutOrNull(IO_TIMEOUT_MS) {
            client.storeBytes(data).await()
        }
    }
}
