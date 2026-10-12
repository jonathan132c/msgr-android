package app.msgr.android

import android.content.Context
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isNotEnabled
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.privacy.AppLockController
import app.msgr.android.privacy.DeviceAuthenticator
import app.msgr.android.ui.privacy.PrivacyTags
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-3.8-ANDROID: the app-lock view re-checks whether the device can authenticate each time the activity resumes.
 * A user told to "set a screen lock" who does so and comes back must find "Unlock" enabled, without a cold start.
 * MSGR-11.15-ANDROID: while it cannot, the view says how to unlock msgr and offers "Open device settings" (not tapped
 * here — it leaves the app), which goes away once the device can authenticate.
 */
@RunWith(AndroidJUnit4::class)
class AppLockAvailabilityTest {
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(SeededCredentialsRule())
            .around(FreshMsgrDbRule())
            .around(AppLockRule(authenticates = false))
            .around(compose)

    /** A prompt that never authenticates, whose availability the test flips. */
    private class SwitchableAuthenticator : DeviceAuthenticator {
        @Volatile var available = false

        override fun authenticate(
            activity: androidx.fragment.app.FragmentActivity,
            title: String,
            onResult: (Boolean) -> Unit,
        ) = onResult(false)

        override fun isAvailable(context: Context): Boolean = available
    }

    @Test
    fun unlockReEnablesWhenAScreenLockIsSetAndTheAppResumes() {
        val auth = SwitchableAuthenticator()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            compose.awaitNode(heading("Chats"))
            AppLockController.authenticator = auth
            scenario.onActivity { AppLockController.lock.lockNow() }
            compose.awaitNode(heading("msgr is locked"))
            compose.awaitNode(hasTestTag(PrivacyTags.LOCK_UNLOCK) and isNotEnabled())
            compose.awaitNode(hasText(UNAVAILABLE_COPY))
            compose.awaitNode(hasTestTag(PrivacyTags.LOCK_SETTINGS) and hasText("Open device settings"))

            // The user sets a screen lock in device settings and returns: pause, then resume.
            auth.available = true
            scenario.moveToState(Lifecycle.State.STARTED)
            scenario.moveToState(Lifecycle.State.RESUMED)
            compose.awaitNode(hasTestTag(PrivacyTags.LOCK_UNLOCK) and isEnabled())
            compose.waitUntil(ASYNC_TIMEOUT_MS) {
                compose.onAllNodes(hasTestTag(PrivacyTags.LOCK_SETTINGS)).fetchSemanticsNodes().isEmpty()
            }
        }
    }

    private companion object {
        const val UNAVAILABLE_COPY = "This device has no screen lock. Set one in your device settings to unlock msgr."
    }
}
