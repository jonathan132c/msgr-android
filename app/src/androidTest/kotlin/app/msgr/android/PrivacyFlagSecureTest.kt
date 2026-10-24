package app.msgr.android

import android.os.Looper
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isOff
import androidx.compose.ui.test.isOn
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.privacy.AppLockController
import app.msgr.android.ui.privacy.PrivacyTags
import app.msgr.android.ui.registration.SecureWindow
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-3.8-ANDROID: the Privacy screen's "Block screenshots" switch sets FLAG_SECURE on the chat list and clears it
 * again; with it off, the app-lock view (always-secure list) still sets the flag, and the chat list is not composed
 * underneath it.
 */
@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalTestApi::class)
class PrivacyFlagSecureTest {
    // Queue effect resumptions; the test clock drains composition on Android's main thread.
    private val compose = createEmptyComposeRule(effectContext = StandardTestDispatcher())

    // The fake prompt answers "not authenticated", so the lock view stays up once shown.
    private val appLock = AppLockRule(authenticates = false)

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(SeededCredentialsRule())
            .around(FreshMsgrDbRule())
            .around(appLock)
            .around(compose)

    private fun ActivityScenario<MainActivity>.secure(): Boolean {
        var secure = false
        onActivity { secure = it.isWindowSecure() }
        return secure
    }

    // Compose 1.8.3's performScrollTo loops before queued ScrollBy work starts.
    // Drive real, bounded gestures and drain that work between attempts instead.
    private fun tapBlockScreenshots() {
        val rowMatcher = hasTestTag(PrivacyTags.BLOCK_SCREENSHOTS)
        compose.awaitNode(rowMatcher and isEnabled())
        val row = compose.onNode(rowMatcher)
        val scroll = compose.onNode(hasTestTag(PrivacyTags.ROOT))
        val deadline = SystemClock.uptimeMillis() + 10_000
        val progress = mutableListOf<String>()
        repeat(8) {
            assertTrue("privacy scroll deadline: $progress", SystemClock.uptimeMillis() < deadline)
            val bounds = row.getUnclippedBoundsInRoot()
            val viewport = scroll.getUnclippedBoundsInRoot()
            val gap = maxOf(viewport.top.value - bounds.top.value, bounds.bottom.value - viewport.bottom.value, 0f)
            if (gap <= 0.5f) {
                row.assertIsDisplayed().performClick()
                return
            }
            scroll.performTouchInput {
                if (bounds.top > viewport.top) swipeUp() else swipeDown()
            }
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            assertTrue("privacy scroll deadline: $progress", SystemClock.uptimeMillis() < deadline)
            val moved = row.getUnclippedBoundsInRoot()
            val afterGap = maxOf(viewport.top.value - moved.top.value, moved.bottom.value - viewport.bottom.value, 0f)
            progress += "$bounds -> $moved (gap $gap -> $afterGap)"
            assertTrue(
                "privacy swipe did not move toward the row: $progress",
                afterGap <= 0.5f || afterGap < gap - 0.5f,
            )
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
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    if (held.value) {
                        SecureWindow()
                        DisposableEffect(Unit) {
                            phases.add("enter" to (Looper.myLooper() == Looper.getMainLooper()))
                            onDispose {
                                phases.add("dispose" to (Looper.myLooper() == Looper.getMainLooper()))
                            }
                        }
                    }
                }
            }
            compose.waitForIdle()
            repeat(10) {
                for (enabled in listOf(true, false)) {
                    runBlocking(Dispatchers.Default) {
                        held.value = enabled
                        Snapshot.sendApplyNotifications()
                    }
                    compose.mainClock.advanceTimeByFrame()
                    compose.waitForIdle()
                    scenario.onActivity { activity ->
                        assertEquals("secure hold follows background state", enabled, activity.isWindowSecure())
                        val count = activity.window.decorView.getTag(R.id.msgr_secure_window_holds) as? Int ?: 0
                        assertEquals("balanced secure holds", if (enabled) 1 else 0, count)
                    }
                }
            }
        }
        assertEquals(
            List(10) { listOf("enter" to true, "dispose" to true) }.flatten(),
            phases.toList(),
        )
    }

    @Test
    fun blockScreenshotsFollowsTheSwitchAndTheLockViewIsAlwaysSecure() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            compose.awaitNode(heading("Chats"))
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
