package app.msgr.android

import android.os.Process
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import app.msgr.android.db.MsgrDb
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.withContext
import org.junit.AssumptionViolatedException
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

// Shared pieces of the host-driven force-stop proofs (OnboardingForceStopTest, MSGR-3.17; NoteToSelfForceStopTest,
// MSGR-3.20; InAppSoundsForceStopTest, MSGR-20.4). Instrumentation shares the app's process, so it cannot kill the app it runs in:
// scripts/device/force_stop_relaunch.py runs each class's `stage` half, force-stops the app on the pid it publishes,
// then runs `verify` in a new process.

/** The instrumentation argument naming the half to run (`-e msgr.forceStop stage|verify`). */
const val FORCE_STOP_PHASE_ARGUMENT = "msgr.forceStop"

/** How long `stage` holds the app open for the host's force-stop; the driver kills it within seconds. */
const val FORCE_STOP_WAIT_S = 90L

/**
 * MSGR-17.13-ANDROID: a compose rule whose composition and effect coroutines run on a queued [StandardTestDispatcher]
 * that the test clock drains on the main thread (PrivacyFlagSecureTest's setting). The plain v1 rule runs them on an
 * UnconfinedTestDispatcher, which continues an effect on whatever thread finished its last suspension (an IO or
 * msgr.db worker), so app code after a `withContext` can do Compose/View work off the main thread — the suspected
 * source of the slot table that later crashes MainActivity's dispose (docs/evidence/msgr-17-13-android.md).
 */
@OptIn(ExperimentalTestApi::class)
fun mainThreadComposeRule(): ComposeTestRule = createEmptyComposeRule(effectContext = StandardTestDispatcher())

/**
 * The force-stop proofs' compose rule: [mainThreadComposeRule] for `verify`, the half that closes MainActivity, where
 * the dispose crash surfaced. `stage` ends in a kill, not a dispose, and keeps the v1 rule: its performScrollTo taps
 * do not drain under a queued dispatcher on Compose 1.8.3 (PrivacyFlagSecureTest), and its flow is unchanged.
 */
fun forceStopComposeRule(): ComposeTestRule {
    val phase = InstrumentationRegistry.getArguments().getString(FORCE_STOP_PHASE_ARGUMENT)
    return if (phase == "verify") mainThreadComposeRule() else createEmptyComposeRule()
}

/** A proof's pid marker under noBackupFilesDir: the stage process's pid, read by the host and by `verify`. */
fun forceStopPidFile(name: String): File = File(targetContext().noBackupFilesDir, name)

/**
 * The stage half's ready signal, then its only good end: publishes this process's pid to [pidFile] (written whole,
 * then renamed, so a half-written pid is never read) and holds the caller's screen open until the host force-stops
 * this very process. Reaching the end of the wait means the kill never came, so it fails loudly.
 */
fun publishPidAndAwaitForceStop(pidFile: File): Nothing {
    val partial = File(pidFile.parentFile, "${pidFile.name}.partial")
    partial.writeText(Process.myPid().toString())
    check(partial.renameTo(pidFile)) { "could not publish $pidFile" }
    val killed = CountDownLatch(1).await(FORCE_STOP_WAIT_S, TimeUnit.SECONDS)
    throw AssertionError("not force-stopped within $FORCE_STOP_WAIT_S s of publishing the pid (latch $killed)")
}

/** The pid `stage` published in [pidFile], asserting `verify` runs in a different (new) process. */
fun stagedPidOfAnotherProcess(pidFile: File): Int {
    check(pidFile.isFile) { "no staged pid at $pidFile: run the stage phase first" }
    val staged = pidFile.readText().trim().toInt()
    check(staged != Process.myPid()) { "verify runs in the staged process $staged, so nothing was killed" }
    return staged
}

/** Runs a test only when `-e msgr.forceStop <its name>` was passed; otherwise it is an assumption skip. */
class ForceStopPhaseRule : TestRule {
    override fun apply(
        base: Statement,
        description: Description,
    ): Statement = object : Statement() {
        override fun evaluate() {
            val phase = InstrumentationRegistry.getArguments().getString(FORCE_STOP_PHASE_ARGUMENT)
            if (phase != description.methodName) {
                val name = description.methodName
                throw AssumptionViolatedException("$FORCE_STOP_PHASE_ARGUMENT=$phase; $name runs only from force_stop_relaunch.py")
            }
            base.evaluate()
        }
    }
}

/** Stage keeps its state for the next process; verify leaves nothing behind (credential, msgr.db, pid), pass or fail. */
class CleanupAfterVerifyRule(
    private val pidFile: File,
) : TestRule {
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
                    pidFile.delete()
                }
            }
        }
    }
}

/** One relay while staging and another during verify, so each half records only its own process's requests. */
class PhaseRelayRule(
    private val stage: TestRule,
    private val verify: TestRule,
) : TestRule {
    override fun apply(
        base: Statement,
        description: Description,
    ): Statement = (if (description.methodName == "stage") stage else verify).apply(base, description)
}
