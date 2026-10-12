package app.msgr.android

import android.view.WindowManager
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * The shell root's SecureWindowWhen (MSGR-3.5-ANDROID): with block_screenshots on, the chat shell holds FLAG_SECURE,
 * and it sets or clears the flag as the setting changes while the shell is showing. The setting lives in msgr.db's
 * settings table since MSGR-3.8-ANDROID, so it is written through the app's own Settings (FreshMsgrDbRule resets it).
 * (Off — the default — is FlagSecureRegisteredTest; since MSGR-11.15-ANDROID it waits, bounded, for the flag to clear,
 * because the shell is secure until block_screenshots has been read.)
 */
@RunWith(AndroidJUnit4::class)
class BlockScreenshotsTest {
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(SeededCredentialsRule())
            .around(FreshMsgrDbRule())
            .around(FreshSettingsRule())
            .around(compose)

    @Test
    fun theShellIsSecureWhileBlockScreenshotsIsOn() {
        runBlocking { privacySettings().setBlockScreenshots(true) }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            compose.awaitNode(heading("Chats"))
            // The flag is set from a DisposableEffect after the first frame; wait for it, bounded.
            compose.waitUntil(ASYNC_TIMEOUT_MS) {
                var secure = false
                scenario.onActivity {
                    secure = (it.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0
                }
                secure
            }
        }
    }

    /**
     * Secure until read (MSGR-11.15-ANDROID): with block_screenshots on, the flag is already set when the shell's
     * heading first exists — no wait — because the shell starts secure instead of starting clear and catching up
     * once msgr.db has been read. Before the fix this was a race the flag usually lost, so red is likely, not certain.
     */
    @Test
    fun theShellIsSecureFromItsFirstFrameWhileBlockScreenshotsIsOn() {
        runBlocking { privacySettings().setBlockScreenshots(true) }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            compose.awaitNode(heading("Chats"))
            assertTrue("shell's first frames: FLAG_SECURE not set", scenario.isSecure())
        }
    }

    @Test
    fun theShellFollowsBlockScreenshotsWhileItIsShowing() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            compose.awaitNode(heading("Chats"))
            val settings = privacySettings()
            runBlocking { settings.setBlockScreenshots(true) }
            compose.waitUntil(ASYNC_TIMEOUT_MS) { scenario.isSecure() }
            runBlocking { settings.setBlockScreenshots(false) }
            compose.waitUntil(ASYNC_TIMEOUT_MS) { !scenario.isSecure() }
        }
    }
}

private fun ActivityScenario<MainActivity>.isSecure(): Boolean {
    var secure = false
    onActivity { secure = (it.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0 }
    return secure
}
