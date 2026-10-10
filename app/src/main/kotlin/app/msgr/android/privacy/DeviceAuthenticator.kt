package app.msgr.android.privacy

import android.content.Context
import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

/**
 * Asks the user to prove they are the device owner (MSGR-3.8-ANDROID): the app lock's unlock, and the confirmation
 * that flipping the App lock switch requires. A seam so instrumented tests swap in a fake that answers at once.
 */
fun interface DeviceAuthenticator {
    /** Shows the prompt titled [title] over [activity]; [onResult] gets true on success, false on error or cancel. */
    fun authenticate(
        activity: FragmentActivity,
        title: String,
        onResult: (Boolean) -> Unit,
    )

    /** False when this device cannot authenticate at all (no screen lock or biometric enrolled). */
    fun isAvailable(context: Context): Boolean = true
}

/**
 * The production [DeviceAuthenticator]: androidx BiometricPrompt allowing a strong biometric OR the device
 * credential (PIN, pattern, password), so a device without a fingerprint sensor can still use app lock.
 */
object BiometricDeviceAuthenticator : DeviceAuthenticator {
    /** The authenticators to allow on this API level. */
    private val authenticators: Int
        get() =
            if (Build.VERSION.SDK_INT == Build.VERSION_CODES.P || Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) {
                // androidx.biometric documents BIOMETRIC_STRONG | DEVICE_CREDENTIAL as unsupported on API 28-29
                // (canAuthenticate reports an error there), so those two levels fall back to BIOMETRIC_WEAK.
                BIOMETRIC_WEAK or DEVICE_CREDENTIAL
            } else {
                BIOMETRIC_STRONG or DEVICE_CREDENTIAL
            }

    override fun isAvailable(context: Context): Boolean {
        val status = BiometricManager.from(context).canAuthenticate(authenticators)
        return status == BiometricManager.BIOMETRIC_SUCCESS
    }

    override fun authenticate(
        activity: FragmentActivity,
        title: String,
        onResult: (Boolean) -> Unit,
    ) {
        if (!isAvailable(activity)) {
            onResult(false)
            return
        }
        val callback =
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onResult(true)

                // Covers cancel, lockout and "no credential"; a single failed attempt (onAuthenticationFailed) keeps
                // the prompt open, so it is deliberately not reported.
                override fun onAuthenticationError(
                    errorCode: Int,
                    errString: CharSequence,
                ) = onResult(false)
            }
        // No setNegativeButtonText: it is forbidden while DEVICE_CREDENTIAL is allowed (the credential is the
        // fallback the user cancels to).
        val info =
            BiometricPrompt.PromptInfo
                .Builder()
                .setTitle(title)
                .setAllowedAuthenticators(authenticators)
                .build()
        BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), callback).authenticate(info)
    }
}
