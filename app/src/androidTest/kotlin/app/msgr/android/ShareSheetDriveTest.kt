package app.msgr.android

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.app.KeyguardManager
import android.content.Intent
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-28.3-ANDROID AC1, the system share sheet: the test opens the REAL system share sheet (Intent.createChooser over
 * an implicit ACTION_SEND, as any app does) and reads the chooser's own accessibility tree
 * (Instrumentation.getUiAutomation — no extra test dependency) until the system chooser (com.android.intentresolver)
 * lists the "msgr" target it built from the production manifest's filters. ShareFlowTest chooses that target through
 * [ShareSheet.choose] for text, a URL and a photo.
 */
@RunWith(AndroidJUnit4::class)
class ShareSheetDriveTest {
    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(FreshShareRule())

    @After
    fun closeChooser() {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        automation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
    }

    @Test
    fun msgrIsListedInTheSystemShareSheetForSharedText() {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, uniqueText("shared"))
        targetContext().startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

        val target = ShareSheet.awaitTarget()

        assertNotNull("msgr is not listed in the system share sheet (labels seen: ${ShareSheet.seen})", target)
    }
}

/**
 * The system share sheet driven as a user drives it: open the chooser over an implicit share, find msgr among its
 * targets and choose it. The choice is the chooser's own accessibility click on the target (the path TalkBack takes):
 * on the API 35 managed device every touch INJECTED into the chooser went to the platform's ActivityRecordInputSink
 * ("NO_INPUT_CHANNEL", docs/evidence/msgr-28-3-android.md), while an accessibility action runs the target view's own
 * click inside the chooser, which then launches msgr exactly as it does for a tap.
 */
object ShareSheet {
    /** The system share sheet's package on API 34+ images (IntentResolver). */
    private const val CHOOSER_PACKAGE = "com.android.intentresolver"
    private const val CHOOSER_TIMEOUT_MS = 20_000L
    private const val CHOOSE_TIMEOUT_MS = 20_000L
    private const val LAUNCH_TIMEOUT_MS = 20_000L
    private const val POLL_MS = 200L

    /** Packages and classes of the nodes labelled "msgr" seen while looking, for the failure message. */
    val seen = linkedSetOf<String>()

    /**
     * Opens the system chooser over [send] (implicit: no package, no component), chooses msgr in it and waits for the
     * MainActivity the chooser launched to be resumed. Closing the result finishes every MainActivity it left.
     */
    fun choose(send: Intent): AutoCloseable {
        assertTrue("a share sheet send names its target: $send", send.component == null && send.`package` == null)
        wakeAndUnlock()
        seen.clear()
        targetContext().startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        var launched = false
        try {
            clickTarget()
            awaitMainActivity(LAUNCH_TIMEOUT_MS) { it.isNotEmpty() }
            launched = true
        } finally {
            // Never leave a chooser behind for the next test to click.
            if (!launched) {
                InstrumentationRegistry.getInstrumentation().uiAutomation
                    .performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            }
        }
        return AutoCloseable { finishMainActivities() }
    }

    /**
     * MSGR-28.2-ANDROID: opens the system chooser over [send] and, when its suggestion row shows a direct-share target
     * labelled [label] (a published sharing shortcut's name), chooses it and waits for the MainActivity it launched to
     * be resumed. The row is ranked by the system and may not be drawn at all on a given image: then the chooser is
     * closed and null returned, for the caller to skip by name. Closing the result finishes every MainActivity left.
     */
    fun chooseDirect(
        send: Intent,
        label: String,
    ): AutoCloseable? {
        assertTrue("a share sheet send names its target: $send", send.component == null && send.`package` == null)
        wakeAndUnlock()
        seen.clear()
        targetContext().startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        if (awaitTarget(label) == null) {
            pressBack()
            return null
        }
        var launched = false
        try {
            clickTarget(label)
            awaitMainActivity(LAUNCH_TIMEOUT_MS) { it.isNotEmpty() }
            launched = true
        } finally {
            if (!launched) pressBack()
        }
        return AutoCloseable { finishMainActivities() }
    }

    /**
     * Clicks msgr's own row in the chooser. The chooser lists its targets before it takes clicks (it rebuilds the list
     * as shortcuts load, which leaves a found node stale), and a refused click returns false: the click is retried on
     * the freshly found target until one is taken, within [CHOOSE_TIMEOUT_MS]. Only the row itself is clicked — a
     * clickable container further up (the sheet's dismiss area) would close the chooser.
     */
    private fun clickTarget(label: String = appName()) {
        val deadline = SystemClock.uptimeMillis() + CHOOSE_TIMEOUT_MS
        var refused = 0
        while (SystemClock.uptimeMillis() < deadline) {
            val target = checkNotNull(awaitTarget(label)) { "$label is not listed in the system share sheet ($seen)" }
            val row = generateSequence(target) { it.parent }.firstOrNull { it.isClickable }
            if (row?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return
            refused++
            SystemClock.sleep(POLL_MS)
        }
        throw AssertionError("msgr in the chooser refused $refused clicks in $CHOOSE_TIMEOUT_MS ms (${deviceState()})")
    }

    /**
     * Wakes the device and dismisses a non-secure keyguard, as a user does before sharing: the managed device can sit
     * with its screen off, and a chooser that is not visible takes no click. Each command's output is read to its end,
     * which is the signal the shell command finished.
     */
    private fun wakeAndUnlock() {
        listOf("input keyevent KEYCODE_WAKEUP", "wm dismiss-keyguard").forEach { command ->
            val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
            ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command)).use { it.readBytes() }
        }
    }

    /**
     * The chooser's own node labelled exactly [label] (msgr by default) — of the system chooser's package, never
     * another window's "msgr" (a launcher icon) — polled until [CHOOSER_TIMEOUT_MS]; null if it is never listed.
     */
    fun awaitTarget(label: String = appName()): AccessibilityNodeInfo? {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val deadline = SystemClock.uptimeMillis() + CHOOSER_TIMEOUT_MS
        while (SystemClock.uptimeMillis() < deadline) {
            val matches = automation.rootInActiveWindow?.findAccessibilityNodeInfosByText(label).orEmpty()
            val exact = matches.filter { it.text?.toString() == label }
            exact.forEach { seen += "${it.packageName}/${it.className}" }
            exact.firstOrNull { it.packageName?.toString() == CHOOSER_PACKAGE }?.let { return it }
            SystemClock.sleep(POLL_MS)
        }
        return null
    }

    private fun appName(): String = targetContext().getString(R.string.app_name)

    private fun pressBack() {
        InstrumentationRegistry.getInstrumentation().uiAutomation
            .performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
    }

    /** Screen and keyguard state, for a failure message. */
    private fun deviceState(): String {
        val context = targetContext()
        val interactive = context.getSystemService(PowerManager::class.java).isInteractive
        val locked = context.getSystemService(KeyguardManager::class.java).isKeyguardLocked
        return "interactive=$interactive, keyguardLocked=$locked"
    }

    /** Finishes every live MainActivity and waits until none is left, so the next test's rules start clean. */
    private fun finishMainActivities() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync { liveMainActivities().forEach(Activity::finish) }
        awaitMainActivity(LAUNCH_TIMEOUT_MS, resumedOnly = false) { it.isEmpty() }
    }

    /** Polls the lifecycle monitor (on the main thread) until [done] holds for the MainActivities seen, bounded. */
    private fun awaitMainActivity(
        timeoutMs: Long,
        resumedOnly: Boolean = true,
        done: (List<Activity>) -> Boolean,
    ) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        var activities = emptyList<Activity>()
        while (SystemClock.uptimeMillis() < deadline) {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                activities = if (resumedOnly) resumedMainActivities() else liveMainActivities()
            }
            if (done(activities)) return
            SystemClock.sleep(POLL_MS)
        }
        throw AssertionError("MainActivity state not reached in $timeoutMs ms (resumedOnly=$resumedOnly): $activities")
    }

    private fun resumedMainActivities(): List<Activity> = ActivityLifecycleMonitorRegistry
        .getInstance()
        .getActivitiesInStage(Stage.RESUMED)
        .filterIsInstance<MainActivity>()

    private fun liveMainActivities(): List<Activity> {
        val monitor = ActivityLifecycleMonitorRegistry.getInstance()
        val live = listOf(Stage.PRE_ON_CREATE, Stage.CREATED, Stage.STARTED, Stage.RESUMED, Stage.PAUSED, Stage.STOPPED)
        return live.flatMap { monitor.getActivitiesInStage(it) }.filterIsInstance<MainActivity>()
    }
}
