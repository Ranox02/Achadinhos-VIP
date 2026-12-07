package com.example.auth

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import androidx.fragment.app.FragmentActivity
import androidx.core.content.edit
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.NoCredentialException
import com.example.R
import java.io.File
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.firebase.Firebase
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

private const val TAG = "Auth"

data class SavedGoogleAccount(
    val name: String,
    val email: String
)

internal fun mergeSavedGoogleAccounts(
    primary: SavedGoogleAccount?,
    existing: List<SavedGoogleAccount>,
    maxCount: Int = 10
): List<SavedGoogleAccount> {
    val combined = buildList {
        if (primary != null && primary.email.isNotBlank()) {
            add(SavedGoogleAccount(name = primary.name.trim(), email = primary.email.trim()))
        }
        existing.forEach { acc ->
            val cleanEmail = acc.email.trim()
            if (cleanEmail.isNotBlank()) {
                add(SavedGoogleAccount(name = acc.name.trim(), email = cleanEmail))
            }
        }
    }
    return combined
        .distinctBy { it.email.lowercase() }
        .take(maxCount)
}

internal fun removeSavedGoogleAccountFromList(
    existing: List<SavedGoogleAccount>,
    emailToRemove: String
): List<SavedGoogleAccount> {
    val cleanTarget = emailToRemove.trim()
    if (cleanTarget.isBlank()) return existing
    return existing.filterNot { it.email.equals(cleanTarget, ignoreCase = true) }
}

object AuthSessionGuard {
    @Volatile
    var handledColdStart: Boolean = false

    @Volatile
    var explicitSignOutInSession: Boolean = false
}

enum class LoginBackgroundMode {
    DEFAULT_VIP,
    BLACK_SOLID,
    CUSTOM_IMAGE
}

object AuthPreferences {
    private const val PREFS_NAME = "achadinhos_auth_prefs"
    private const val KEY_REMEMBER_ACCOUNT = "remember_google_account"
    private const val KEY_BIOMETRIC_LOGIN = "biometric_login_enabled"
    private const val KEY_SAVED_NAME = "saved_google_name"
    private const val KEY_SAVED_EMAIL = "saved_google_email"
    private const val KEY_SAVED_ACCOUNTS_JSON = "saved_google_accounts_json"
    private const val KEY_LOGIN_BG_MODE = "login_bg_mode"
    private const val KEY_LOGIN_BG_VERSION = "login_bg_version"
    private const val CUSTOM_LOGIN_BG_FILENAME = "custom_login_bg.jpg"
    private const val MAX_SAVED_ACCOUNTS = 10

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun hasExplicitRememberChoice(context: Context): Boolean =
        prefs(context).contains(KEY_REMEMBER_ACCOUNT)

    fun isRememberAccountEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_REMEMBER_ACCOUNT, true)

    fun setRememberAccountEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit {
            putBoolean(KEY_REMEMBER_ACCOUNT, enabled)
        }
        if (!enabled) {
            clearSavedAccount(context, syncBlockStore = true)
        } else {
            val savedAccounts = getSavedAccounts(context)
            if (savedAccounts.isNotEmpty()) {
                AuthBlockStore.saveAccountsAsync(
                    context = context,
                    accounts = savedAccounts,
                    loginBgMode = getLoginBackgroundMode(context)
                )
            }
        }
    }

    fun isBiometricLoginEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_BIOMETRIC_LOGIN, true)

    fun setBiometricLoginEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit {
            putBoolean(KEY_BIOMETRIC_LOGIN, enabled)
        }
    }

    fun getSavedAccounts(context: Context): List<SavedGoogleAccount> {
        val p = prefs(context)
        val parsed = parseAccountsJson(p.getString(KEY_SAVED_ACCOUNTS_JSON, null))
        val legacyEmail = p.getString(KEY_SAVED_EMAIL, "").orEmpty().trim()
        val legacyName = p.getString(KEY_SAVED_NAME, "").orEmpty().trim()
        val legacyAccount = if (legacyEmail.isNotBlank()) {
            SavedGoogleAccount(name = legacyName, email = legacyEmail)
        } else {
            null
        }
        return if (parsed.isEmpty()) {
            listOfNotNull(legacyAccount)
        } else if (legacyAccount != null && parsed.none { it.email.equals(legacyAccount.email, ignoreCase = true) }) {
            mergeSavedGoogleAccounts(primary = null, existing = parsed + legacyAccount, maxCount = MAX_SAVED_ACCOUNTS)
        } else {
            parsed
        }
    }

    fun getSavedAccount(context: Context): SavedGoogleAccount? =
        getSavedAccounts(context).firstOrNull()

    fun saveAccount(context: Context, name: String?, email: String?) {
        val cleanEmail = email.orEmpty().trim()
        val cleanName = name.orEmpty().trim()
        if (cleanEmail.isBlank()) return
        val updated = mergeSavedGoogleAccounts(
            primary = SavedGoogleAccount(name = cleanName, email = cleanEmail),
            existing = getSavedAccounts(context),
            maxCount = MAX_SAVED_ACCOUNTS
        )
        persistAccounts(
            context = context,
            accounts = updated,
            markRememberEnabled = true,
            syncBlockStore = true
        )
    }

    fun removeSavedAccount(context: Context, email: String, syncBlockStore: Boolean = true) {
        val updated = removeSavedGoogleAccountFromList(getSavedAccounts(context), email)
        persistAccounts(
            context = context,
            accounts = updated,
            markRememberEnabled = false,
            syncBlockStore = syncBlockStore
        )
    }

    fun restoreFromExternal(
        context: Context,
        accounts: List<SavedGoogleAccount>,
        bgModeName: String
    ) {
        val merged = mergeSavedGoogleAccounts(
            primary = null,
            existing = getSavedAccounts(context) + accounts,
            maxCount = MAX_SAVED_ACCOUNTS
        )
        if (merged.isEmpty()) return
        val primary = merged.first()
        val p = prefs(context)
        p.edit {
            putBoolean(KEY_REMEMBER_ACCOUNT, true)
            putString(KEY_SAVED_ACCOUNTS_JSON, serializeAccountsJson(merged))
            putString(KEY_SAVED_NAME, primary.name)
            putString(KEY_SAVED_EMAIL, primary.email)
            if (!p.contains(KEY_LOGIN_BG_MODE)) {
                val canRestoreBg = bgModeName == LoginBackgroundMode.BLACK_SOLID.name ||
                    bgModeName == LoginBackgroundMode.DEFAULT_VIP.name ||
                    (bgModeName == LoginBackgroundMode.CUSTOM_IMAGE.name && getCustomLoginBackgroundFile(context).exists())
                if (canRestoreBg) {
                    putString(KEY_LOGIN_BG_MODE, bgModeName)
                }
            }
        }
    }

    fun clearSavedAccount(context: Context, syncBlockStore: Boolean = true) {
        prefs(context).edit {
            remove(KEY_SAVED_ACCOUNTS_JSON)
            remove(KEY_SAVED_NAME)
            remove(KEY_SAVED_EMAIL)
        }
        if (syncBlockStore) {
            AuthBlockStore.clearAsync(context)
        }
    }

    private fun persistAccounts(
        context: Context,
        accounts: List<SavedGoogleAccount>,
        markRememberEnabled: Boolean,
        syncBlockStore: Boolean
    ) {
        val primary = accounts.firstOrNull()
        prefs(context).edit {
            if (markRememberEnabled) {
                putBoolean(KEY_REMEMBER_ACCOUNT, true)
            }
            if (accounts.isEmpty()) {
                remove(KEY_SAVED_ACCOUNTS_JSON)
                remove(KEY_SAVED_NAME)
                remove(KEY_SAVED_EMAIL)
            } else {
                putString(KEY_SAVED_ACCOUNTS_JSON, serializeAccountsJson(accounts))
                putString(KEY_SAVED_NAME, primary?.name.orEmpty())
                putString(KEY_SAVED_EMAIL, primary?.email.orEmpty())
            }
        }
        if (syncBlockStore) {
            AuthBlockStore.saveAccountsAsync(
                context = context,
                accounts = accounts,
                loginBgMode = getLoginBackgroundMode(context)
            )
        }
    }

    private fun parseAccountsJson(raw: String?): List<SavedGoogleAccount> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val email = obj.optString("email", "").trim()
                    val name = obj.optString("name", "").trim()
                    if (email.isNotBlank()) {
                        add(SavedGoogleAccount(name = name, email = email))
                    }
                }
            }.distinctBy { it.email.lowercase() }.take(MAX_SAVED_ACCOUNTS)
        }.getOrDefault(emptyList())
    }

    private fun serializeAccountsJson(accounts: List<SavedGoogleAccount>): String {
        return JSONArray().apply {
            accounts.take(MAX_SAVED_ACCOUNTS).forEach { acc ->
                put(
                    JSONObject().apply {
                        put("name", acc.name.trim())
                        put("email", acc.email.trim())
                    }
                )
            }
        }.toString()
    }

    fun getCustomLoginBackgroundFile(context: Context): File =
        File(context.applicationContext.filesDir, CUSTOM_LOGIN_BG_FILENAME)

    fun getLoginBackgroundVersion(context: Context): Long =
        prefs(context).getLong(KEY_LOGIN_BG_VERSION, 0L)

    fun getLoginBackgroundMode(context: Context): LoginBackgroundMode {
        val raw = prefs(context).getString(KEY_LOGIN_BG_MODE, LoginBackgroundMode.DEFAULT_VIP.name)
        val parsed = LoginBackgroundMode.entries.firstOrNull { it.name == raw }
            ?: LoginBackgroundMode.DEFAULT_VIP
        return if (parsed == LoginBackgroundMode.CUSTOM_IMAGE && !getCustomLoginBackgroundFile(context).exists()) {
            LoginBackgroundMode.DEFAULT_VIP
        } else {
            parsed
        }
    }

    fun setLoginBackgroundMode(context: Context, mode: LoginBackgroundMode) {
        val nextVer = getLoginBackgroundVersion(context) + 1L
        prefs(context).edit {
            putString(KEY_LOGIN_BG_MODE, mode.name)
            putLong(KEY_LOGIN_BG_VERSION, nextVer)
        }
        if (isRememberAccountEnabled(context)) {
            val savedAccounts = getSavedAccounts(context)
            if (savedAccounts.isNotEmpty()) {
                AuthBlockStore.saveAccountsAsync(
                    context = context,
                    accounts = savedAccounts,
                    loginBgMode = mode
                )
            }
        }
    }

    fun saveCustomLoginBackground(context: Context, sourceUri: Uri): Boolean {
        val tempDest = File(context.applicationContext.filesDir, "$CUSTOM_LOGIN_BG_FILENAME.tmp")
        return try {
            val resolver = context.applicationContext.contentResolver
            val mimeType = resolver.getType(sourceUri)
            if (mimeType != null && !mimeType.startsWith("image/")) {
                Log.w(TAG, "Rejected non-image URI MIME type.")
                return false
            }
            val dest = getCustomLoginBackgroundFile(context)
            val maxBytes = 10L * 1024L * 1024L
            var copiedBytes = 0L
            resolver.openInputStream(sourceUri)?.use { input ->
                tempDest.outputStream().use { output ->
                    val buffer = ByteArray(8192)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        copiedBytes += read
                        if (copiedBytes > maxBytes) {
                            return false
                        }
                        output.write(buffer, 0, read)
                    }
                }
            } ?: return false

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(tempDest.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                Log.w(TAG, "Rejected invalid image file payload.")
                return false
            }

            if (dest.exists()) dest.delete()
            if (!tempDest.renameTo(dest)) {
                tempDest.copyTo(dest, overwrite = true)
            }
            setLoginBackgroundMode(context, LoginBackgroundMode.CUSTOM_IMAGE)
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to save custom login background: ${e.javaClass.simpleName}")
            false
        } finally {
            if (tempDest.exists()) {
                tempDest.delete()
            }
        }
    }
}

fun applyColdStartPersistencePolicy(context: Context) {
    if (AuthSessionGuard.handledColdStart) return
    AuthSessionGuard.handledColdStart = true
    if (!AuthPreferences.isRememberAccountEnabled(context) && Firebase.auth.currentUser != null) {
        Firebase.auth.signOut()
    }
}

fun attemptAutoSignIn(
    context: Context,
    credentialManager: CredentialManager,
    onAuthSuccess: () -> Unit,
    onUnauthenticated: () -> Unit,
    scope: CoroutineScope,
    onSavedAccountsRestored: (List<SavedGoogleAccount>) -> Unit = {}
) {
    if (Firebase.auth.currentUser != null) {
        onAuthSuccess()
        return
    }
    if (AuthSessionGuard.explicitSignOutInSession || !AuthPreferences.isRememberAccountEnabled(context)) {
        scope.launch {
            if (AuthPreferences.isRememberAccountEnabled(context)) {
                val restored = AuthBlockStore.restoreSavedAccountsIfMissing(context)
                if (restored.isNotEmpty()) {
                    onSavedAccountsRestored(restored)
                }
            }
            onUnauthenticated()
        }
        return
    }
    val clientId = try {
        context.getString(R.string.default_web_client_id)
    } catch (_: Exception) {
        onUnauthenticated()
        return
    }
    val googleIdOption = GetGoogleIdOption.Builder()
        .setFilterByAuthorizedAccounts(true)
        .setServerClientId(clientId)
        .setAutoSelectEnabled(true)
        .build()
    val request = GetCredentialRequest.Builder()
        .addCredentialOption(googleIdOption)
        .build()
    scope.launch {
        val restored = AuthBlockStore.restoreSavedAccountsIfMissing(context)
        if (restored.isNotEmpty()) {
            onSavedAccountsRestored(restored)
        }
        try {
            val credContext = context.findActivity() ?: context
            val cred = credentialManager.getCredential(credContext, request).credential
            if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val googleCred = GoogleIdTokenCredential.createFrom(cred.data)
                val token = googleCred.idToken
                val authResult = Firebase.auth.signInWithCredential(
                    GoogleAuthProvider.getCredential(token, null)
                ).await()
                val user = authResult.user
                val resolvedName = user?.displayName?.takeIf { it.isNotBlank() } ?: googleCred.displayName
                val resolvedEmail = user?.email?.takeIf { it.isNotBlank() }
                    ?: user?.providerData?.firstOrNull { !it.email.isNullOrBlank() }?.email
                    ?: googleCred.id
                AuthSessionGuard.explicitSignOutInSession = false
                if (AuthPreferences.isRememberAccountEnabled(context)) {
                    AuthPreferences.saveAccount(context, resolvedName, resolvedEmail)
                }
                onAuthSuccess()
            } else {
                onUnauthenticated()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: NoCredentialException) {
            onUnauthenticated()
        } catch (_: Exception) {
            onUnauthenticated()
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

tailrec fun Context.findFragmentActivity(): FragmentActivity? = when (this) {
    is FragmentActivity -> this
    is ContextWrapper -> baseContext.findFragmentActivity()
    else -> null
}


fun onGoogleSignInClicked(
    context: Context,
    credentialManager: CredentialManager,
    rememberAccount: Boolean = AuthPreferences.isRememberAccountEnabled(context),
    preferSavedAuthorizedAccount: Boolean = false,
    onAuthSuccess: () -> Unit,
    onAuthError: (String) -> Unit,
    scope: CoroutineScope,
    onAuthCancelled: () -> Unit = {}
) {
    AuthPreferences.setRememberAccountEnabled(context, rememberAccount)
    val clientId = try {
        context.getString(R.string.default_web_client_id)
    } catch (_: Exception) {
        onAuthError("Configuração de login com o Google ausente (default_web_client_id).")
        return
    }
    scope.launch {
        try {
            val activity = context.findActivity()
                ?: throw IllegalStateException("Contexto da tela necessário para fazer login.")

            val credential = if (preferSavedAuthorizedAccount) {
                val authorizedOption = GetGoogleIdOption.Builder()
                    .setFilterByAuthorizedAccounts(true)
                    .setServerClientId(clientId)
                    .setAutoSelectEnabled(true)
                    .build()
                val authorizedReq = GetCredentialRequest.Builder()
                    .addCredentialOption(authorizedOption)
                    .build()
                try {
                    credentialManager.getCredential(activity, authorizedReq).credential
                } catch (cancel: GetCredentialCancellationException) {
                    throw cancel
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: NoCredentialException) {
                    val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = clientId).build()
                    val fallbackReq = GetCredentialRequest.Builder()
                        .addCredentialOption(signInOption)
                        .build()
                    credentialManager.getCredential(activity, fallbackReq).credential
                } catch (_: Exception) {
                    val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = clientId).build()
                    val fallbackReq = GetCredentialRequest.Builder()
                        .addCredentialOption(signInOption)
                        .build()
                    credentialManager.getCredential(activity, fallbackReq).credential
                }
            } else {
                val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = clientId).build()
                val request = GetCredentialRequest.Builder()
                    .addCredentialOption(signInOption)
                    .build()
                credentialManager.getCredential(activity, request).credential
            }

            if (credential is CustomCredential && credential.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val googleCred = GoogleIdTokenCredential.createFrom(credential.data)
                val token = googleCred.idToken
                val authResult = Firebase.auth.signInWithCredential(
                    GoogleAuthProvider.getCredential(token, null)
                ).await()
                val user = authResult.user
                val resolvedName = user?.displayName?.takeIf { it.isNotBlank() } ?: googleCred.displayName
                val resolvedEmail = user?.email?.takeIf { it.isNotBlank() }
                    ?: user?.providerData?.firstOrNull { !it.email.isNullOrBlank() }?.email
                    ?: googleCred.id
                AuthSessionGuard.explicitSignOutInSession = false
                if (rememberAccount) {
                    AuthPreferences.saveAccount(context, resolvedName, resolvedEmail)
                } else {
                    AuthPreferences.clearSavedAccount(context, syncBlockStore = true)
                }
                onAuthSuccess()
            } else {
                onAuthError("Tipo de credencial inesperado.")
            }
        } catch (e: GetCredentialCancellationException) {
            Log.w(TAG, "Google Sign-In flow cancelled or dismissed: ${e.javaClass.simpleName}")
            onAuthCancelled()
        } catch (e: NoCredentialException) {
            Log.w(TAG, "No Google account credential available on device: ${e.javaClass.simpleName}")
            onAuthError("Nenhuma conta Google encontrada neste aparelho. Adicione uma conta Google nas configurações do dispositivo e tente novamente.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Google Sign-In failed: ${e.javaClass.simpleName}")
            onAuthError(e.localizedMessage ?: "Falha ao entrar com Google.")
        }
    }
}

fun removeSavedGoogleAccount(
    context: Context,
    email: String,
    credentialManager: CredentialManager,
    scope: CoroutineScope,
    onDone: () -> Unit = {}
) {
    AuthPreferences.removeSavedAccount(context, email, syncBlockStore = false)
    val remaining = AuthPreferences.getSavedAccounts(context)
    scope.launch {
        withContext(NonCancellable) {
            try {
                AuthBlockStore.saveSavedAccounts(
                    context = context,
                    accounts = remaining,
                    rememberAccount = remaining.isNotEmpty() && AuthPreferences.isRememberAccountEnabled(context),
                    loginBgMode = AuthPreferences.getLoginBackgroundMode(context)
                )
                credentialManager.clearCredentialState(ClearCredentialStateRequest())
            } catch (e: Exception) {
                Log.w(TAG, "Failed to update credential state: ${e.javaClass.simpleName}")
            } finally {
                onDone()
            }
        }
    }
}

fun signOut(
    context: Context,
    credentialManager: CredentialManager,
    scope: CoroutineScope,
    forgetSavedAccount: Boolean = false,
    clearCredentialAutoSelect: Boolean = false,
    onSignOutComplete: () -> Unit = {}
) {
    AuthSessionGuard.explicitSignOutInSession = true
    val shouldForgetStoredAccounts = forgetSavedAccount || !AuthPreferences.isRememberAccountEnabled(context)
    val shouldClearCredentialState = clearCredentialAutoSelect || shouldForgetStoredAccounts
    if (shouldForgetStoredAccounts) {
        AuthPreferences.clearSavedAccount(context, syncBlockStore = false)
    }
    scope.launch {
        withContext(NonCancellable) {
            try {
                if (shouldForgetStoredAccounts) {
                    AuthBlockStore.clearSavedAccount(context)
                }
                if (shouldClearCredentialState) {
                    credentialManager.clearCredentialState(ClearCredentialStateRequest())
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to clear credential state: ${e.javaClass.simpleName}")
            } finally {
                Firebase.auth.signOut()
                onSignOutComplete()
            }
        }
    }
}
