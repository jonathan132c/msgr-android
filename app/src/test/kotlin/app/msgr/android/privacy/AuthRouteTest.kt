package app.msgr.android.privacy

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * MSGR-11.15-ANDROID: app lock never accepts a Class 2 (weak) biometric. On API 28-29, where androidx.biometric
 * cannot combine BIOMETRIC_STRONG with DEVICE_CREDENTIAL, the route splits the two instead of widening to WEAK.
 */
class AuthRouteTest {
    @Test
    fun `API 28 and 29 with a strong biometric prompt strong-only with a credential fallback`() {
        for (sdk in listOf(28, 29)) {
            val route = authRoute(
                sdk,
                strongOrCredentialReady = false,
                strongBiometricReady = true,
                deviceSecure = true,
            )
            assertEquals(AuthRoute.STRONG_PROMPT_THEN_CREDENTIAL, route, "sdk $sdk: $route")
        }
    }

    @Test
    fun `API 28 and 29 with only a weak biometric or none fall back to the device credential alone`() {
        for (sdk in listOf(28, 29)) {
            val route = authRoute(
                sdk,
                strongOrCredentialReady = true,
                strongBiometricReady = false,
                deviceSecure = true,
            )
            assertEquals(AuthRoute.CREDENTIAL_ONLY, route, "sdk $sdk: $route")
        }
    }

    @Test
    fun `API 28 and 29 with no screen lock and no strong biometric are unavailable`() {
        for (sdk in listOf(28, 29)) {
            val route = authRoute(
                sdk,
                strongOrCredentialReady = true,
                strongBiometricReady = false,
                deviceSecure = false,
            )
            assertEquals(AuthRoute.UNAVAILABLE, route, "sdk $sdk: $route")
        }
    }

    @Test
    fun `other API levels use the single strong-or-credential prompt when it can authenticate`() {
        for (sdk in listOf(26, 27, 30, 34, 35)) {
            val ready = authRoute(
                sdk,
                strongOrCredentialReady = true,
                strongBiometricReady = false,
                deviceSecure = true,
            )
            assertEquals(AuthRoute.STRONG_OR_CREDENTIAL_PROMPT, ready, "sdk $sdk ready: $ready")
            val notReady = authRoute(
                sdk,
                strongOrCredentialReady = false,
                strongBiometricReady = true,
                deviceSecure = true,
            )
            assertEquals(AuthRoute.UNAVAILABLE, notReady, "sdk $sdk not ready: $notReady")
        }
    }
}
