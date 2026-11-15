package app.msgr.android

import android.app.Activity
import android.view.WindowManager
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.msgr.android.db.MsgrDb
import app.msgr.android.privacy.AppLockController
import app.msgr.android.privacy.DeviceAuthenticator
import app.msgr.android.ui.privacy.PrivacyTags
import app.msgr.core.settings.Settings
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.rules.ExternalResource
import java.util.concurrent.atomic.AtomicInteger

// Shared pieces of the MSGR-3.8-ANDROID instrumented tests: the app's own Settings, a fake device prompt, and the
// Settings → Privacy navigation.

/** The app's own typed settings over msgr.db (the instance the screens collect), opened on the DB dispatcher. */
fun privacySettings(): Settings = runBlocking { withContext(MsgrDb.dispatcher) { MsgrDb.get(targetContext()).privacy } }

/**
 * Resets AppLockController before and after each test and installs a fake device prompt that answers [authenticates]
 * at once, so no test ever waits on a real BiometricPrompt. [prompts] counts how often it was asked.
 */
class AppLockRule(
    private val authenticates: Boolean = false,
) : ExternalResource() {
    val prompts = AtomicInteger()

    override fun before() {
        AppLockController.resetForTest()
        AppLockController.authenticator =
            DeviceAuthenticator { _, _, onResult ->
                prompts.incrementAndGet()
                onResult(authenticates)
            }
    }

    override fun after() = AppLockController.resetForTest()
}

/** A bottom-bar tab by its label (titles share the text, so tabs are told apart by their click action). */
fun tabNode(label: String): SemanticsMatcher = hasText(label) and hasClickAction()

/**
 * From the chat list: Settings tab → "Privacy" row → the Privacy screen, each step awaited (bounded). The tabs keep
 * their back stacks (saveState/restoreState), so after a first visit the Settings tab reopens straight on Privacy;
 * the row is tapped only when the Settings screen is what came back.
 */
fun ComposeTestRule.openPrivacy() {
    awaitNode(heading("Chats"))
    // MSGR-11.154-ANDROID: the bar draws no tab until msgr.db's Stories switch is read, so await the tab itself.
    awaitNode(tabNode("Settings"))
    onNode(tabNode("Settings")).performClick()
    val privacy = heading("Privacy")
    val row = hasTestTag(PrivacyTags.SETTINGS_PRIVACY_ROW)
    waitUntil(ASYNC_TIMEOUT_MS) { exists(privacy) || exists(row) }
    if (!exists(privacy)) {
        onNode(row).performClick()
        awaitNode(privacy)
    }
}

private fun ComposeTestRule.exists(matcher: SemanticsMatcher): Boolean = onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()

/** Taps the Chats tab and waits for the chat list's heading. */
fun ComposeTestRule.openChats() {
    awaitNode(tabNode("Chats"))
    onNode(tabNode("Chats")).performClick()
    awaitNode(heading("Chats"))
}

/**
 * Waits (bounded) until the Privacy row tagged [tag] is enabled — it stays disabled until msgr.db's settings have
 * loaded, and a tap before that would do nothing — then scrolls it into view and taps it.
 */
fun ComposeTestRule.tapPrivacyRow(tag: String) {
    awaitNode(hasTestTag(tag) and isEnabled())
    onNode(hasTestTag(tag)).performScrollTo().performClick()
}

/** True when FLAG_SECURE is set on this activity's window. */
fun Activity.isWindowSecure(): Boolean = (window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0
