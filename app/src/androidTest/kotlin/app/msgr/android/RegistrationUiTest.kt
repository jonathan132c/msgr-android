package app.msgr.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.nav.MsgrNavHost
import app.msgr.android.ui.onboarding.OnboardingTags
import app.msgr.android.ui.registration.RegistrationTags
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.registration.DeviceCredentials
import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpResponse
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The registration screens' reactions to server refusals, driven through the real DefaultRegistrationClient over a
 * scripted transport (so the JSON bodies are parsed exactly as in production). Waits are on the nodes themselves.
 */
@RunWith(AndroidJUnit4::class)
class RegistrationUiTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun start(
        transport: ScriptedTransport,
        persisted: MutableList<DeviceCredentials> = CopyOnWriteArrayList(),
    ) {
        val registration = fakeRegistrationDependencies(transport, persisted)
        compose.setContent { MsgrTheme { MsgrNavHost(registration = registration) } }
        compose.onNode(field(RegistrationTags.PHONE_FIELD)).performTextInput(TEST_NUMBER)
        compose.onNode(hasText("Continue")).performClick()
        compose.awaitNode(field(RegistrationTags.CODE_FIELD))
    }

    private fun enterCode() {
        compose.onNode(field(RegistrationTags.CODE_FIELD)).performTextInput("123456")
        compose.onNode(hasText("Verify")).performClick()
    }

    @Test
    fun aRateLimitedResendDisablesResendCodeAndShowsTryAgainIn() {
        val transport =
            ScriptedTransport(
                HappyRoutes.create,
                HappyRoutes.code,
                HappyRoutes.CODE to
                    HttpResponse(429, """{"error":{"code":"RATE_LIMITED","message":"m","requestId":"r"},"retryAfter":60}"""),
            )
        start(transport)

        compose.onNode(hasText("Resend code")).performClick()

        compose.awaitNode(hasTextMatching(Regex("""Try again in \d+ s""")))
        compose.onNode(hasText("Resend code")).assertIsNotEnabled()
        val codeRequests = transport.requests.count { it.method == HttpMethod.POST && it.path.endsWith("/code") }
        assertEquals("code requests sent", 2, codeRequests)
    }

    @Test
    fun aBurnedSessionReturnsToThePhoneScreenWithStartAgain() {
        start(
            ScriptedTransport(
                HappyRoutes.create,
                HappyRoutes.code,
                HappyRoutes.VERIFY to HttpResponse(410, """{"error":{"code":"SESSION_BURNED","message":"m","requestId":"r"}}"""),
            ),
        )

        enterCode()

        compose.awaitNode(hasText("Too many attempts. Start again."))
        compose.onNode(hasText("Too many attempts. Start again.")).assertIsDisplayed()
        compose.onNode(heading("Your phone number")).assertIsDisplayed()
        compose.onNode(field(RegistrationTags.PHONE_FIELD)).assertIsDisplayed()
    }

    @Test
    fun aRegistrationLockShowsTheRemainingTimeAndAWrongPinKeepsTheUserThere() {
        // 1 day + 2 h 30 min, rounded up to 3 hours; the retry answers 2 h exactly.
        val first = 86_400_000L + 9_000_000L
        val locked = { ms: Long -> HttpResponse(423, """{"error":{"code":"REGISTRATION_LOCKED","message":"m","requestId":"r"},"timeRemaining":$ms}""") }
        val transport =
            ScriptedTransport(
                HappyRoutes.create,
                HappyRoutes.code,
                HappyRoutes.verify,
                HappyRoutes.REGISTER to locked(first),
                HappyRoutes.REGISTER to locked(7_200_000L),
            )
        start(transport)
        enterCode()

        compose.awaitNode(heading("This number has a registration lock"))
        compose.onNode(hasText("1 day and 3 hours", substring = true)).assertIsDisplayed()

        compose.onNode(field(RegistrationTags.PIN_FIELD)).performTextInput("1234")
        compose.onNode(hasText("Unlock")).performClick()

        compose.awaitNode(hasText("Wrong PIN"))
        compose.onNode(hasText("0 days and 2 hours", substring = true)).assertIsDisplayed()
        val retry = transport.requests.last { it.path == "/registration" }.jsonBody.orEmpty()
        assertEquals("retry body: $retry", true, retry.contains(""""registrationLock":{"pin":"1234"}"""))
    }

    @Test
    fun aFailedUnlockAfterAWrongPinShowsTheNewErrorInsteadOfWrongPin() {
        val locked = HttpResponse(423, """{"error":{"code":"REGISTRATION_LOCKED","message":"m","requestId":"r"},"timeRemaining":7200000}""")
        start(
            ScriptedTransport(
                HappyRoutes.create,
                HappyRoutes.code,
                HappyRoutes.verify,
                HappyRoutes.REGISTER to locked,
                HappyRoutes.REGISTER to locked,
                HappyRoutes.REGISTER to HttpResponse(500, "{}"),
            ),
        )
        enterCode()
        compose.awaitNode(heading("This number has a registration lock"))
        compose.onNode(field(RegistrationTags.PIN_FIELD)).performTextInput("1234")
        compose.onNode(hasText("Unlock")).performClick()
        compose.awaitNode(hasText("Wrong PIN"))
        // "Wrong PIN" is published inside the request; Unlock re-enables only once busy clears after it.
        compose.awaitNode(hasText("Unlock") and isEnabled())

        compose.onNode(hasText("Unlock")).performClick()

        compose.awaitNode(hasText("Something went wrong. Try again."))
        compose.onNode(hasText("Wrong PIN")).assertDoesNotExist()
    }

    @Test
    fun aRateLimitedUnlockShowsTryAgainInAndDisablesUnlock() {
        val locked = HttpResponse(423, """{"error":{"code":"REGISTRATION_LOCKED","message":"m","requestId":"r"},"timeRemaining":7200000}""")
        start(
            ScriptedTransport(
                HappyRoutes.create,
                HappyRoutes.code,
                HappyRoutes.verify,
                HappyRoutes.REGISTER to locked,
                HappyRoutes.REGISTER to
                    HttpResponse(429, """{"error":{"code":"RATE_LIMITED","message":"m","requestId":"r"},"retryAfter":60}"""),
            ),
        )
        enterCode()
        compose.awaitNode(heading("This number has a registration lock"))
        compose.onNode(field(RegistrationTags.PIN_FIELD)).performTextInput("1234")

        compose.onNode(hasText("Unlock")).performClick()

        compose.awaitNode(hasTextMatching(Regex("""Try again in \d+ s""")))
        compose.onNode(hasText("Unlock")).assertIsNotEnabled()
    }

    @Test
    fun retryingAFailedRegistrationDoesNotResendVerifyAndKeepsTheSession() {
        val transport = verifiedThenRegisterFails()
        val persisted = CopyOnWriteArrayList<DeviceCredentials>()
        start(transport, persisted)
        enterCode()
        compose.awaitNode(hasText("Something went wrong. Try again."))

        compose.onNode(hasText("Verify")).performClick()

        compose.skipRestoreOffer()
        // MSGR-3.17-ANDROID: a new registration with no username lands on onboarding's username step.
        compose.awaitNode(hasTestTag(OnboardingTags.USERNAME_STEP))
        assertEquals("credentials persisted", 1, persisted.size)
        assertEquals("verify requests sent", 1, transport.requests.count { it.path.endsWith("/verify") })
    }

    @Test
    fun aVerifiedSessionHidesResendCodeSoItCannotDropTheSession() {
        val transport = verifiedThenRegisterFails()
        start(transport)
        enterCode()
        compose.awaitNode(hasText("Something went wrong. Try again."))

        compose.onNode(hasText("Resend code")).assertDoesNotExist()
        compose.onNode(field(RegistrationTags.CODE_FIELD)).assertIsDisplayed()
        val codeRequests = transport.requests.count { it.method == HttpMethod.POST && it.path.endsWith("/code") }
        assertEquals("code requests sent", 1, codeRequests)
    }

    /** PUT /verify succeeds once and answers 409 SESSION_VERIFIED to any repeat; the first POST /registration fails. */
    private fun verifiedThenRegisterFails(): ScriptedTransport {
        val sessionVerified =
            HttpResponse(409, """{"error":{"code":"SESSION_VERIFIED","message":"m","requestId":"r"}}""")
        return ScriptedTransport(
            HappyRoutes.create,
            HappyRoutes.code,
            HappyRoutes.CODE to sessionVerified,
            HappyRoutes.verify,
            HappyRoutes.VERIFY to sessionVerified,
            HappyRoutes.REGISTER to HttpResponse(500, "{}"),
            HappyRoutes.register,
        )
    }
}
