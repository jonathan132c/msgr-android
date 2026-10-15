package app.msgr.android

import android.app.Activity
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.nav.MsgrNavHost
import app.msgr.android.ui.registration.RegistrationTags
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.registration.HttpResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

private fun Activity.secureFlagSet(): Boolean = (window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0

/** FLAG_SECURE is on while the phone, code and PIN screens show, and off once the chat shell is reached. */
@RunWith(AndroidJUnit4::class)
class FlagSecureTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun ComposeTestRule.secure(activity: Activity): Boolean {
        var set = false
        runOnUiThread { set = activity.secureFlagSet() }
        return set
    }

    @Test
    fun phoneCodeAndPinScreensAreSecureAndTheShellAfterRegistrationIsNot() {
        val activity = compose.activity
        val transport =
            ScriptedTransport(
                HappyRoutes.create,
                HappyRoutes.code,
                HappyRoutes.verify,
                HappyRoutes.REGISTER to
                    HttpResponse(423, """{"error":{"code":"REGISTRATION_LOCKED","message":"m","requestId":"r"},"timeRemaining":86400000}"""),
                HappyRoutes.register,
            )
        compose.setContent { MsgrTheme { MsgrNavHost(registration = fakeRegistrationDependencies(transport)) } }

        compose.awaitNode(heading("Your phone number"))
        assertTrue("phone screen: FLAG_SECURE not set", compose.secure(activity))

        compose.onNode(field(RegistrationTags.PHONE_FIELD)).performTextInput(TEST_NUMBER)
        compose.onNode(hasText("Continue")).performClick()
        compose.awaitNode(heading("Enter the code"))
        assertTrue("code screen: FLAG_SECURE not set", compose.secure(activity))

        compose.onNode(field(RegistrationTags.CODE_FIELD)).performTextInput("123456")
        compose.onNode(hasText("Verify")).performClick()
        compose.awaitNode(heading("This number has a registration lock"))
        assertTrue("PIN screen: FLAG_SECURE not set", compose.secure(activity))

        compose.onNode(field(RegistrationTags.PIN_FIELD)).performTextInput("1234")
        compose.onNode(hasText("Unlock")).performClick()
        // MSGR-9.2-ANDROID: the restore offer (where a recovery key is typed) is secure too.
        compose.awaitNode(heading("Restore from backup"))
        assertTrue("restore offer: FLAG_SECURE not set", compose.secure(activity))
        compose.skipRestoreOffer()
        compose.awaitNode(heading("Chats"))
        // The registration screens leave the composition after the transition; wait for that, bounded.
        compose.waitUntil(ASYNC_TIMEOUT_MS) { !compose.secure(activity) }
        assertEquals("shell after registration: FLAG_SECURE still set", false, compose.secure(activity))
    }
}

/**
 * With a stored credential the app opens straight on the chat shell, and with block_screenshots off the shell settles
 * on no FLAG_SECURE. The shell is secure until block_screenshots has been read (MSGR-11.15-ANDROID), so the flag may be
 * set for the first frames: the assertion waits for it to clear, bounded.
 */
@RunWith(AndroidJUnit4::class)
class FlagSecureRegisteredTest {
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(SeededCredentialsRule()).around(compose)

    @Test
    fun theShellOfARegisteredDeviceIsNotSecure() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            compose.awaitNode(heading("Chats"))
            val notSecure = {
                var secure = true
                scenario.onActivity { secure = it.secureFlagSet() }
                !secure
            }
            compose.waitUntil(ASYNC_TIMEOUT_MS) { notSecure() }
            assertEquals("registered launch: FLAG_SECURE set on the shell", true, notSecure())
        }
    }
}
