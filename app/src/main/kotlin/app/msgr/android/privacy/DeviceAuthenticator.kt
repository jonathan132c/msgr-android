package app.msgr.android.privacy

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricManager.BIOMETRIC_SUCCESS
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import app.msgr.android.R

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
 * How [BiometricDeviceAuthenticator] proves the device owner on this device: always a Class 3 (strong) biometric
 * or the device credential (PIN, pattern, password), never a Class 2 (weak) biometric.
 */
enum class AuthRoute {
    /** One BiometricPrompt allowing BIOMETRIC_STRONG | DEVICE_CREDENTIAL (API 26-27 and 30+). */
    STRONG_OR_CREDENTIAL_PROMPT,

    /**
     * API 28-29 with a strong biometric enrolled: a BIOMETRIC_STRONG-only prompt whose negative button falls back
     * to the device credential.
     */
    STRONG_PROMPT_THEN_CREDENTIAL,

    /** API 28-29 without a strong biometric: the device credential alone (KeyguardManager confirm-credential). */
    CREDENTIAL_ONLY,

    /** Nothing that meets the bar is set up (no screen lock); app lock cannot authenticate. */
    UNAVAILABLE,
}

/**
 * Picks the [AuthRoute] (MSGR-11.15-ANDROID). Pure so the API-level split unit-tests on the JVM. androidx.biometric
 * 1.1.0 (AuthenticatorUtils.isSupportedCombination) rejects BIOMETRIC_STRONG | DEVICE_CREDENTIAL and DEVICE_CREDENTIAL
 * alone on API 28-29, so those two levels split the combination into its halves instead of widening to
 * BIOMETRIC_WEAK, which let API 29 face unlock (Class 2) open the app lock.
 *
 * [strongOrCredentialReady] is canAuthenticate(BIOMETRIC_STRONG | DEVICE_CREDENTIAL) (only consulted off 28-29),
 * [strongBiometricReady] canAuthenticate(BIOMETRIC_STRONG), [deviceSecure] KeyguardManager.isDeviceSecure.
 */
fun authRoute(
    sdkInt: Int,
    strongOrCredentialReady: Boolean,
    strongBiometricReady: Boolean,
    deviceSecure: Boolean,
): AuthRoute = if (sdkInt == API_P || sdkInt == API_Q) {
    when {
        strongBiometricReady -> AuthRoute.STRONG_PROMPT_THEN_CREDENTIAL
        deviceSecure -> AuthRoute.CREDENTIAL_ONLY
        else -> AuthRoute.UNAVAILABLE
    }
} else if (strongOrCredentialReady) {
    AuthRoute.STRONG_OR_CREDENTIAL_PROMPT
} else {
    AuthRoute.UNAVAILABLE
}

/** Build.VERSION_CODES.P / Q as literals, so [authRoute] has no android.jar reference a JVM test would trip on. */
private const val API_P = 28
private const val API_Q = 29

/**
 * The production [DeviceAuthenticator]: androidx BiometricPrompt allowing a strong biometric OR the device
 * credential (PIN, pattern, password), so a device without a fingerprint sensor can still use app lock. On API
 * 28-29, where androidx.biometric cannot combine the two in one prompt, [authRoute] splits them: a strong-only
 * prompt with a "Use PIN, pattern or password" button, or the confirm-credential screen alone.
 */
object BiometricDeviceAuthenticator : DeviceAuthenticator {
    private fun route(context: Context): AuthRoute {
        val biometrics = BiometricManager.from(context)
        val sdkInt = Build.VERSION.SDK_INT
        val onSplitLevel = sdkInt == Build.VERSION_CODES.P || sdkInt == Build.VERSION_CODES.Q
        // Asking androidx for the combination on 28-29 only reports an unsupported-combination error.
        val strongOrCredentialReady =
            !onSplitLevel && biometrics.canAuthenticate(BIOMETRIC_STRONG or DEVICE_CREDENTIAL) == BIOMETRIC_SUCCESS
        val strongBiometricReady = onSplitLevel && biometrics.canAuthenticate(BIOMETRIC_STRONG) == BIOMETRIC_SUCCESS
        return authRoute(
            sdkInt = sdkInt,
            strongOrCredentialReady = strongOrCredentialReady,
            strongBiometricReady = strongBiometricReady,
            deviceSecure = context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true,
        )
    }

    override fun isAvailable(context: Context): Boolean = route(context) != AuthRoute.UNAVAILABLE

    override fun authenticate(
        activity: FragmentActivity,
        title: String,
        onResult: (Boolean) -> Unit,
    ) {
        when (route(activity)) {
            AuthRoute.UNAVAILABLE -> onResult(false)
            AuthRoute.CREDENTIAL_ONLY -> confirmCredential(activity, title, onResult)
            AuthRoute.STRONG_OR_CREDENTIAL_PROMPT -> {
                // No setNegativeButtonText: it is forbidden while DEVICE_CREDENTIAL is allowed (the credential is
                // the fallback the user cancels to).
                val info =
                    BiometricPrompt.PromptInfo
                        .Builder()
                        .setTitle(title)
                        .setAllowedAuthenticators(BIOMETRIC_STRONG or DEVICE_CREDENTIAL)
                        .build()
                prompt(activity, onResult, onNegative = { onResult(false) }).authenticate(info)
            }
            AuthRoute.STRONG_PROMPT_THEN_CREDENTIAL -> {
                // BIOMETRIC_STRONG alone requires a negative button; it is the way to the device credential, so a
                // user whose fingerprint is not recognised still gets the PIN/pattern fallback.
                val info =
                    BiometricPrompt.PromptInfo
                        .Builder()
                        .setTitle(title)
                        .setAllowedAuthenticators(BIOMETRIC_STRONG)
                        .setNegativeButtonText(activity.getString(R.string.app_lock_use_device_credential))
                        .build()
                prompt(activity, onResult, onNegative = { confirmCredential(activity, title, onResult) })
                    .authenticate(info)
            }
        }
    }

    private fun prompt(
        activity: FragmentActivity,
        onResult: (Boolean) -> Unit,
        onNegative: () -> Unit,
    ): BiometricPrompt {
        val callback =
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onResult(true)

                // Covers cancel, lockout and "no credential"; a single failed attempt (onAuthenticationFailed) keeps
                // the prompt open, so it is deliberately not reported. The negative button is its own route.
                override fun onAuthenticationError(
                    errorCode: Int,
                    errString: CharSequence,
                ) = if (errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON) onNegative() else onResult(false)
            }
        return BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), callback)
    }

    /**
     * The device credential alone on API 28-29, where androidx.biometric 1.1.0 cannot prompt for DEVICE_CREDENTIAL
     * without a biometric. Registered on the activity's result registry without a lifecycle owner (legal at any time,
     * unlike registerForActivityResult) and unregistered as soon as the one result arrives.
     */
    private fun confirmCredential(
        activity: FragmentActivity,
        title: String,
        onResult: (Boolean) -> Unit,
    ) {
        val keyguard = activity.getSystemService(KeyguardManager::class.java)

        // Deprecated from API 29 in favour of BiometricPrompt's DEVICE_CREDENTIAL, which is exactly the combination
        // androidx.biometric refuses on 28-29; this branch only runs there.
        @Suppress("DEPRECATION")
        val intent = keyguard?.createConfirmDeviceCredentialIntent(title, null)
        if (intent == null) {
            onResult(false)
            return
        }
        lateinit var launcher: ActivityResultLauncher<Intent>
        launcher =
            activity.activityResultRegistry.register(
                "msgr.appLock.confirmCredential",
                ActivityResultContracts.StartActivityForResult(),
            ) { result ->
                launcher.unregister()
                onResult(result.resultCode == Activity.RESULT_OK)
            }
        launcher.launch(intent)
    }
}
