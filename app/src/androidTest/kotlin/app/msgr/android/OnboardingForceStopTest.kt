package app.msgr.android

import android.os.Process
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.ui.onboarding.OnboardingTags
import app.msgr.core.registration.DeviceCredentials
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-3.17-ANDROID AC5 across a REAL `am force-stop`: instrumentation shares the app's process, so it cannot kill the
 * app it runs in. scripts/device/force_stop_relaunch.py drives the two halves from the host, in two separate
 * `am instrument` invocations with `adb shell am force-stop app.msgr.android` between them:
 *
 * 1. `stage` — a registered account that has NOT onboarded launches MainActivity, chooses rowan.42 against the stubbed
 *    username API, skips profile and contacts, lands on Chats, publishes its pid, and then holds Chats open until
 *    the host force-stops this very process (so this half never finishes on its own: a kill is its only good end).
 *    Nothing is cleared.
 * 2. `verify` — in the new process the host started after the force-stop: the pid differs, MainActivity launches
 *    straight on the Chats heading with no onboarding step or pending gate and no username request, and msgr.device —
 *    read from disk by this process, not from the killed one's in-memory SharedPreferences — still holds the flag.
 *
 * Each half runs only when the instrumentation argument `msgr.forceStop` names it, so the gate's ordinary instrumented
 * phase (which cannot force-stop between tests) reports both as skipped instead of running half a proof. The phase,
 * cleanup and relay rules are shared with NoteToSelfForceStopTest (ForceStopSupport.kt).
 */
@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalTestApi::class)
class OnboardingForceStopTest {
    // Queue background state resumptions; the main test clock drains composition before layout and teardown.
    private val compose = createEmptyComposeRule(effectContext = StandardTestDispatcher())
    private val relay = OnboardingRelayRule()
    private val quietRelay = TlsRegistrationServer(emptyMap())

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(ForceStopPhaseRule())
            .around(CleanupAfterVerifyRule(pidFile()))
            .around(PhaseRelayRule(stage = relay, verify = quietRelay))
            .around(AppLockRule())
            .around(compose)

    private val chats = heading("Chats")
    private val usernameStep = hasTestTag(OnboardingTags.USERNAME_STEP)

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

    private fun assertAbsent(
        what: String,
        matcher: SemanticsMatcher,
    ) {
        val nodes = compose.onAllNodes(matcher).fetchSemanticsNodes()
        assertTrue("$what is composed (${nodes.size} nodes)", nodes.isEmpty())
    }

    /** Scrolls on the queued effect dispatcher, awaiting the footer's measured bounds before tapping it. */
    private fun tapFooter(
        stepTag: String,
        buttonTag: String,
    ) {
        val step = compose.onNodeWithTag(stepTag)
        val button = compose.onNodeWithTag(buttonTag)
        try {
            compose.waitUntil(ASYNC_TIMEOUT_MS) {
                val bounds = button.getUnclippedBoundsInRoot()
                val viewport = step.getUnclippedBoundsInRoot()
                val visible = bounds.top >= viewport.top && bounds.bottom <= viewport.bottom
                if (!visible) {
                    // performScrollTo loops before queued ScrollBy work starts (Compose 1.8.3).
                    step.performTouchInput {
                        if (bounds.bottom > viewport.bottom) swipeUp() else swipeDown()
                    }
                    compose.mainClock.advanceTimeByFrame()
                    compose.waitForIdle()
                }
                visible
            }
        } catch (timeout: ComposeTimeoutException) {
            throw AssertionError("footer $buttonTag in $stepTag not displayed within $ASYNC_TIMEOUT_MS ms", timeout)
        }
        button.assertIsDisplayed().performClick()
    }

    @Test
    fun stage() {
        credentialStore().clear()
        credentialStore().save(
            DeviceCredentials(SERVED_ACI, 1, "seeded-device-password"),
            seededIdentity.serialize(),
            4242,
        )
        runBlocking { withContext(MsgrDb.dispatcher) { MsgrDb.deleteForTest(targetContext()) } }
        pidFile().delete()
        ActivityScenario.launch(MainActivity::class.java).use {
            await("username step", usernameStep)
            compose.onNodeWithTag(OnboardingTags.USERNAME_FIELD).performTextReplacement("rowan")
            await("rowan available", hasTestTag(OnboardingTags.USERNAME_STATUS) and hasText("rowan.42 is available"))
            tapFooter(OnboardingTags.USERNAME_STEP, OnboardingTags.NEXT)
            await("profile step", hasTestTag(OnboardingTags.PROFILE_STEP))
            tapFooter(OnboardingTags.PROFILE_STEP, OnboardingTags.SKIP)
            await("contacts step", hasTestTag(OnboardingTags.CONTACTS_STEP))
            tapFooter(OnboardingTags.CONTACTS_STEP, OnboardingTags.SKIP)
            await("main screen after onboarding", chats)
            assertTrue("onboarding not recorded complete before the force-stop", credentialStore().onboardingComplete())
            // The host reads this pid, checks `pidof` lists it, and force-stops the app while Chats is still showing.
            publishPidAndAwaitForceStop(pidFile())
        }
    }

    @Test
    fun verify() {
        val staged = pidFile()
        assertTrue("no staged pid at $staged: run the stage phase first", staged.isFile)
        val stagedPid = staged.readText().trim().toInt()
        assertNotEquals("verify runs in the staged process, so nothing was killed", stagedPid, Process.myPid())
        ActivityScenario.launch(MainActivity::class.java).use {
            await("main screen after force-stop and relaunch", chats)
            assertAbsent("an onboarding step after force-stop", usernameStep)
            assertAbsent("the onboarding gate after force-stop", hasTestTag(OnboardingTags.PENDING))
        }
        val username =
            quietRelay.recorded
                .map { "${it.method} ${it.path.orEmpty().removePrefix("/v1")}" }
                .filter { it.substringAfter(' ').startsWith("/accounts/username") }
        assertEquals("username requests after relaunch", emptyList<String>(), username)
        assertTrue("onboarding flag lost across the force-stop", credentialStore().onboardingComplete())
    }

    private companion object {
        fun pidFile() = forceStopPidFile("msgr-3-17-force-stop.pid")
    }
}
