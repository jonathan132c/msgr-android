package app.msgr.android

import android.os.Process
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.msgr.android.db.MsgrDb
import app.msgr.android.ui.onboarding.OnboardingTags
import app.msgr.core.registration.DeviceCredentials
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.AssumptionViolatedException
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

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
 * phase (which cannot force-stop between tests) reports both as skipped instead of running half a proof.
 */
@RunWith(AndroidJUnit4::class)
class OnboardingForceStopTest {
    private val compose = createEmptyComposeRule()
    private val relay = OnboardingRelayRule()
    private val quietRelay = TlsRegistrationServer(emptyMap())

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(ForceStopPhaseRule())
            .around(CleanupAfterVerifyRule())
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
            compose.onNodeWithTag(OnboardingTags.NEXT).performScrollTo().performClick()
            await("profile step", hasTestTag(OnboardingTags.PROFILE_STEP))
            compose.onNodeWithTag(OnboardingTags.SKIP).performScrollTo().performClick()
            await("contacts step", hasTestTag(OnboardingTags.CONTACTS_STEP))
            compose.onNodeWithTag(OnboardingTags.SKIP).performScrollTo().performClick()
            await("main screen after onboarding", chats)
            assertTrue("onboarding not recorded complete before the force-stop", credentialStore().onboardingComplete())
            // The ready signal: the host reads this pid, checks `pidof` lists it, and force-stops the app while
            // MainActivity is still showing Chats. Written whole, then renamed, so a half-written pid is never read.
            val partial = File(pidFile().parentFile, "${pidFile().name}.partial")
            partial.writeText(Process.myPid().toString())
            check(partial.renameTo(pidFile())) { "could not publish ${pidFile()}" }
            // Reaching the end of this wait means the kill never came: fail loudly rather than pass half a proof.
            val killed = CountDownLatch(1).await(FORCE_STOP_WAIT_S, TimeUnit.SECONDS)
            throw AssertionError("not force-stopped within $FORCE_STOP_WAIT_S s of publishing the pid (latch $killed)")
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

    /** Runs a test only when `-e msgr.forceStop <its name>` was passed; otherwise it is an assumption skip. */
    private class ForceStopPhaseRule : TestRule {
        override fun apply(
            base: Statement,
            description: Description,
        ): Statement = object : Statement() {
            override fun evaluate() {
                val phase = InstrumentationRegistry.getArguments().getString(PHASE_ARGUMENT)
                if (phase != description.methodName) {
                    val name = description.methodName
                    throw AssumptionViolatedException("$PHASE_ARGUMENT=$phase; $name runs only from force_stop_relaunch.py")
                }
                base.evaluate()
            }
        }
    }

    /** Stage keeps its state for the next process; verify leaves nothing behind, pass or fail. */
    private class CleanupAfterVerifyRule : TestRule {
        override fun apply(
            base: Statement,
            description: Description,
        ): Statement = object : Statement() {
            override fun evaluate() {
                try {
                    base.evaluate()
                } finally {
                    if (description.methodName == "verify") {
                        credentialStore().clear()
                        runBlocking { withContext(MsgrDb.dispatcher) { MsgrDb.deleteForTest(targetContext()) } }
                        pidFile().delete()
                    }
                }
            }
        }
    }

    /** The stubbed username API while staging; during verify a TLS server answering 404 (no real host reached). */
    private class PhaseRelayRule(
        private val stage: TestRule,
        private val verify: TestRule,
    ) : TestRule {
        override fun apply(
            base: Statement,
            description: Description,
        ): Statement = (if (description.methodName == "stage") stage else verify).apply(base, description)
    }

    private companion object {
        const val PHASE_ARGUMENT = "msgr.forceStop"

        /** How long `stage` holds Chats open for the host's force-stop; the driver kills it within seconds. */
        const val FORCE_STOP_WAIT_S = 90L

        fun pidFile(): File = File(targetContext().noBackupFilesDir, "msgr-3-17-force-stop.pid")
    }
}
