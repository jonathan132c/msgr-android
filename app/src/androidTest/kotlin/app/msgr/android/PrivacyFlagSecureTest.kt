package app.msgr.android

import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isOff
import androidx.compose.ui.test.isOn
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.privacy.AppLockController
import app.msgr.android.ui.privacy.PrivacyTags
import app.msgr.android.ui.registration.SecureWindow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runners.model.Statement
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.runner.RunWith

/**
 * MSGR-3.8-ANDROID: the Privacy screen's "Block screenshots" switch sets FLAG_SECURE on the chat list and clears it
 * again; with it off, the app-lock view (always-secure list) still sets the flag, and the chat list is not composed
 * underneath it.
 */
@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalTestApi::class)
class PrivacyFlagSecureTest {
    private val compose = createEmptyComposeRule(effectContext = StandardTestDispatcher())

    // The fake prompt answers "not authenticated", so the lock view stays up once shown.
    private val appLock = AppLockRule(authenticates = false)

    private fun trace(event: String) = Log.i("DispatcherHarness", "privacy $event")

    private fun marker(label: String) = TestRule { base, _ ->
        object : Statement() {
            override fun evaluate() {
                trace("enter $label")
                try { base.evaluate() } finally { trace("leave $label") }
            }
        }
    }

    private val diagnostic = TestRule { base, description ->
        object : Statement() {
            override fun evaluate() {
                trace("fixture start ${description.methodName}")
                val watchdog = Executors.newSingleThreadScheduledExecutor()
                val dump = watchdog.scheduleAtFixedRate({
                    trace("WATCHDOG 45-second real-time thread dump; clocks and state untouched")
                    Thread.getAllStackTraces().forEach { (thread, frames) ->
                        trace("THREAD ${thread.name} state=${thread.state}")
                        frames.forEach { trace("  at $it") }
                    }
                }, 45, 45, TimeUnit.SECONDS)
                try { base.evaluate() } finally {
                    trace("fixture end ${description.methodName}")
                    dump.cancel(false)
                    watchdog.shutdownNow()
                }
            }
        }
    }

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(diagnostic)
            .around(SeededCredentialsRule())
            .around(marker("credentials ready; DB next"))
            .around(FreshMsgrDbRule())
            .around(marker("DB ready; app lock next"))
            .around(appLock)
            .around(marker("app lock ready; Compose next"))
            .around(compose)
            .around(marker("Compose ready; test next"))

    private fun ActivityScenario<MainActivity>.secure(): Boolean {
        var secure = false
        onActivity { secure = it.isWindowSecure() }
        return secure
    }

    private fun tapBlockScreenshots() {
        val rowMatcher = hasTestTag(PrivacyTags.BLOCK_SCREENSHOTS)
        compose.awaitNode(rowMatcher and androidx.compose.ui.test.isEnabled())
        val row = compose.onNode(rowMatcher)
        val scroll = compose.onNode(hasTestTag(PrivacyTags.ROOT))
        val deadline = SystemClock.uptimeMillis() + 10_000
        val progress = mutableListOf<String>()
        repeat(8) { attempt ->
            val bounds = row.getUnclippedBoundsInRoot()
            val viewport = scroll.getUnclippedBoundsInRoot()
            val gap = maxOf(viewport.top.value - bounds.top.value, bounds.bottom.value - viewport.bottom.value, 0f)
            trace("scroll attempt=$attempt row=$bounds viewport=$viewport gap=$gap")
            if (gap <= 0.5f) {
                row.assertIsDisplayed().performClick()
                return
            }
            assertTrue("privacy scroll deadline: $progress", SystemClock.uptimeMillis() < deadline)
            scroll.performTouchInput {
                if (bounds.top > viewport.top) swipeUp() else swipeDown()
            }
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            val moved = row.getUnclippedBoundsInRoot()
            val afterGap = maxOf(viewport.top.value - moved.top.value, moved.bottom.value - viewport.bottom.value, 0f)
            progress += "$bounds -> $moved (gap $gap -> $afterGap)"
            assertTrue("privacy swipe did not move toward the row: $progress", afterGap <= 0.5f || afterGap < gap - 0.5f)
            if (afterGap <= 0.5f) {
                row.assertIsDisplayed().performClick()
                return
            }
        }
        throw AssertionError("privacy row not displayed after 8 swipes: $progress")
    }

    @Test
    fun backgroundStateChangesApplyAndDisposeSecureHoldsOnTheMainLooper() {
        val held = mutableStateOf(false)
        val phases = CopyOnWriteArrayList<Pair<String, Boolean>>()
        trace("before ComponentActivity launch")
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            trace("after ComponentActivity launch")
            scenario.onActivity { activity ->
                trace("before setContent")
                activity.setContent {
                    if (held.value) {
                        SecureWindow()
                        DisposableEffect(Unit) {
                            trace("secure hold effect entered onMain=${Looper.myLooper() == Looper.getMainLooper()} secure=${activity.isWindowSecure()}")
                            phases.add("enter" to (Looper.myLooper() == Looper.getMainLooper()))
                            onDispose {
                                trace("secure hold disposed onMain=${Looper.myLooper() == Looper.getMainLooper()}")
                                phases.add("dispose" to (Looper.myLooper() == Looper.getMainLooper()))
                            }
                        }
                    }
                }
            }
            trace("content installed; before initial waitForIdle")
            compose.waitForIdle()
            trace("after initial waitForIdle")
            repeat(10) {
                for (enabled in listOf(true, false)) {
                    trace("before background state cycle=$it enabled=$enabled")
                    runBlocking(Dispatchers.Default) {
                        held.value = enabled
                        trace("before Snapshot.sendApplyNotifications enabled=$enabled")
                        Snapshot.sendApplyNotifications()
                        trace("after Snapshot.sendApplyNotifications enabled=$enabled")
                    }
                    trace("before explicit queued composition frame enabled=$enabled")
                    compose.mainClock.advanceTimeByFrame()
                    trace("before cycle waitForIdle enabled=$enabled")
                    compose.waitForIdle()
                    trace("after cycle waitForIdle enabled=$enabled")
                    scenario.onActivity { activity ->
                        assertEquals("secure hold follows background state", enabled, activity.isWindowSecure())
                        val count = activity.window.decorView.getTag(R.id.msgr_secure_window_holds) as? Int ?: 0
                        assertEquals("balanced secure holds", if (enabled) 1 else 0, count)
                    }
                }
            }
        }
        assertEquals(List(10) { listOf("enter" to true, "dispose" to true) }.flatten(), phases.toList())
    }

    @Test
    fun blockScreenshotsFollowsTheSwitchAndTheLockViewIsAlwaysSecure() {
        trace("before MainActivity launch")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            trace("after MainActivity launch; before Chats root query")
            compose.awaitNode(heading("Chats"))
            trace("Chats root ready")
            // Secure until block_screenshots is read (MSGR-11.15-ANDROID): wait, bounded, for the stored off to clear it.
            compose.waitUntil(ASYNC_TIMEOUT_MS) { !scenario.secure() }
            assertEquals("chat list before the switch: FLAG_SECURE set", false, scenario.secure())

            // On: the flag is set, and it is still set on the chat list.
            compose.openPrivacy()
            tapBlockScreenshots()
            compose.awaitNode(hasTestTag(PrivacyTags.BLOCK_SCREENSHOTS) and isOn())
            compose.openChats()
            compose.waitUntil(ASYNC_TIMEOUT_MS) { scenario.secure() }

            // Off: the flag clears on the chat list.
            compose.openPrivacy()
            tapBlockScreenshots()
            compose.awaitNode(hasTestTag(PrivacyTags.BLOCK_SCREENSHOTS) and isOff())
            compose.openChats()
            compose.waitUntil(ASYNC_TIMEOUT_MS) { !scenario.secure() }

            // The lock view sets the flag itself, whatever block_screenshots says, and replaces the shell.
            scenario.onActivity { AppLockController.lock.lockNow() }
            compose.awaitNode(heading("msgr is locked"))
            compose.onAllNodes(heading("Chats")).assertCountEquals(0)
            compose.onAllNodes(tabNode("Chats")).assertCountEquals(0)
            compose.waitUntil(ASYNC_TIMEOUT_MS) { scenario.secure() }
            assertTrue("lock view: FLAG_SECURE not set", scenario.secure())
            assertTrue("the lock view never asked for the device prompt", appLock.prompts.get() >= 1)
        }
    }
}
