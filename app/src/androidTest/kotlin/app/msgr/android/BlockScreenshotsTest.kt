package app.msgr.android

import android.view.WindowManager
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.device.MsgrSettingsStore
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * The shell root's SecureWindowWhen (MSGR-3.5-ANDROID): with block_screenshots on, the chat shell holds FLAG_SECURE.
 * (Off — the default — is FlagSecureRegisteredTest, which must keep passing unchanged.)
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
        MsgrSettingsStore.get(targetContext()).setBlockScreenshots(true)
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
}
