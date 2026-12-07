package com.example.auth

import android.content.Context
import android.util.Log
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

sealed interface BiometricStatus {
    data object Ready : BiometricStatus
    data object NoneEnrolled : BiometricStatus
    data object NoHardware : BiometricStatus
    data object Unavailable : BiometricStatus
    data object Unsupported : BiometricStatus

    val isAvailable: Boolean
        get() = this is Ready

    val userMessagePt: String
        get() = when (this) {
            Ready -> "Sensor de digital disponível e ativo."
            NoneEnrolled -> "Nenhuma digital cadastrada no aparelho. Cadastre sua digital nas configurações do celular."
            NoHardware -> "Este aparelho não possui leitor de digital."
            Unavailable -> "Sensor biométrico ocupado ou temporariamente indisponível."
            Unsupported -> "Biometria não suportada neste dispositivo."
        }
}

sealed interface BiometricAuthResult {
    data object Success : BiometricAuthResult
    data object Cancelled : BiometricAuthResult
    data class Error(val code: Int, val message: String) : BiometricAuthResult
}

object BiometricHelper {
    private const val TAG = "BiometricHelper"
    val AUTHENTICATORS =
        BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.BIOMETRIC_WEAK

    fun checkBiometricStatus(context: Context): BiometricStatus {
        val manager = BiometricManager.from(context)
        return when (manager.canAuthenticate(AUTHENTICATORS)) {
            BiometricManager.BIOMETRIC_SUCCESS -> BiometricStatus.Ready
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> BiometricStatus.NoneEnrolled
            BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE -> BiometricStatus.NoHardware
            BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE -> BiometricStatus.Unavailable
            else -> BiometricStatus.Unsupported
        }
    }

    suspend fun authenticate(
        activity: FragmentActivity,
        title: String = "Entrar com a Digital",
        subtitle: String = "Achadinhos VIP",
        description: String = "Toque no sensor biométrico ou use sua digital para entrar",
        negativeButtonText: String = "Cancelar"
    ): BiometricAuthResult = suspendCancellableCoroutine { continuation ->
        val executor = ContextCompat.getMainExecutor(activity)

        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setDescription(description)
            .setNegativeButtonText(negativeButtonText)
            .setAllowedAuthenticators(AUTHENTICATORS)
            .setConfirmationRequired(false)
            .build()

        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                super.onAuthenticationSucceeded(result)
                if (continuation.isActive) {
                    continuation.resume(BiometricAuthResult.Success)
                }
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                super.onAuthenticationError(errorCode, errString)
                if (continuation.isActive) {
                    if (errorCode == BiometricPrompt.ERROR_USER_CANCELED ||
                        errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON ||
                        errorCode == BiometricPrompt.ERROR_CANCELED
                    ) {
                        continuation.resume(BiometricAuthResult.Cancelled)
                    } else {
                        Log.w(TAG, "Biometric auth error $errorCode: $errString")
                        continuation.resume(BiometricAuthResult.Error(errorCode, errString.toString()))
                    }
                }
            }

            override fun onAuthenticationFailed() {
                super.onAuthenticationFailed()
                // Called when an unrecognized fingerprint is presented; prompt dialog handles retry.
            }
        }

        val prompt = BiometricPrompt(activity, executor, callback)
        continuation.invokeOnCancellation {
            prompt.cancelAuthentication()
        }

        try {
            prompt.authenticate(promptInfo)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to launch BiometricPrompt: ${e.javaClass.simpleName}", e)
            if (continuation.isActive) {
                continuation.resume(BiometricAuthResult.Error(-1, e.localizedMessage ?: "Falha ao abrir leitor de digital."))
            }
        }
    }
}
