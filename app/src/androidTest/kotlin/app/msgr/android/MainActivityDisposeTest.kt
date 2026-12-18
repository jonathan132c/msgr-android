package app.msgr.android

import androidx.compose.ui.test.ComposeTimeoutException
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-17.13-ANDROID AC1: MainActivity's composition is disposed by `Activity.performDestroy` (through
 * `WrappedComposition.onStateChanged`) many times in a row, at the two points where the force-stop proofs close it.
 *
 * Symptom the lane gate logged (5 red force_stop_relaunch receipts against 33 green): the fresh process dies with
 * `ArrayIndexOutOfBoundsException: length=1280; index=-41 at androidx.compose.runtime.SlotWriter.moveSlotGapTo`
 * from `SlotWriter.removeGroup <- CompositionImpl.dispose <- WrappedComposition.onStateChanged <-
 * Activity.performDestroy`, so `am instrument` reports "Process crashed" (status codes [1, -2]). The same stack was
 * seen outside the force-stop driver in PrivacySettingsLoadTest and ImageViewerLifecycleTest.
 *
 * ROOT CAUSE (best supported, NOT reproduced here): the slot table is already inconsistent when dispose starts — the
 * throw is inside dispose's own slot-table write, before any app `onDispose` runs — and the inconsistency comes from
 * the v1 compose test rule, not from app code. `createEmptyComposeRule()` runs composition and every effect coroutine
 * on an UnconfinedTestDispatcher, which continues an effect on whatever thread finished its last suspension (an IO or
 * msgr.db worker), so Compose/View work can run off the main thread in tests while production's AndroidUiDispatcher
 * always returns to main. This repo already logged that family (CalledFromWrongThreadException from DefaultDispatcher
 * workers, "Detected multithreaded access to SnapshotStateObserver", "performMeasureAndLayout called during measure
 * layout"); see docs/evidence/msgr-17-13-android.md. The fix is [mainThreadComposeRule] (a queued
 * StandardTestDispatcher the test clock drains on main), used here and by every force-stop proof's `verify` half.
 *
 * No run has shown this class red: the crash rate (about 1 in 8 proof runs) and the number of launches that would
 * reproduce it on the pre-fix rule (`createEmptyComposeRule()`) were never measured, so a green run is not proof of the
 * fix. [ITERATIONS] launches per shape keep the class in the instrumented phase's minutes range.
 *
 * - [launchThenFinishImmediately]: launch and close with no wait, so `performDestroy` disposes the composition while
 *   the shell is still starting (onboarding gate pending, msgr.db opening, settings loading).
 * - [launchToChatsThenFinish]: the verify half's shape — wait for the Chats heading, then close.
 *
 * Neither loop sleeps: `ActivityScenario.close()` returns once the activity reached DESTROYED, which is the signal
 * the next iteration waits on, and the Chats wait is bounded by [ASYNC_TIMEOUT_MS].
 */
@RunWith(AndroidJUnit4::class)
class MainActivityDisposeTest {
    private val compose = mainThreadComposeRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(SeededCredentialsRule(onboarded = true))
            .around(AppLockRule())
            .around(compose)

    @Test
    fun launchThenFinishImmediately() {
        repeat(ITERATIONS) { ActivityScenario.launch(MainActivity::class.java).use { } }
    }

    @Test
    fun launchToChatsThenFinish() {
        repeat(ITERATIONS) { round ->
            ActivityScenario.launch(MainActivity::class.java).use {
                try {
                    compose.awaitNode(heading("Chats"))
                } catch (timeout: ComposeTimeoutException) {
                    throw AssertionError("Chats not shown within $ASYNC_TIMEOUT_MS ms in round $round", timeout)
                }
            }
        }
    }

    private companion object {
        /** Launch/finish rounds per test; bounded so the class stays in the minutes range of the instrumented phase. */
        const val ITERATIONS = 25
    }
}
