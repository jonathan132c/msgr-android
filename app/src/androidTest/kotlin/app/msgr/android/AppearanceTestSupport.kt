package app.msgr.android

import android.app.Activity
import android.app.Application
import android.os.Bundle
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import app.msgr.android.ui.appearance.AppearanceTags
import app.msgr.android.ui.theme.Appearance
import app.msgr.core.settings.SettingKeys
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicInteger

// MSGR-25.2-ANDROID: shared by AppearanceSettingTest and AppearanceForceStopTest.

/** A radio row of the Appearance screen, once the stored choice has loaded (rows are disabled until then). */
fun appearanceRow(choice: Appearance): SemanticsMatcher = hasTestTag(AppearanceTags.option(choice)) and isEnabled()

/** From the shell: Settings tab → "Appearance" row → the Appearance screen with its stored choice loaded. */
fun ComposeTestRule.openAppearance() {
    awaitNode(heading("Chats"))
    // MSGR-11.154-ANDROID: the bar draws no tab until msgr.db's Stories switch is read, so await the tab itself.
    awaitNode(tabNode("Settings"))
    onNode(tabNode("Settings")).performClick()
    awaitNode(hasTestTag(AppearanceTags.SETTINGS_APPEARANCE_ROW))
    onNode(hasTestTag(AppearanceTags.SETTINGS_APPEARANCE_ROW)).performClick()
    awaitNode(heading("Appearance"))
    awaitNode(appearanceRow(Appearance.System))
}

/** msgr.db's stored appearance row, or null while none was ever written. */
fun storedAppearanceRow(): String? = runBlocking { msgrDb().settings.values.first()[SettingKeys.APPEARANCE] }

/** The colour most pixels of the screen have: its measured background. */
fun ComposeTestRule.screenBackground(): Int = onRoot().captureToImage().dominantArgb()

/** Waits (bounded) until the measured screen background is [argb]; each recomposition is its own signal. */
fun ComposeTestRule.awaitScreenBackground(
    argb: Int,
    what: String,
) {
    var last = 0
    try {
        waitUntil(ASYNC_TIMEOUT_MS) {
            last = screenBackground()
            last == argb
        }
    } catch (timeout: ComposeTimeoutException) {
        val message = "$what: screen background is #${Integer.toHexString(last)}, not #${Integer.toHexString(argb)}"
        throw AssertionError(message, timeout)
    }
}

/** Counts MainActivity creations while registered, so a theme change caused by a recreation is caught. */
class MainActivityCreations : Application.ActivityLifecycleCallbacks {
    private val created = AtomicInteger()
    private val app = targetContext().applicationContext as Application

    /** MainActivity creations since [register]. */
    val count: Int get() = created.get()

    fun register() = app.registerActivityLifecycleCallbacks(this)

    fun unregister() = app.unregisterActivityLifecycleCallbacks(this)

    override fun onActivityCreated(
        activity: Activity,
        savedInstanceState: Bundle?,
    ) {
        if (activity is MainActivity) created.incrementAndGet()
    }

    override fun onActivityStarted(activity: Activity) = Unit

    override fun onActivityResumed(activity: Activity) = Unit

    override fun onActivityPaused(activity: Activity) = Unit

    override fun onActivityStopped(activity: Activity) = Unit

    override fun onActivitySaveInstanceState(
        activity: Activity,
        outState: Bundle,
    ) = Unit

    override fun onActivityDestroyed(activity: Activity) = Unit
}
