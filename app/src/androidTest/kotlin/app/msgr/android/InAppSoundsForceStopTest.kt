package app.msgr.android

import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isOff
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.device.MsgrSettingsStore
import app.msgr.android.messaging.Messaging
import app.msgr.android.notify.MessageSounds
import app.msgr.android.ui.privacy.PrivacyTags
import app.msgr.core.registration.DeviceCredentials
import app.msgr.core.settings.SettingKeys
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-20.4-ANDROID AC1's "killed and relaunched" over a REAL `am force-stop` (InAppSoundsSettingTest proves the fresh
 * default and the reopened msgr.db in one process, where MessageSounds' follower and every other static survive).
 * scripts/device/force_stop_relaunch.py drives the halves from the host, `am force-stop app.msgr.android` between:
 *
 * 1. `stage` — a registered, onboarded account on a fresh install (msgr.db deleted, no in_app_sounds row) opens Privacy,
 *    sees In-app sounds on, turns it off, waits for the stored row "false" and the switch drawn off from it, publishes
 *    its pid, then holds Privacy open until the host force-stops this very process. Nothing is cleared.
 * 2. `verify` — in the new process (a different pid): msgr.db's stored row is still "false", Privacy draws the switch
 *    off, and once this process's messaging runtime is built the live gate the tones read (MessageSounds.inAppSoundsOn,
 *    which starts out on with no follower) reads off.
 *
 * Each half runs only under `-e msgr.forceStop <half>`; the gate's ordinary instrumented phase skips both. Both relays
 * are local TLS servers answering 404, so no real host is reached; every wait is on a node, row or value, bounded.
 */
@RunWith(AndroidJUnit4::class)
class InAppSoundsForceStopTest {
    private val compose = forceStopComposeRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(ForceStopPhaseRule())
            .around(CleanupAfterVerifyRule(pidFile()))
            .around(PhaseRelayRule(stage = TlsRegistrationServer(emptyMap()), verify = TlsRegistrationServer(emptyMap())))
            .around(AppLockRule())
            .around(compose)

    private val inAppSounds: SemanticsMatcher = hasTestTag(PrivacyTags.IN_APP_SOUNDS)

    private fun await(
        signal: String,
        matcher: SemanticsMatcher,
    ) {
        try {
            compose.awaitNode(matcher)
        } catch (timeout: ComposeTimeoutException) {
            throw AssertionError("$signal not shown within $ASYNC_TIMEOUT_MS ms", timeout)
        }
    }

    /** msgr.db's stored in_app_sounds row, or null while none was ever written. */
    private fun storedRow(): String? = runBlocking { msgrDb().settings.values.first()[SettingKeys.IN_APP_SOUNDS] }

    @Test
    fun stage() {
        credentialStore().clear()
        credentialStore().save(
            DeviceCredentials(SERVED_ACI, 1, "seeded-device-password"),
            seededIdentity.serialize(),
            4242,
        )
        check(credentialStore().markOnboardingComplete()) { "onboarding flag not committed" }
        MsgrSettingsStore.get(targetContext()).clearForTest()
        runBlocking { withContext(MsgrDb.dispatcher) { MsgrDb.deleteForTest(targetContext()) } }
        pidFile().delete()
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.openPrivacy()
            await("In-app sounds switch loaded", inAppSounds and isEnabled())
            assertEquals("stored row on a fresh install", null, storedRow())
            compose.onNode(inAppSounds).performScrollTo().assertIsOn()

            compose.tapPrivacyRow(PrivacyTags.IN_APP_SOUNDS)

            try {
                compose.waitUntil(ASYNC_TIMEOUT_MS) { storedRow() == "false" }
            } catch (timeout: ComposeTimeoutException) {
                throw AssertionError("in_app_sounds not stored off within $ASYNC_TIMEOUT_MS ms: ${storedRow()}", timeout)
            }
            await("In-app sounds drawn off before the force-stop", inAppSounds and isOff())
            // The host reads this pid, checks `pidof` lists it, and force-stops the app with Privacy still showing.
            publishPidAndAwaitForceStop(pidFile())
        }
    }

    @Test
    fun verify() {
        stagedPidOfAnotherProcess(pidFile())
        assertEquals("stored in_app_sounds after the force-stop", "false", storedRow())
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.openPrivacy()
            await("In-app sounds switch loaded after the relaunch", inAppSounds and isEnabled())
            // No performScrollTo: verify runs on the queued dispatcher (forceStopComposeRule), where Compose 1.8.3's
            // scroll loop does not drain; Privacy is a plain scrolling Column, so the row's switch state is readable.
            compose.onNode(inAppSounds).assertIsOff()

            // The runtime build starts this process's follower of in_app_sounds (Messaging.build); until then the
            // gate reads its default, on — so off here is the stored value reaching the tones in the new process.
            assertNotNull("no messaging runtime", runBlocking { Messaging.get(targetContext()) })
            try {
                compose.waitUntil(ASYNC_TIMEOUT_MS) { !MessageSounds.inAppSoundsOn() }
            } catch (timeout: ComposeTimeoutException) {
                throw AssertionError("the in-app sounds gate still on $ASYNC_TIMEOUT_MS ms after the relaunch", timeout)
            }
            assertFalse("the in-app sounds gate after the relaunch", MessageSounds.inAppSoundsOn())
        }
    }

    private companion object {
        fun pidFile() = forceStopPidFile("msgr-20-4-force-stop.pid")
    }
}
