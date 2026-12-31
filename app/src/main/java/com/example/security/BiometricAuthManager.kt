package com.example.security

import android.content.Context
import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.example.R

enum class BiometricCapability {
    READY_BIOMETRIC_AND_CREDENTIAL,
    READY_CREDENTIAL_ONLY,
    NONE_ENROLLED,
    UNAVAILABLE
}

/**
 * Compliant Android BiometricPrompt wrapper supporting:
 * - Fingerprint & Face authentication when supported by Android hardware/enrollment
 * - Device PIN/Pattern/Password fallback via DEVICE_CREDENTIAL
 *
 * Security guarantee:
 * - Biometric authentication grants authorized access and NEVER triggers intruder recording.
 * - We never infer which authentication factor unlocked the device from generic unlock broadcasts.
 */
object BiometricAuthManager {

    fun checkCapability(context: Context): BiometricCapability {
        val manager = BiometricManager.from(context)
        val strongOrWeak = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.BIOMETRIC_WEAK
        } else {
            BiometricManager.Authenticators.BIOMETRIC_WEAK
        }

        val bioResult = manager.canAuthenticate(strongOrWeak)
        val credResult = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            manager.canAuthenticate(BiometricManager.Authenticators.DEVICE_CREDENTIAL)
        } else {
            BiometricManager.BIOMETRIC_ERROR_UNSUPPORTED
        }

        return when {
            bioResult == BiometricManager.BIOMETRIC_SUCCESS ->
                BiometricCapability.READY_BIOMETRIC_AND_CREDENTIAL
            credResult == BiometricManager.BIOMETRIC_SUCCESS ->
                BiometricCapability.READY_CREDENTIAL_ONLY
            bioResult == BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED ->
                BiometricCapability.NONE_ENROLLED
            else ->
                BiometricCapability.UNAVAILABLE
        }
    }

    fun authenticate(
        activity: FragmentActivity,
        allowDeviceCredential: Boolean,
        title: String = activity.getString(R.string.biometric_title),
        subtitle: String = activity.getString(R.string.biometric_subtitle),
        description: String = activity.getString(R.string.biometric_description),
        onSuccess: (authMethodLabel: String, isDeviceCredential: Boolean) -> Unit,
        onError: (message: String, isUserCancelled: Boolean) -> Unit
    ) {
        val executor = ContextCompat.getMainExecutor(activity)
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                super.onAuthenticationSucceeded(result)
                // Report only what Android's BiometricPrompt API reliably discloses.
                val isCredential =
                    result.authenticationType == BiometricPrompt.AUTHENTICATION_RESULT_TYPE_DEVICE_CREDENTIAL
                val label = when (result.authenticationType) {
                    BiometricPrompt.AUTHENTICATION_RESULT_TYPE_BIOMETRIC -> "Biometric (Fingerprint/Face)"
                    BiometricPrompt.AUTHENTICATION_RESULT_TYPE_DEVICE_CREDENTIAL -> "Device Credential"
                    else -> "Verified Identity"
                }
                onSuccess(label, isCredential)
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                super.onAuthenticationError(errorCode, errString)
                val cancelled = errorCode == BiometricPrompt.ERROR_USER_CANCELED ||
                    errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON ||
                    errorCode == BiometricPrompt.ERROR_CANCELED
                onError(errString.toString(), cancelled)
            }

            override fun onAuthenticationFailed() {
                super.onAuthenticationFailed()
                // Soft failure — prompt remains open for retry
            }
        }

        val prompt = BiometricPrompt(activity, executor, callback)
        val builder = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setDescription(description)

        if (allowDeviceCredential && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.BIOMETRIC_WEAK or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL
            )
        } else {
            builder.setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_WEAK or
                    BiometricManager.Authenticators.BIOMETRIC_STRONG
            )
            builder.setNegativeButtonText(activity.getString(R.string.biometric_negative))
        }

        try {
            prompt.authenticate(builder.build())
        } catch (e: Exception) {
            onError(e.localizedMessage ?: "Authentication unavailable on this device", false)
        }
    }
}
